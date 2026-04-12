/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package de.moleman1024.audiowagon.filestorage.subsonic

import android.content.Context
import de.moleman1024.audiowagon.log.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "TailscaleMgr"

/**
 * Manages the embedded tsnet (Tailscale userspace networking) lifecycle.
 * Wraps the Go AAR produced by gomobile from tailnet-bridge.
 *
 * Calls are delegated to the Go library via JNI:
 *   tailnetbridge.Start(authKey, stateDir, hostname)
 *   tailnetbridge.Stop()
 *   tailnetbridge.HTTPGet(url) -> byte[]
 *   tailnetbridge.HTTPGetRange(url, offset, length) -> (byte[], totalSize)
 *   tailnetbridge.IsRunning() -> bool
 *   tailnetbridge.GetTailscaleIP() -> String
 */
class TailscaleManager(private val context: Context) {
    private val logger = Logger

    private val stateDir: String
        get() = File(context.filesDir, "tailscale").absolutePath

    /**
     * Start the embedded Tailscale node. This joins the tailnet using the
     * provided auth key. The node appears as [hostname] on the tailnet.
     * This is a blocking call that may take several seconds on first use.
     */
    suspend fun start(authKey: String, hostname: String = "audiowagon") = withContext(Dispatchers.IO) {
        if (isRunning()) {
            logger.debug(TAG, "Tailscale already running")
            return@withContext
        }
        logger.debug(TAG, "Starting Tailscale node as '$hostname'")
        try {
            tailnetbridge.Tailnetbridge.start(authKey, stateDir, hostname)
            logger.debug(TAG, "Tailscale started, IP: ${getIP()}")
        } catch (e: Exception) {
            logger.exception(TAG, "Failed to start Tailscale", e)
            throw e
        }
    }

    /**
     * Stop the Tailscale node and clean up resources.
     */
    suspend fun stop() = withContext(Dispatchers.IO) {
        logger.debug(TAG, "Stopping Tailscale")
        try {
            tailnetbridge.Tailnetbridge.stop()
        } catch (e: Exception) {
            logger.exception(TAG, "Error stopping Tailscale", e)
        }
    }

    fun isRunning(): Boolean {
        return try {
            tailnetbridge.Tailnetbridge.isRunning()
        } catch (e: Exception) {
            false
        }
    }

    fun getIP(): String {
        return try {
            tailnetbridge.Tailnetbridge.getTailscaleIP()
        } catch (e: Exception) {
            ""
        }
    }

    /**
     * Perform an HTTP GET through the tailnet. Returns response body as bytes.
     * Used for Subsonic API calls (JSON responses).
     */
    suspend fun httpGet(url: String): ByteArray = withContext(Dispatchers.IO) {
        tailnetbridge.Tailnetbridge.httpGet(url)
    }

    /**
     * Perform an HTTP GET with Range header through the tailnet.
     * Returns (body, totalContentLength). Used for streaming audio.
     */
    suspend fun httpGetRange(url: String, offset: Long, length: Long): Pair<ByteArray, Long> =
        withContext(Dispatchers.IO) {
            val result = tailnetbridge.Tailnetbridge.httpGetRange(url, offset, length)
            Pair(result.data, result.totalSize)
        }
}
