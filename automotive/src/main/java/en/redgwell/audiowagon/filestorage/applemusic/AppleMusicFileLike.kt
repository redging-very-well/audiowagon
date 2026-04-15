/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.applemusic

import android.net.Uri
import en.redgwell.audiowagon.filestorage.FileLike
import java.util.Date

/**
 * A virtual file-like representation of an Apple Music item (song, album, artist).
 * Unlike USB files, these don't exist on a filesystem — they're backed by API data.
 *
 * The [uri] encodes the Apple Music item type and ID so the storage layer can
 * resolve it back to an API resource.
 *
 * URI format: applemusic://APPLE_MUSIC/songs/{id}
 *             applemusic://APPLE_MUSIC/albums/{id}
 *             applemusic://APPLE_MUSIC/artists/{id}
 */
data class AppleMusicFileLike(
    override val uri: Uri,
    override var lastModifiedDate: Date = Date(),
    val appleMusicId: String = "",
    val itemType: AppleMusicItemType = AppleMusicItemType.SONG,
    val isDirectory: Boolean = false,
    // Pre-populated metadata from the API (avoids needing MediaMetadataRetriever)
    var songTitle: String = "",
    var artistName: String = "",
    var albumName: String = "",
    var durationMs: Long = 0,
    var trackNumber: Int = 0,
    var discNumber: Int = 0,
    var releaseYear: Short = -1,
    var artworkUrl: String = "",
    var catalogId: String = "",
    var isCompilation: Boolean = false
) : FileLike

enum class AppleMusicItemType {
    SONG,
    ALBUM,
    ARTIST,
    DIRECTORY
}
