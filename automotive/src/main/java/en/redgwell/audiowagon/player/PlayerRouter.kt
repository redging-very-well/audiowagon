/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.player

import android.net.Uri
import en.redgwell.audiowagon.filestorage.applemusic.AppleMusicMediaDevice
import en.redgwell.audiowagon.filestorage.subsonic.SubsonicMediaDevice
import en.redgwell.audiowagon.log.Logger

private const val TAG = "PlayerRouter"
private val logger = Logger

/**
 * Determines which player backend should handle playback for a given media URI.
 *
 * The existing [AudioPlayer] (MediaPlayer-based) handles USB, SD, asset, and
 * local file playback via [MediaDataSource].
 *
 * Apple Music URIs are routed to [AppleMusicWebViewPlayer] which handles
 * FairPlay DRM through MusicKit JS in a WebView.
 *
 * URI scheme detection:
 *   - `applemusic://...`  → AppleMusicWebViewPlayer
 *   - `subsonic://...`    → AudioPlayer (streams via MediaDataSource)
 *   - `usbAudio://...`    → AudioPlayer (existing)
 *   - anything else       → AudioPlayer (existing)
 */
class PlayerRouter {

    enum class PlayerBackend {
        MEDIA_PLAYER,       // Existing AudioPlayer (USB, SD, local, assets)
        APPLE_MUSIC_WEBVIEW // Apple Music via WebView + MusicKit JS
    }

    companion object {
        fun getBackendForUri(uri: Uri?): PlayerBackend {
            if (uri == null) return PlayerBackend.MEDIA_PLAYER

            return when {
                AppleMusicMediaDevice.isAppleMusicUri(uri) -> {
                    logger.debug(TAG, "Routing to Apple Music WebView player: $uri")
                    PlayerBackend.APPLE_MUSIC_WEBVIEW
                }
                SubsonicMediaDevice.isSubsonicUri(uri) -> {
                    logger.debug(TAG, "Routing to MediaPlayer (Subsonic): $uri")
                    PlayerBackend.MEDIA_PLAYER
                }
                else -> {
                    logger.verbose(TAG, "Routing to MediaPlayer: $uri")
                    PlayerBackend.MEDIA_PLAYER
                }
            }
        }

        fun isAppleMusicUri(uri: Uri?): Boolean {
            return getBackendForUri(uri) == PlayerBackend.APPLE_MUSIC_WEBVIEW
        }
    }
}
