/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.applemusic.auth

import android.content.Context
import en.redgwell.audiowagon.filestorage.applemusic.api.AppleMusicTokenManager
import en.redgwell.audiowagon.log.Logger

private const val TAG = "AMAuthMgr"
private val logger = Logger

/**
 * Orchestrates the Apple Music authentication flow.
 *
 * Two flows are supported:
 *   1. WebView OAuth — loads MusicKit JS authorize() in a WebView
 *   2. QR Code device flow — shows QR code, user authenticates on phone,
 *      token is relayed back via a polling mechanism
 *
 * Both flows produce a Music User Token which is stored via [AppleMusicTokenManager].
 */
class AppleMusicAuthManager(
    private val context: Context,
    private val tokenManager: AppleMusicTokenManager
) {

    fun isAuthenticated(): Boolean {
        return tokenManager.isAuthenticated()
    }

    /**
     * Called by the WebView JS bridge when MusicKit JS successfully authorizes.
     */
    fun onUserTokenReceived(userToken: String) {
        logger.debug(TAG, "Received user token from MusicKit JS (${userToken.length} chars)")
        tokenManager.setUserToken(userToken)
        tokenManager.setEnabled(true)
    }

    /**
     * Called when the QR code polling flow successfully retrieves a token.
     */
    fun onQRFlowTokenReceived(userToken: String) {
        logger.debug(TAG, "Received user token from QR flow (${userToken.length} chars)")
        tokenManager.setUserToken(userToken)
        tokenManager.setEnabled(true)
    }

    fun disconnect() {
        logger.debug(TAG, "Disconnecting Apple Music")
        tokenManager.clearTokens()
    }

    fun getDeveloperToken(): String {
        return tokenManager.getDeveloperToken()
    }
}
