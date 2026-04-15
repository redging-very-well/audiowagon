/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.subsonic

import android.media.MediaDataSource
import android.net.Uri
import en.redgwell.audiowagon.enums.IndexingStatus
import en.redgwell.audiowagon.filestorage.AudioFileStorageLocation
import en.redgwell.audiowagon.filestorage.FileLike
import en.redgwell.audiowagon.filestorage.data.Directory
import en.redgwell.audiowagon.log.Logger
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.produce
import java.io.IOException
import java.io.InputStream

/**
 * [AudioFileStorageLocation] implementation for a Subsonic/Navidrome server.
 * Delegates file discovery to [SubsonicMediaDevice.walkTopDown] which fetches
 * the library via the Subsonic REST API.
 *
 * Modeled after AppleMusicStorageLocation.
 */
class SubsonicStorageLocation(
    override val device: SubsonicMediaDevice
) : AudioFileStorageLocation {
    override val TAG = "SubsonicLoc"
    override val logger = Logger
    override val storageID: String
        get() = SUBSONIC_STORAGE_ID
    override var indexingStatus: IndexingStatus = IndexingStatus.NOT_INDEXED
    override var isDetached: Boolean = false
    override var isIndexingCancelled: Boolean = false

    @ExperimentalCoroutinesApi
    override fun indexAudioFiles(
        directory: Directory,
        scope: CoroutineScope,
        dispatcher: CoroutineDispatcher
    ): ReceiveChannel<FileLike> {
        logger.debug(TAG, "indexAudioFiles() for Subsonic")
        val exceptionHandler = CoroutineExceptionHandler { _, exc ->
            when (exc) {
                is IOException -> logger.exception(TAG, "I/O exception indexing Subsonic", exc)
                else -> logger.exception(TAG, "Exception indexing Subsonic", exc)
            }
            isIndexingCancelled = false
        }
        return scope.produce(exceptionHandler + dispatcher) {
            try {
                for (item in device.walkTopDown(Unit)) {
                    if (isIndexingCancelled) {
                        logger.debug(TAG, "Cancel indexAudioFiles()")
                        break
                    }
                    val fileLike = item as? SubsonicFileLike ?: continue
                    if (!fileLike.isDirectory) {
                        send(fileLike)
                    }
                }
            } catch (exc: CancellationException) {
                logger.exception(TAG, "Coroutine for indexAudioFiles() was cancelled", exc)
            } catch (exc: Exception) {
                logger.exception(TAG, "Error during Subsonic indexing", exc)
            } finally {
                isIndexingCancelled = false
            }
        }
    }

    override fun walkTopDown(startDirectory: Any, scope: CoroutineScope): Sequence<Any> {
        return device.walkTopDown(startDirectory)
    }

    override suspend fun getDirectoryContents(directory: Directory): List<FileLike> {
        return emptyList()
    }

    override suspend fun getDirectoryContentsPlayable(directory: Directory): List<FileLike> {
        return emptyList()
    }

    override fun getRootURI(): Uri {
        return Uri.Builder()
            .scheme(SUBSONIC_URI_SCHEME)
            .authority(SUBSONIC_STORAGE_ID)
            .appendPath("")
            .build()
    }

    override suspend fun getDataSourceForURI(uri: Uri): MediaDataSource {
        return device.getDataSourceForURI(uri)
    }

    override suspend fun getBufferedDataSourceForURI(uri: Uri): MediaDataSource {
        return device.getBufferedDataSourceForURI(uri)
    }

    override suspend fun getByteArrayForURI(uri: Uri): ByteArray {
        // Handle cover art requests: subsonic://subsonic/art/{coverArtId}
        val pathSegments = uri.pathSegments
        if (pathSegments?.firstOrNull() == "art" && pathSegments.size >= 2) {
            val coverArtId = pathSegments[1]
            return device.getCoverArtBytes(coverArtId)
        }
        throw UnsupportedOperationException("Subsonic does not support raw byte access for: $uri")
    }

    override suspend fun getInputStreamForURI(uri: Uri): InputStream {
        throw UnsupportedOperationException("Subsonic does not support InputStream access")
    }

    override fun close() {
        device.close()
    }

    override fun setDetached() {
        device.isClosed = true
        isDetached = true
    }
}
