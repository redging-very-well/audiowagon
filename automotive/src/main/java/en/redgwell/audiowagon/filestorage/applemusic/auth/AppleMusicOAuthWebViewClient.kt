/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.applemusic.auth

import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import en.redgwell.audiowagon.log.Logger

private const val TAG = "AMOAuthWebView"
private val logger = Logger

/**
 * Custom WebViewClient that intercepts the MusicKit JS authorization flow.
 *
 * After the user signs in with their Apple ID, MusicKit JS calls back to
 * the JavaScript bridge with the Music User Token.
 *
 * This WebViewClient handles:
 *   - Allowing Apple's auth domains
 *   - Detecting errors in the auth flow
 *   - Blocking navigation away from the auth pages
 */
class AppleMusicOAuthWebViewClient(
    private val onAuthComplete: () -> Unit,
    private val onAuthError: (String) -> Unit
) : WebViewClient() {

    companion object {
        private val ALLOWED_HOSTS = setOf(
            "appleid.apple.com",
            "idmsa.apple.com",
            "buy.itunes.apple.com",
            "js-cdn.music.apple.com",
            "authorize.music.apple.com"
        )
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val host = request?.url?.host ?: return false
        if (ALLOWED_HOSTS.any { host.endsWith(it) }) {
            return false // allow navigation
        }
        logger.debug(TAG, "Blocking navigation to: ${request.url}")
        return true // block
    }

    override fun onReceivedError(
        view: WebView?,
        errorCode: Int,
        description: String?,
        failingUrl: String?
    ) {
        logger.error(TAG, "WebView error ($errorCode): $description at $failingUrl")
        onAuthError("Authentication error: $description")
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        logger.debug(TAG, "Page loaded: $url")
    }
}
