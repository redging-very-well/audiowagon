/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.activities

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.Toast
import en.redgwell.audiowagon.filestorage.applemusic.api.AppleMusicTokenManager
import en.redgwell.audiowagon.filestorage.applemusic.auth.AppleMusicAuthManager
import en.redgwell.audiowagon.filestorage.applemusic.auth.AppleMusicOAuthWebViewClient
import en.redgwell.audiowagon.player.applemusic.AppleMusicJSBridge
import en.redgwell.audiowagon.player.applemusic.AppleMusicPlaybackState
import en.redgwell.audiowagon.log.Logger

private const val TAG = "AMAuthActivity"
private val logger = Logger

/**
 * Activity that hosts a WebView for Apple Music OAuth authorization.
 *
 * Flow:
 * 1. Loads the MusicKit JS player HTML page
 * 2. Configures MusicKit with the developer token
 * 3. Calls MusicKit's `authorize()` method
 * 4. User signs in with Apple ID in the WebView
 * 5. MusicKit JS returns a Music User Token via the JS bridge
 * 6. Token is stored and the activity finishes
 *
 * This activity supports both standard Apple ID login (username/password)
 * and any 2FA/biometric flow Apple presents in their login page.
 */
class AppleMusicAuthActivity : Activity() {
    private var webView: WebView? = null
    private lateinit var tokenManager: AppleMusicTokenManager
    private lateinit var authManager: AppleMusicAuthManager

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        tokenManager = AppleMusicTokenManager(this)
        authManager = AppleMusicAuthManager(this, tokenManager)

        val developerToken = tokenManager.getDeveloperToken()
        if (developerToken.isBlank()) {
            Toast.makeText(this, "Developer token not configured", Toast.LENGTH_LONG).show()
            logger.error(TAG, "Cannot start auth: no developer token")
            finish()
            return
        }

        val layout = FrameLayout(this)
        val wv = WebView(this)

        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW

        val jsBridge = AppleMusicJSBridge(
            onStateChanged = { /* not used during auth */ },
            onTimeUpdate = { _, _ -> /* not used during auth */ },
            onError = { code, message ->
                runOnUiThread {
                    Toast.makeText(this, "Auth error: $message", Toast.LENGTH_LONG).show()
                    logger.error(TAG, "Auth error ($code): $message")
                }
            },
            onAuthSuccess = { userToken ->
                logger.debug(TAG, "Authorization successful!")
                authManager.onUserTokenReceived(userToken)
                runOnUiThread {
                    Toast.makeText(this, "Apple Music connected!", Toast.LENGTH_SHORT).show()
                    setResult(RESULT_OK)
                    finish()
                }
            },
            onReady = {
                logger.debug(TAG, "MusicKit ready, starting authorization...")
                runOnUiThread {
                    wv.evaluateJavascript("authorizeUser()", null)
                }
            }
        )

        wv.addJavascriptInterface(jsBridge, "AndroidBridge")
        wv.webViewClient = AppleMusicOAuthWebViewClient(
            onAuthComplete = {
                logger.debug(TAG, "Auth flow page completed")
            },
            onAuthError = { error ->
                runOnUiThread {
                    Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                }
            }
        )

        layout.addView(wv)
        setContentView(layout)
        webView = wv

        // Load the MusicKit page and configure it
        wv.loadUrl("file:///android_asset/applemusic/musickit_player.html")
        wv.setWebViewClient(object : android.webkit.WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val userToken = tokenManager.getUserToken()
                wv.evaluateJavascript(
                    "configureMusicKit('$developerToken', '$userToken')",
                    null
                )
            }
        })
    }

    override fun onDestroy() {
        webView?.stopLoading()
        webView?.destroy()
        webView = null
        super.onDestroy()
    }

    companion object {
        const val REQUEST_CODE_APPLE_MUSIC_AUTH = 9001
    }
}
