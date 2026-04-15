/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.player.applemusic

import android.webkit.JavascriptInterface
import en.redgwell.audiowagon.log.Logger
import kotlinx.serialization.json.Json

private const val TAG = "AMJSBridge"
private val logger = Logger

/**
 * JavaScript bridge interface exposed to MusicKit JS running in the WebView.
 *
 * MusicKit JS calls these methods via `AndroidBridge.onXxx(...)` to report
 * playback state changes, position updates, and errors back to the Kotlin layer.
 */
class AppleMusicJSBridge(
    private val onStateChanged: (AppleMusicPlaybackState) -> Unit,
    private val onTimeUpdate: (currentTimeMs: Long, durationMs: Long) -> Unit,
    private val onError: (code: String, message: String) -> Unit,
    private val onAuthSuccess: (userToken: String) -> Unit,
    private val onReady: () -> Unit
) {
    @JavascriptInterface
    fun onPlaybackStateChanged(state: String) {
        logger.debug(TAG, "onPlaybackStateChanged: $state")
        val playbackState = when (state) {
            "playing" -> AppleMusicPlaybackState.PLAYING
            "paused" -> AppleMusicPlaybackState.PAUSED
            "stopped" -> AppleMusicPlaybackState.STOPPED
            "loading" -> AppleMusicPlaybackState.LOADING
            "ended" -> AppleMusicPlaybackState.ENDED
            "seeking" -> AppleMusicPlaybackState.SEEKING
            "waiting" -> AppleMusicPlaybackState.LOADING
            else -> {
                logger.warning(TAG, "Unknown playback state: $state")
                AppleMusicPlaybackState.STOPPED
            }
        }
        onStateChanged(playbackState)
    }

    @JavascriptInterface
    fun onTimeUpdate(currentTimeSec: Double, durationSec: Double) {
        val currentTimeMs = (currentTimeSec * 1000).toLong()
        val durationMs = (durationSec * 1000).toLong()
        onTimeUpdate(currentTimeMs, durationMs)
    }

    @JavascriptInterface
    fun onError(code: String, message: String) {
        logger.error(TAG, "MusicKit error: $code - $message")
        onError(code, message)
    }

    @JavascriptInterface
    fun onAuthorizationComplete(userToken: String) {
        logger.debug(TAG, "Authorization complete, received user token")
        onAuthSuccess(userToken)
    }

    @JavascriptInterface
    fun onMusicKitReady() {
        logger.debug(TAG, "MusicKit JS is ready")
        onReady()
    }

    @JavascriptInterface
    fun log(level: String, message: String) {
        when (level) {
            "debug" -> logger.debug(TAG, "[JS] $message")
            "error" -> logger.error(TAG, "[JS] $message")
            "warning" -> logger.warning(TAG, "[JS] $message")
            else -> logger.verbose(TAG, "[JS] $message")
        }
    }
}

enum class AppleMusicPlaybackState {
    PLAYING,
    PAUSED,
    STOPPED,
    LOADING,
    ENDED,
    SEEKING
}
