/*
SPDX-FileCopyrightText: 2021 MoleMan1024 <moleman1024dev@gmail.com>
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.medialibrary.contenthierarchy

import android.content.Context
import android.support.v4.media.MediaBrowserCompat.MediaItem
import en.redgwell.audiowagon.Util
import en.redgwell.audiowagon.filestorage.data.AudioFile
import en.redgwell.audiowagon.filestorage.AudioFileStorage
import en.redgwell.audiowagon.filestorage.data.Directory
import en.redgwell.audiowagon.filestorage.FileLike
import en.redgwell.audiowagon.log.Logger
import en.redgwell.audiowagon.medialibrary.AudioItem
import en.redgwell.audiowagon.medialibrary.AudioItemLibrary
import kotlinx.coroutines.ExperimentalCoroutinesApi

private const val TAG = "CHFile"
private val logger = Logger

/**
 * A file in the browse view
 */
@ExperimentalCoroutinesApi
class ContentHierarchyFile(
    id: ContentHierarchyID,
    context: Context,
    audioItemLibrary: AudioItemLibrary,
    private val audioFileStorage: AudioFileStorage
) :
    ContentHierarchyElement(id, context, audioItemLibrary) {

    override suspend fun getMediaItems(): List<MediaItem> {
        throw RuntimeException("Not browsable")
    }

    override suspend fun getAudioItems(): List<AudioItem> {
        val items: MutableList<AudioItem> = mutableListOf()
        val storageLocation = audioFileStorage.getPrimaryStorageLocation()
        val parentPath: String
        try {
            parentPath = Util.getParentPath(id.path)
        } catch (exc: RuntimeException) {
            logger.exception(TAG, exc.message.toString(), exc)
            return listOf()
        }
        val directoryURI = Util.createURIForPath(storageLocation.storageID, parentPath.removePrefix("/"))
        val directoryContents: List<FileLike> =
            storageLocation.getDirectoryContentsPlayable(Directory(directoryURI)).sortedBy { it.name.lowercase() }
        directoryContents.filterIsInstance<AudioFile>().forEach {
            val audioFile = AudioFile(Util.createURIForPath(storageLocation.storageID, it.path))
            items += AudioItemLibrary.createAudioItemForFile(audioFile)
        }
        return items
    }

}
