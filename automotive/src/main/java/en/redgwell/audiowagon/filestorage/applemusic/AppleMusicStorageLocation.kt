/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.applemusic

import android.media.MediaDataSource
import android.net.Uri
import en.redgwell.audiowagon.enums.IndexingStatus
import en.redgwell.audiowagon.filestorage.AudioFileStorageLocation
import en.redgwell.audiowagon.filestorage.FileLike
import en.redgwell.audiowagon.filestorage.applemusic.api.APPLE_MUSIC_STORAGE_ID
import en.redgwell.audiowagon.filestorage.data.AudioFile
import en.redgwell.audiowagon.filestorage.data.Directory
import en.redgwell.audiowagon.log.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.produce
import java.io.IOException
import java.io.InputStream

/**
 * Storage location for Apple Music content.
 *
 * Implements [AudioFileStorageLocation] to integrate Apple Music into the existing
 * file storage / indexing pipeline. Unlike filesystem-based locations, this one:
 *
 * 1. Overrides [indexAudioFiles] to produce [AppleMusicFileLike] items directly
 *    from the API (no filesystem walking needed)
 * 2. Provides pre-populated metadata on each item (no MediaMetadataRetriever needed)
 * 3. Throws [UnsupportedOperationException] for data source methods (DRM playback
 *    goes through WebView)
 */
class AppleMusicStorageLocation(
    override val device: AppleMusicMediaDevice
) : AudioFileStorageLocation {
    override val TAG = "AMStorLoc"
    override val logger = Logger
    override val storageID: String
        get() = APPLE_MUSIC_STORAGE_ID
    override var indexingStatus: IndexingStatus = IndexingStatus.NOT_INDEXED
    override var isDetached: Boolean = false
    override var isIndexingCancelled: Boolean = false

    /**
     * Override the default indexing to produce [AppleMusicFileLike] items from the API.
     * The default implementation in [AudioFileStorageLocation] walks a filesystem,
     * which doesn't apply to a streaming service.
     */
    @ExperimentalCoroutinesApi
    override fun indexAudioFiles(
        directory: Directory,
        scope: CoroutineScope,
        dispatcher: CoroutineDispatcher
    ): ReceiveChannel<FileLike> {
        logger.debug(TAG, "indexAudioFiles() for Apple Music")
        val exceptionHandler = CoroutineExceptionHandler { _, exc ->
            when (exc) {
                is IOException -> {
                    logger.exception(TAG, "I/O exception indexing Apple Music", exc)
                }
                else -> {
                    logger.exception(TAG, "Exception indexing Apple Music", exc)
                }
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
                    val fileLike = item as? AppleMusicFileLike ?: continue
                    if (!fileLike.isDirectory) {
                        send(fileLike)
                    }
                }
            } catch (exc: Exception) {
                logger.exception(TAG, "Error during Apple Music indexing", exc)
            } finally {
                isIndexingCancelled = false
            }
        }
    }

    override fun walkTopDown(startDirectory: Any, scope: CoroutineScope): Sequence<Any> {
        return device.walkTopDown(startDirectory)
    }

    override fun createDirectoryFromFileInIndex(file: Any): FileLike {
        val amFile = file as AppleMusicFileLike
        return AppleMusicFileLike(
            uri = amFile.uri,
            isDirectory = true,
            itemType = AppleMusicItemType.DIRECTORY
        )
    }

    override fun createAudioFileFromFileInIndex(file: Any): FileLike {
        // Apple Music items come pre-populated with metadata
        return file as AppleMusicFileLike
    }

    override suspend fun getDirectoryContents(directory: Directory): List<FileLike> {
        // Apple Music doesn't have a directory structure in the traditional sense.
        // The content hierarchy handles browsing via ContentHierarchy* classes.
        return emptyList()
    }

    override suspend fun getDirectoryContentsPlayable(directory: Directory): List<FileLike> {
        return getDirectoryContents(directory)
    }

    override fun getRootURI(): Uri {
        return Uri.Builder()
            .scheme("applemusic")
            .authority(APPLE_MUSIC_STORAGE_ID)
            .appendPath("")
            .build()
    }

    override suspend fun getDataSourceForURI(uri: Uri): MediaDataSource {
        throw UnsupportedOperationException(
            "Apple Music playback uses WebView + MusicKit JS, not MediaDataSource"
        )
    }

    override suspend fun getBufferedDataSourceForURI(uri: Uri): MediaDataSource {
        throw UnsupportedOperationException(
            "Apple Music playback uses WebView + MusicKit JS, not MediaDataSource"
        )
    }

    override suspend fun getByteArrayForURI(uri: Uri): ByteArray {
        throw UnsupportedOperationException("Apple Music does not support raw byte access")
    }

    override suspend fun getInputStreamForURI(uri: Uri): InputStream {
        throw UnsupportedOperationException("Apple Music does not support InputStream access")
    }

    override fun close() {
        device.close()
    }

    override fun setDetached() {
        device.isClosed = true
        isDetached = true
    }

    override fun toString(): String {
        return "AppleMusicStorageLocation{$storageID}"
    }
}
