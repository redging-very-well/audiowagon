/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.subsonic

import android.media.MediaDataSource
import en.redgwell.audiowagon.log.Logger
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.math.min

private const val TAG = "SubsonicDS"

/**
 * A [MediaDataSource] that streams audio from a Subsonic server through the tailnet.
 *
 * Android's MediaPlayer calls [readAt] with arbitrary offsets. We handle this by:
 * 1. On first readAt, downloading the entire track into a memory buffer
 *    (Subsonic tracks are typically 3-15MB, well within memory)
 * 2. Subsequent readAt calls serve from the buffer
 *
 * This is simpler and more reliable than HTTP range requests for MediaPlayer,
 * which may seek back and forth unpredictably (especially for MP3 with VBR).
 */
class SubsonicAudioDataSource(
    private val streamUrl: String,
    private val songId: String,
    private val tailscale: TailscaleManager,
    private val trackCache: SubsonicTrackCache?
) : MediaDataSource() {
    private val logger = Logger
    private var audioData: ByteArray? = null
    private var isClosed = false
    private var downloadError: IOException? = null
    private var isDownloading = false

    private fun ensureDownloaded() {
        if (audioData != null) return
        if (downloadError != null) throw downloadError!!
        if (isClosed) throw IOException("DataSource is closed")

        synchronized(this) {
            if (audioData != null) return
            if (isDownloading) return
            isDownloading = true
        }

        try {
            // Check disk cache first
            val cached = trackCache?.get(songId)
            if (cached != null) {
                audioData = cached
                return
            }

            logger.debug(TAG, "Downloading audio from Subsonic: $streamUrl")
            val data = runBlocking {
                tailscale.httpGet(streamUrl)
            }
            logger.debug(TAG, "Downloaded ${data.size} bytes")
            audioData = data

            // Store in disk cache
            trackCache?.put(songId, data)
        } catch (e: Exception) {
            val ioException = IOException("Failed to download audio: ${e.message}", e)
            downloadError = ioException
            throw ioException
        } finally {
            isDownloading = false
        }
    }

    override fun readAt(position: Long, buffer: ByteArray?, offset: Int, size: Int): Int {
        if (buffer == null || isClosed) return -1

        try {
            ensureDownloaded()
        } catch (e: IOException) {
            return -1
        }

        val data = audioData ?: return -1
        if (position >= data.size) return -1

        val available = data.size - position.toInt()
        val bytesToRead = min(size, available)
        if (bytesToRead <= 0) return -1

        System.arraycopy(data, position.toInt(), buffer, offset, bytesToRead)
        return bytesToRead
    }

    override fun getSize(): Long {
        try {
            ensureDownloaded()
        } catch (_: IOException) {
            return -1
        }
        return audioData?.size?.toLong() ?: -1
    }

    override fun close() {
        isClosed = true
        audioData = null
    }
}
