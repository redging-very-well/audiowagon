/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.applemusic

import android.content.Context
import en.redgwell.audiowagon.enums.DeviceAction
import en.redgwell.audiowagon.filestorage.applemusic.api.AppleMusicApiClient
import en.redgwell.audiowagon.filestorage.applemusic.api.AppleMusicTokenManager
import en.redgwell.audiowagon.filestorage.data.DeviceChange
import en.redgwell.audiowagon.log.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private const val TAG = "AMDevConn"
private val logger = Logger

/**
 * Manages the Apple Music "device" connection.
 *
 * Unlike USB which detects physical device attach/detach, Apple Music becomes
 * "connected" when the user authenticates and "disconnected" when they sign out
 * or the token expires.
 *
 * Emits [DeviceChange] events that integrate with the existing observer pattern
 * in [AudioFileStorage].
 */
class AppleMusicDeviceConnections(
    private val context: Context,
    private val scope: CoroutineScope,
    private val tokenManager: AppleMusicTokenManager
) {
    val deviceObservers = mutableListOf<suspend (DeviceChange) -> Unit>()
    private var appleMusicDevice: AppleMusicMediaDevice? = null

    /**
     * Check if Apple Music is configured and authenticated, then emit a CONNECT event.
     * Called during app startup.
     */
    fun initialize() {
        if (!tokenManager.isEnabled()) {
            logger.debug(TAG, "Apple Music is not enabled")
            return
        }
        if (!tokenManager.isAuthenticated()) {
            logger.warning(TAG, "Apple Music is enabled but not authenticated")
            return
        }

        logger.debug(TAG, "Initializing Apple Music connection")
        val apiClient = AppleMusicApiClient(tokenManager)
        appleMusicDevice = AppleMusicMediaDevice(apiClient)

        scope.launch {
            val deviceChange = DeviceChange(
                device = appleMusicDevice,
                action = DeviceAction.CONNECT
            )
            notifyObservers(deviceChange)
        }
    }

    /**
     * Disconnect Apple Music — removes the device from the storage layer.
     */
    fun disconnect() {
        val device = appleMusicDevice ?: return
        logger.debug(TAG, "Disconnecting Apple Music")

        scope.launch {
            val deviceChange = DeviceChange(
                device = device,
                action = DeviceAction.DISCONNECT
            )
            notifyObservers(deviceChange)
        }
        appleMusicDevice = null
    }

    /**
     * Reconnect after re-authentication.
     */
    fun reconnect() {
        disconnect()
        initialize()
    }

    private suspend fun notifyObservers(deviceChange: DeviceChange) {
        deviceObservers.forEach { observer ->
            observer(deviceChange)
        }
    }

    fun getDevice(): AppleMusicMediaDevice? = appleMusicDevice
}
