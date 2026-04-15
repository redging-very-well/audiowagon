/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.subsonic

import android.media.MediaDataSource
import android.net.Uri
import en.redgwell.audiowagon.filestorage.MediaDevice
import en.redgwell.audiowagon.filestorage.subsonic.api.SubsonicApiClient
import en.redgwell.audiowagon.filestorage.subsonic.api.SubsonicSong
import en.redgwell.audiowagon.log.Logger
import kotlinx.coroutines.runBlocking

private const val TAG = "SubsonicDev"

/**
 * A [MediaDevice] representing a remote Subsonic/Navidrome server.
 * Implements [walkTopDown] by fetching the server's library via the Subsonic REST API,
 * yielding [SubsonicFileLike] items that the indexer processes into the media library.
 *
 * Audio playback uses [SubsonicAudioDataSource] which streams through the tailnet.
 */
class SubsonicMediaDevice(
    private val apiClient: SubsonicApiClient,
    private val tailscale: TailscaleManager,
    private val trackCache: SubsonicTrackCache? = null
) : MediaDevice {
    override val TAG = "SubsonicDev"
    override val logger = Logger
    var isClosed = false

    override suspend fun getDataSourceForURI(uri: Uri): MediaDataSource {
        val songId = SubsonicFileLike.extractIdFromUri(uri)
        val streamUrl = apiClient.getStreamUrl(songId)
        return SubsonicAudioDataSource(streamUrl, songId, tailscale, trackCache)
    }

    override suspend fun getBufferedDataSourceForURI(uri: Uri): MediaDataSource {
        // For Subsonic, we use the same streaming data source for both
        return getDataSourceForURI(uri)
    }

    override fun getID(): String = SUBSONIC_STORAGE_ID

    override fun getName(): String = "Subsonic"

    override fun getFileFromURI(uri: Uri): Any {
        return SubsonicFileLike(
            uri = uri,
            subsonicId = SubsonicFileLike.extractIdFromUri(uri),
            itemType = SubsonicFileLike.extractTypeFromUri(uri),
            isDirectory = uri.pathSegments?.firstOrNull() in listOf("albums", "artists")
        )
    }

    /**
     * Walks the entire Subsonic library by fetching all songs via the API.
     * Yields [SubsonicFileLike] items, one per song.
     */
    override fun walkTopDown(rootDirectory: Any): Sequence<Any> = sequence {
        if (isClosed) return@sequence

        logger.debug(TAG, "walkTopDown: Fetching Subsonic library")
        val songs: List<SubsonicSong> = runBlocking {
            apiClient.getAllSongs()
        }

        logger.debug(TAG, "Processing ${songs.size} songs from Subsonic")
        for (song in songs) {
            if (isClosed) break

            val uri = SubsonicFileLike.createSubsonicUri("songs", song.id)
            val fileLike = SubsonicFileLike(
                uri = uri,
                subsonicId = song.id,
                itemType = SubsonicItemType.SONG,
                isDirectory = false,
                songTitle = song.title,
                artistName = song.artist,
                albumName = song.album,
                durationMs = song.duration.toLong() * 1000,
                trackNumber = song.track,
                discNumber = song.discNumber,
                releaseYear = song.year.toShort(),
                genre = song.genre,
                coverArtId = song.coverArt,
                contentType = song.contentType,
                bitRate = song.bitRate,
                fileSize = song.size,
                albumId = song.albumId,
                artistId = song.artistId
            )
            yield(fileLike)
        }
    }

    suspend fun getCoverArtBytes(coverArtId: String): ByteArray {
        val url = apiClient.getCoverArtUrl(coverArtId)
        return tailscale.httpGet(url)
    }

    fun close() {
        isClosed = true
    }

    companion object {
        fun isSubsonicUri(uri: Uri): Boolean {
            return SubsonicFileLike.isSubsonicUri(uri)
        }
    }
}
