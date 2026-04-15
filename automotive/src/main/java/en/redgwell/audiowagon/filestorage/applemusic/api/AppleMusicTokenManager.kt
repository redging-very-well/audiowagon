/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.applemusic.api

import android.content.Context
import android.content.SharedPreferences
import en.redgwell.audiowagon.SharedPrefs
import en.redgwell.audiowagon.log.Logger

private const val TAG = "AMTokenMgr"
private val logger = Logger

const val SHARED_PREF_APPLE_MUSIC_DEVELOPER_TOKEN = "appleMusicDeveloperToken"
const val SHARED_PREF_APPLE_MUSIC_USER_TOKEN = "appleMusicUserToken"
const val SHARED_PREF_APPLE_MUSIC_STOREFRONT = "appleMusicStorefront"
const val SHARED_PREF_APPLE_MUSIC_ENABLED = "appleMusicEnabled"

/**
 * Manages Apple Music developer and user tokens.
 *
 * The developer token is a JWT signed with a MusicKit private key from the Apple Developer Portal.
 * It can be:
 *   1. Generated server-side and fetched at runtime
 *   2. Pre-generated and embedded in app config (expires after max 6 months)
 *   3. Entered by the user in settings
 *
 * The user token (Music-User-Token) is obtained when the user authorizes via MusicKit JS
 * and is stored in SharedPreferences.
 */
class AppleMusicTokenManager(private val context: Context) {
    private val sharedPrefs: SharedPreferences
        get() = SharedPrefs.getDefaultSharedPreferences(context)

    fun getDeveloperToken(): String {
        return sharedPrefs.getString(SHARED_PREF_APPLE_MUSIC_DEVELOPER_TOKEN, "") ?: ""
    }

    fun setDeveloperToken(token: String) {
        logger.debug(TAG, "Storing developer token (${token.length} chars)")
        sharedPrefs.edit().putString(SHARED_PREF_APPLE_MUSIC_DEVELOPER_TOKEN, token).apply()
    }

    fun getUserToken(): String {
        return sharedPrefs.getString(SHARED_PREF_APPLE_MUSIC_USER_TOKEN, "") ?: ""
    }

    fun setUserToken(token: String) {
        logger.debug(TAG, "Storing user token (${token.length} chars)")
        sharedPrefs.edit().putString(SHARED_PREF_APPLE_MUSIC_USER_TOKEN, token).apply()
    }

    fun getStorefront(): String {
        return sharedPrefs.getString(SHARED_PREF_APPLE_MUSIC_STOREFRONT, "us") ?: "us"
    }

    fun setStorefront(storefront: String) {
        sharedPrefs.edit().putString(SHARED_PREF_APPLE_MUSIC_STOREFRONT, storefront).apply()
    }

    fun isEnabled(): Boolean {
        return sharedPrefs.getBoolean(SHARED_PREF_APPLE_MUSIC_ENABLED, false)
    }

    fun setEnabled(enabled: Boolean) {
        sharedPrefs.edit().putBoolean(SHARED_PREF_APPLE_MUSIC_ENABLED, enabled).apply()
    }

    fun isAuthenticated(): Boolean {
        return getDeveloperToken().isNotBlank() && getUserToken().isNotBlank()
    }

    fun clearTokens() {
        logger.debug(TAG, "Clearing all Apple Music tokens")
        sharedPrefs.edit()
            .remove(SHARED_PREF_APPLE_MUSIC_DEVELOPER_TOKEN)
            .remove(SHARED_PREF_APPLE_MUSIC_USER_TOKEN)
            .putBoolean(SHARED_PREF_APPLE_MUSIC_ENABLED, false)
            .apply()
    }
}
