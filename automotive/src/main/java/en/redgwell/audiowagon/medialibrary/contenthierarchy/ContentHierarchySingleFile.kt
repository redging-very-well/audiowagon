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
import en.redgwell.audiowagon.medialibrary.AudioItem
import en.redgwell.audiowagon.medialibrary.AudioItemLibrary
import kotlinx.coroutines.ExperimentalCoroutinesApi

/**
 * A single file is requested (used when preparing playback queue from persistent data)
 */
@ExperimentalCoroutinesApi
class ContentHierarchySingleFile(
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
        val audioFile = AudioFile(Util.createURIForPath(storageLocation.storageID, id.path))
        items += AudioItemLibrary.createAudioItemForFile(audioFile)
        return items
    }

}
