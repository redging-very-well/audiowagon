/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package de.moleman1024.audiowagon.filestorage.subsonic

import android.net.Uri
import de.moleman1024.audiowagon.filestorage.FileLike
import java.util.Date

const val SUBSONIC_STORAGE_ID = "subsonic"
const val SUBSONIC_URI_SCHEME = "subsonic"

enum class SubsonicItemType {
    SONG,
    ALBUM,
    ARTIST,
    DIRECTORY
}

/**
 * A [FileLike] representing an item from a Subsonic/Navidrome server.
 * Pre-populated metadata from the API avoids needing MediaMetadataRetriever.
 */
data class SubsonicFileLike(
    override val uri: Uri,
    override var lastModifiedDate: Date = Date(),
    val subsonicId: String = "",
    val itemType: SubsonicItemType = SubsonicItemType.SONG,
    val isDirectory: Boolean = false,
    // Pre-populated metadata from Subsonic API
    var songTitle: String = "",
    var artistName: String = "",
    var albumName: String = "",
    var durationMs: Long = 0,
    var trackNumber: Int = 0,
    var discNumber: Int = 1,
    var releaseYear: Short = -1,
    var genre: String = "",
    var coverArtId: String? = null,
    var contentType: String = "",
    var bitRate: Int = 0,
    var fileSize: Long = 0,
    var albumId: String = "",
    var artistId: String = ""
) : FileLike {
    companion object {
        fun createSubsonicUri(type: String, id: String): Uri {
            return Uri.Builder()
                .scheme(SUBSONIC_URI_SCHEME)
                .authority(SUBSONIC_STORAGE_ID)
                .appendPath(type)
                .appendPath(id)
                .build()
        }

        fun extractIdFromUri(uri: Uri): String = uri.lastPathSegment ?: ""

        fun extractTypeFromUri(uri: Uri): SubsonicItemType {
            val typePath = uri.pathSegments?.firstOrNull() ?: return SubsonicItemType.SONG
            return when (typePath) {
                "songs" -> SubsonicItemType.SONG
                "albums" -> SubsonicItemType.ALBUM
                "artists" -> SubsonicItemType.ARTIST
                else -> SubsonicItemType.SONG
            }
        }

        fun isSubsonicUri(uri: Uri): Boolean {
            return uri.scheme == SUBSONIC_URI_SCHEME || uri.authority == SUBSONIC_STORAGE_ID
        }
    }
}
