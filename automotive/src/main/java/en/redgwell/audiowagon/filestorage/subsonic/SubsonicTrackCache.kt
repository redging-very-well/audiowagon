/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.subsonic

import android.content.Context
import en.redgwell.audiowagon.log.Logger
import java.io.File

private const val TAG = "SubsonicCache"
private const val CACHE_DIR_NAME = "subsonic-audio"
private const val DEFAULT_MAX_CACHE_SIZE_MB = 500L

/**
 * Disk cache for Subsonic audio tracks. Stores downloaded tracks as files
 * keyed by song ID, with LRU eviction when the cache exceeds its size limit.
 *
 * Cache location: [Context.getExternalFilesDir]/subsonic-audio/{songId}.bin
 */
class SubsonicTrackCache(context: Context) {
    private val logger = Logger
    private val cacheDir: File = File(context.getExternalFilesDir(null), CACHE_DIR_NAME)
    private val maxCacheSizeBytes: Long = DEFAULT_MAX_CACHE_SIZE_MB * 1024 * 1024

    init {
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
    }

    /**
     * Returns cached track bytes if available, or null if not cached.
     * Touches the file to update its last-modified time for LRU tracking.
     */
    fun get(songId: String): ByteArray? {
        val file = getCacheFile(songId)
        if (!file.exists()) return null
        return try {
            val bytes = file.readBytes()
            // Touch file to mark as recently used
            file.setLastModified(System.currentTimeMillis())
            logger.debug(TAG, "Cache hit for $songId (${bytes.size} bytes)")
            bytes
        } catch (e: Exception) {
            logger.exception(TAG, "Error reading cached track $songId", e)
            file.delete()
            null
        }
    }

    /**
     * Stores track bytes in the cache, evicting old entries if needed.
     */
    fun put(songId: String, data: ByteArray) {
        try {
            evictIfNeeded(data.size.toLong())
            val file = getCacheFile(songId)
            file.writeBytes(data)
            logger.debug(TAG, "Cached $songId (${data.size} bytes)")
        } catch (e: Exception) {
            logger.exception(TAG, "Error caching track $songId", e)
        }
    }

    /**
     * Returns the total size of the cache in bytes.
     */
    fun totalSize(): Long {
        return cacheDir.listFiles()?.sumOf { it.length() } ?: 0
    }

    /**
     * Returns the number of cached tracks.
     */
    fun count(): Int {
        return cacheDir.listFiles()?.size ?: 0
    }

    /**
     * Clears all cached tracks.
     */
    fun clear() {
        cacheDir.listFiles()?.forEach { it.delete() }
        logger.info(TAG, "Cache cleared")
    }

    private fun getCacheFile(songId: String): File {
        // Sanitize song ID for use as filename
        val safeName = songId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(cacheDir, "$safeName.bin")
    }

    /**
     * Evicts least-recently-used files until there's room for [newDataSize] bytes.
     */
    private fun evictIfNeeded(newDataSize: Long) {
        var currentSize = totalSize()
        if (currentSize + newDataSize <= maxCacheSizeBytes) return

        val files = cacheDir.listFiles()?.toMutableList() ?: return
        // Sort by last modified time (oldest first = LRU)
        files.sortBy { it.lastModified() }

        for (file in files) {
            if (currentSize + newDataSize <= maxCacheSizeBytes) break
            val fileSize = file.length()
            if (file.delete()) {
                currentSize -= fileSize
                logger.debug(TAG, "Evicted ${file.name} (${fileSize} bytes)")
            }
        }
    }
}
