/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.player.applemusic

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import en.redgwell.audiowagon.filestorage.applemusic.AppleMusicMediaDevice
import en.redgwell.audiowagon.filestorage.applemusic.api.AppleMusicTokenManager
import en.redgwell.audiowagon.log.Logger

private const val TAG = "AMWebPlayer"
private val logger = Logger

/**
 * Manages a hidden WebView running MusicKit JS for Apple Music playback.
 *
 * Apple Music streams are protected by FairPlay DRM, which Android's MediaPlayer
 * doesn't support. By running MusicKit JS in a WebView, the browser's media stack
 * handles DRM transparently.
 *
 * This player:
 * - Loads a local HTML page with MusicKit JS
 * - Communicates via JavaScript bridge ([AppleMusicJSBridge])
 * - Reports playback state/position back to the [PlayerRouter] / [AudioSession]
 * - Is controlled via methods like [play], [pause], [seekTo]
 */
class AppleMusicWebViewPlayer(
    private val context: Context,
    private val tokenManager: AppleMusicTokenManager
) {
    private var webView: WebView? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isMusicKitReady = false

    var currentState: AppleMusicPlaybackState = AppleMusicPlaybackState.STOPPED
        private set
    var currentPositionMs: Long = 0
        private set
    var currentDurationMs: Long = 0
        private set
    var currentCatalogId: String? = null
        private set

    val stateObservers = mutableListOf<(AppleMusicPlaybackState) -> Unit>()
    val positionObservers = mutableListOf<(positionMs: Long, durationMs: Long) -> Unit>()
    val errorObservers = mutableListOf<(code: String, message: String) -> Unit>()

    private val jsBridge = AppleMusicJSBridge(
        onStateChanged = { state ->
            currentState = state
            stateObservers.forEach { it(state) }
        },
        onTimeUpdate = { positionMs, durationMs ->
            currentPositionMs = positionMs
            currentDurationMs = durationMs
            positionObservers.forEach { it(positionMs, durationMs) }
        },
        onError = { code, message ->
            errorObservers.forEach { it(code, message) }
        },
        onAuthSuccess = { userToken ->
            tokenManager.setUserToken(userToken)
        },
        onReady = {
            isMusicKitReady = true
            logger.debug(TAG, "MusicKit JS initialized successfully")
        }
    )

    @SuppressLint("SetJavaScriptEnabled")
    fun initialize() {
        logger.debug(TAG, "Initializing Apple Music WebView player")
        mainHandler.post {
            val wv = WebView(context)
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true
            wv.settings.mediaPlaybackRequiresUserGesture = false
            wv.settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            wv.settings.cacheMode = WebSettings.LOAD_DEFAULT

            wv.addJavascriptInterface(jsBridge, "AndroidBridge")
            wv.webViewClient = WebViewClient()

            // Load the local HTML page that initializes MusicKit JS
            wv.loadUrl("file:///android_asset/applemusic/musickit_player.html")
            webView = wv

            logger.debug(TAG, "WebView created and loading MusicKit JS")
        }
    }

    /**
     * Play an Apple Music track by its catalog ID.
     */
    fun play(catalogId: String) {
        logger.debug(TAG, "play(catalogId=$catalogId)")
        currentCatalogId = catalogId
        evaluateJs("playTrack('$catalogId')")
    }

    fun pause() {
        logger.debug(TAG, "pause()")
        evaluateJs("pausePlayback()")
    }

    fun resume() {
        logger.debug(TAG, "resume()")
        evaluateJs("resumePlayback()")
    }

    fun stop() {
        logger.debug(TAG, "stop()")
        evaluateJs("stopPlayback()")
        currentState = AppleMusicPlaybackState.STOPPED
    }

    fun seekTo(positionMs: Long) {
        val positionSec = positionMs / 1000.0
        logger.debug(TAG, "seekTo(positionMs=$positionMs, sec=$positionSec)")
        evaluateJs("seekTo($positionSec)")
    }

    fun setVolume(volume: Float) {
        val clampedVolume = volume.coerceIn(0f, 1f)
        evaluateJs("setVolume($clampedVolume)")
    }

    /**
     * Inject the developer token into MusicKit JS after the page loads.
     */
    fun configureMusicKit() {
        val developerToken = tokenManager.getDeveloperToken()
        val userToken = tokenManager.getUserToken()
        if (developerToken.isBlank()) {
            logger.error(TAG, "Cannot configure MusicKit: no developer token")
            return
        }
        evaluateJs("configureMusicKit('$developerToken', '$userToken')")
    }

    /**
     * Trigger the MusicKit JS authorization flow.
     * The result comes back through the JS bridge.
     */
    fun authorize() {
        evaluateJs("authorizeUser()")
    }

    fun isReady(): Boolean = isMusicKitReady

    fun release() {
        logger.debug(TAG, "Releasing WebView player")
        mainHandler.post {
            webView?.stopLoading()
            webView?.destroy()
            webView = null
        }
        isMusicKitReady = false
        currentState = AppleMusicPlaybackState.STOPPED
    }

    private fun evaluateJs(script: String) {
        mainHandler.post {
            webView?.evaluateJavascript(script, null)
        }
    }

    /**
     * Extract the Apple Music catalog ID from a URI.
     * URI format: applemusic://APPLE_MUSIC/songs/{id}
     */
    companion object {
        fun extractCatalogIdFromUri(uri: Uri): String? {
            if (uri.scheme != "applemusic") return null
            return uri.lastPathSegment
        }
    }
}
