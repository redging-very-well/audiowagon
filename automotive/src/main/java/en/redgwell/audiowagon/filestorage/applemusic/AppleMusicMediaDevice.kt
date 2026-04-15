/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.applemusic

import android.media.MediaDataSource
import android.net.Uri
import en.redgwell.audiowagon.filestorage.MediaDevice
import en.redgwell.audiowagon.filestorage.applemusic.api.APPLE_MUSIC_STORAGE_ID
import en.redgwell.audiowagon.filestorage.applemusic.api.AppleMusicApiClient
import en.redgwell.audiowagon.filestorage.applemusic.api.AppleMusicLibrarySong
import en.redgwell.audiowagon.log.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking

/**
 * Implements [MediaDevice] for Apple Music.
 *
 * Unlike USB/SD/local devices, this doesn't represent a physical storage device.
 * Instead, it wraps the Apple Music API client to provide a file-like abstraction
 * over the user's Apple Music library.
 *
 * Playback is NOT handled through [MediaDataSource] — Apple Music uses FairPlay DRM,
 * so actual audio playback goes through a WebView running MusicKit JS.
 * The [getDataSourceForURI] and [getBufferedDataSourceForURI] methods throw
 * [UnsupportedOperationException] to signal that the player should use the
 * WebView-based [AppleMusicWebViewPlayer] instead.
 */
class AppleMusicMediaDevice(
    private val apiClient: AppleMusicApiClient
) : MediaDevice {
    override val TAG = "AppleMusicDev"
    override val logger = Logger
    var isClosed = false

    override suspend fun getDataSourceForURI(uri: Uri): MediaDataSource {
        throw UnsupportedOperationException(
            "Apple Music uses DRM-protected streams. " +
            "Playback must go through AppleMusicWebViewPlayer, not MediaDataSource."
        )
    }

    override suspend fun getBufferedDataSourceForURI(uri: Uri): MediaDataSource {
        throw UnsupportedOperationException(
            "Apple Music uses DRM-protected streams. " +
            "Playback must go through AppleMusicWebViewPlayer, not MediaDataSource."
        )
    }

    override fun getID(): String = APPLE_MUSIC_STORAGE_ID

    override fun getName(): String = "Apple Music"

    /**
     * Returns an [AppleMusicFileLike] for the given URI.
     * The URI encodes the item type and Apple Music ID.
     */
    override fun getFileFromURI(uri: Uri): Any {
        return AppleMusicFileLike(
            uri = uri,
            appleMusicId = extractIdFromUri(uri),
            itemType = extractTypeFromUri(uri),
            isDirectory = uri.pathSegments?.firstOrNull() in listOf("albums", "artists")
        )
    }

    /**
     * Walks the user's Apple Music library and yields [AppleMusicFileLike] items.
     * This is used by the indexing pipeline to populate the Room database.
     */
    override fun walkTopDown(rootDirectory: Any): Sequence<Any> = sequence {
        if (isClosed) return@sequence

        logger.debug(TAG, "walkTopDown: Fetching Apple Music library")
        val songs: List<AppleMusicLibrarySong> = runBlocking {
            apiClient.getAllLibrarySongs()
        }

        logger.debug(TAG, "Processing ${songs.size} songs from library")
        for (song in songs) {
            if (isClosed) break
            val attrs = song.attributes ?: continue
            val catalogId = attrs.playParams?.catalogId ?: song.id

            val uri = createAppleMusicUri("songs", song.id)
            val fileLike = AppleMusicFileLike(
                uri = uri,
                appleMusicId = song.id,
                itemType = AppleMusicItemType.SONG,
                isDirectory = false,
                songTitle = attrs.name,
                artistName = attrs.artistName,
                albumName = attrs.albumName,
                durationMs = attrs.durationInMillis,
                trackNumber = attrs.trackNumber,
                discNumber = attrs.discNumber,
                artworkUrl = attrs.artwork?.getUrl() ?: "",
                catalogId = catalogId
            )
            yield(fileLike)
        }
    }

    fun close() {
        isClosed = true
    }

    companion object {
        fun createAppleMusicUri(type: String, id: String): Uri {
            return Uri.Builder()
                .scheme("applemusic")
                .authority(APPLE_MUSIC_STORAGE_ID)
                .appendPath(type)
                .appendPath(id)
                .build()
        }

        fun extractIdFromUri(uri: Uri): String {
            return uri.lastPathSegment ?: ""
        }

        fun extractTypeFromUri(uri: Uri): AppleMusicItemType {
            val typePath = uri.pathSegments?.firstOrNull() ?: return AppleMusicItemType.SONG
            return when (typePath) {
                "songs" -> AppleMusicItemType.SONG
                "albums" -> AppleMusicItemType.ALBUM
                "artists" -> AppleMusicItemType.ARTIST
                else -> AppleMusicItemType.SONG
            }
        }

        fun isAppleMusicUri(uri: Uri): Boolean {
            return uri.scheme == "applemusic" || uri.authority == APPLE_MUSIC_STORAGE_ID
        }
    }
}
