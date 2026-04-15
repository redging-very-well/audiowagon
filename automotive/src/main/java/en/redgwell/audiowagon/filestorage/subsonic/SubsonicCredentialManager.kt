/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.subsonic

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import en.redgwell.audiowagon.log.Logger

private const val TAG = "SubsonicCreds"

const val SHARED_PREF_SUBSONIC_ENABLED = "subsonicEnabled"
const val SHARED_PREF_SUBSONIC_SERVER_URL = "subsonicServerUrl"
const val SHARED_PREF_SUBSONIC_USERNAME = "subsonicUsername"
const val SHARED_PREF_SUBSONIC_PASSWORD = "subsonicPassword"
const val SHARED_PREF_TAILSCALE_AUTH_KEY = "tailscaleAuthKey"
const val SHARED_PREF_TAILSCALE_AUTH_KEY_URL = "tailscaleAuthKeyUrl"
const val SHARED_PREF_TAILSCALE_HOSTNAME = "tailscaleHostname"

/**
 * Manages Subsonic/Navidrome server credentials and Tailscale auth key,
 * stored in SharedPreferences. Follows the same pattern as AppleMusicTokenManager.
 */
class SubsonicCredentialManager(private val context: Context) {
    private val logger = Logger

    private val sharedPrefs: SharedPreferences
        get() = PreferenceManager.getDefaultSharedPreferences(context)

    fun isEnabled(): Boolean =
        sharedPrefs.getBoolean(SHARED_PREF_SUBSONIC_ENABLED, false)

    fun setEnabled(enabled: Boolean) {
        sharedPrefs.edit().putBoolean(SHARED_PREF_SUBSONIC_ENABLED, enabled).apply()
    }

    fun getServerUrl(): String =
        sharedPrefs.getString(SHARED_PREF_SUBSONIC_SERVER_URL, "") ?: ""

    fun setServerUrl(url: String) {
        sharedPrefs.edit().putString(SHARED_PREF_SUBSONIC_SERVER_URL, url).apply()
    }

    fun getUsername(): String =
        sharedPrefs.getString(SHARED_PREF_SUBSONIC_USERNAME, "") ?: ""

    fun setUsername(username: String) {
        sharedPrefs.edit().putString(SHARED_PREF_SUBSONIC_USERNAME, username).apply()
    }

    fun getPassword(): String =
        sharedPrefs.getString(SHARED_PREF_SUBSONIC_PASSWORD, "") ?: ""

    fun setPassword(password: String) {
        sharedPrefs.edit().putString(SHARED_PREF_SUBSONIC_PASSWORD, password).apply()
    }

    fun getTailscaleAuthKey(): String =
        sharedPrefs.getString(SHARED_PREF_TAILSCALE_AUTH_KEY, "") ?: ""

    fun setTailscaleAuthKey(key: String) {
        logger.debug(TAG, "Storing Tailscale auth key")
        sharedPrefs.edit().putString(SHARED_PREF_TAILSCALE_AUTH_KEY, key).apply()
    }

    fun getTailscaleAuthKeyUrl(): String =
        sharedPrefs.getString(SHARED_PREF_TAILSCALE_AUTH_KEY_URL, "http://10.0.0.10:81/ts-auth-key.txt")
            ?: "http://10.0.0.10:81/ts-auth-key.txt"

    fun getTailscaleHostname(): String =
        sharedPrefs.getString(SHARED_PREF_TAILSCALE_HOSTNAME, "audiowagon") ?: "audiowagon"

    fun setTailscaleHostname(hostname: String) {
        sharedPrefs.edit().putString(SHARED_PREF_TAILSCALE_HOSTNAME, hostname).apply()
    }

    fun isConfigured(): Boolean =
        getServerUrl().isNotBlank() && getUsername().isNotBlank() && getPassword().isNotBlank()

    fun isTailscaleConfigured(): Boolean =
        getTailscaleAuthKey().isNotBlank()

    fun clearAll() {
        logger.debug(TAG, "Clearing all Subsonic/Tailscale credentials")
        sharedPrefs.edit()
            .remove(SHARED_PREF_SUBSONIC_SERVER_URL)
            .remove(SHARED_PREF_SUBSONIC_USERNAME)
            .remove(SHARED_PREF_SUBSONIC_PASSWORD)
            .remove(SHARED_PREF_TAILSCALE_AUTH_KEY)
            .remove(SHARED_PREF_TAILSCALE_HOSTNAME)
            .putBoolean(SHARED_PREF_SUBSONIC_ENABLED, false)
            .apply()
    }
}
