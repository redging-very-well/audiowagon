/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.subsonic

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import en.redgwell.audiowagon.log.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.NetworkInterface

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
            // Provide network interface info to Go before starting tsnet.
            // Android blocks netlink syscalls from app sandbox, so Go can't
            // discover interfaces on its own.
            val netInfo = gatherNetworkInfo()
            logger.debug(TAG, "Network info for Go: $netInfo")
            tailnetbridge.Tailnetbridge.setNetworkInfo(netInfo)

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

    /**
     * Gather network interface information using Android APIs and return as JSON
     * for the Go tsnet bridge. Android's ConnectivityManager and Java's
     * NetworkInterface APIs work from the app sandbox, unlike netlink/sysfs.
     */
    private fun gatherNetworkInfo(): String {
        val ifaces = JSONArray()

        try {
            // Use Java's NetworkInterface API — works on Android without netlink
            val enumIfs = NetworkInterface.getNetworkInterfaces() ?: return ifaces.toString()
            for (nif in enumIfs) {
                if (!nif.isUp) continue
                val addrs = nif.interfaceAddresses
                if (addrs.isNullOrEmpty()) continue

                val flags = mutableListOf<String>()
                if (nif.isUp) flags.add("up")
                if (nif.isLoopback) flags.add("loopback")
                if (nif.supportsMulticast()) flags.add("multicast")
                // NetworkInterface doesn't expose broadcast flag directly,
                // but if it has a broadcast address, it supports broadcast
                if (addrs.any { it.broadcast != null }) flags.add("broadcast")

                val addrList = JSONArray()
                for (ia in addrs) {
                    val addr = ia.address ?: continue
                    val hostAddr = addr.hostAddress ?: continue
                    // Strip zone ID from IPv6 link-local (e.g. "fe80::1%wlan0" -> "fe80::1")
                    val cleanAddr = hostAddr.split("%").first()
                    addrList.put("$cleanAddr/${ia.networkPrefixLength}")
                }

                if (addrList.length() == 0) continue

                val obj = JSONObject().apply {
                    put("name", nif.name)
                    put("index", nif.index)
                    put("mtu", try { nif.mtu } catch (_: Exception) { 1500 })
                    put("flags", JSONArray(flags))
                    put("mac", nif.hardwareAddress?.joinToString(":") { "%02x".format(it) } ?: "")
                    put("addrs", addrList)
                }
                ifaces.put(obj)
            }
        } catch (e: Exception) {
            logger.exception(TAG, "Error gathering network interfaces", e)
            // If NetworkInterface fails, try ConnectivityManager as backup
            try {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val activeNetwork = cm?.activeNetwork
                val lp = cm?.getLinkProperties(activeNetwork)
                if (lp != null) {
                    val obj = buildInterfaceFromLinkProperties(lp)
                    if (obj != null) ifaces.put(obj)
                }
            } catch (e2: Exception) {
                logger.exception(TAG, "ConnectivityManager fallback also failed", e2)
            }
        }

        return ifaces.toString()
    }

    private fun buildInterfaceFromLinkProperties(lp: LinkProperties): JSONObject? {
        val ifName = lp.interfaceName ?: return null
        val addrList = JSONArray()
        for (la in lp.linkAddresses) {
            val addr = la.address?.hostAddress?.split("%")?.first() ?: continue
            addrList.put("$addr/${la.prefixLength}")
        }
        if (addrList.length() == 0) return null

        return JSONObject().apply {
            put("name", ifName)
            put("index", 1)
            put("mtu", 1500)
            put("flags", JSONArray(listOf("up", "broadcast", "multicast")))
            put("mac", "")
            put("addrs", addrList)
        }
    }
}
