/*
SPDX-FileCopyrightText: 2021 MoleMan1024 <moleman1024dev@gmail.com>
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage

import android.content.Context
import android.content.pm.ApplicationInfo
import android.media.MediaDataSource
import android.net.Uri
import android.support.v4.media.MediaDescriptionCompat
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import en.redgwell.audiowagon.BuildConfig
import en.redgwell.audiowagon.R
import en.redgwell.audiowagon.SharedPrefs
import en.redgwell.audiowagon.Util
import en.redgwell.audiowagon.authorization.PermissionBehaviour
import en.redgwell.audiowagon.authorization.SDCardDevicePermissions
import en.redgwell.audiowagon.authorization.USBDevicePermissions
import en.redgwell.audiowagon.enums.ContentHierarchyType
import en.redgwell.audiowagon.enums.DeviceAction
import en.redgwell.audiowagon.enums.IndexingStatus
import en.redgwell.audiowagon.enums.StorageAction
import en.redgwell.audiowagon.exceptions.NoSuchDeviceException
import en.redgwell.audiowagon.filestorage.asset.AssetMediaDevice
import en.redgwell.audiowagon.filestorage.asset.AssetStorageLocation
import en.redgwell.audiowagon.filestorage.data.AudioFile
import en.redgwell.audiowagon.filestorage.data.Directory
import en.redgwell.audiowagon.filestorage.data.PlaylistFile
import en.redgwell.audiowagon.filestorage.data.StorageChange
import en.redgwell.audiowagon.filestorage.local.LocalFileMediaDevice
import en.redgwell.audiowagon.filestorage.local.LocalFileStorageLocation
import en.redgwell.audiowagon.filestorage.sd.SDCardAudioDataSource
import en.redgwell.audiowagon.filestorage.sd.SDCardMediaDevice
import en.redgwell.audiowagon.filestorage.sd.SDCardStorageLocation
import en.redgwell.audiowagon.filestorage.subsonic.SubsonicCredentialManager
import en.redgwell.audiowagon.filestorage.subsonic.SubsonicMediaDevice
import en.redgwell.audiowagon.filestorage.subsonic.SubsonicStorageLocation
import en.redgwell.audiowagon.filestorage.subsonic.SubsonicTrackCache
import en.redgwell.audiowagon.filestorage.subsonic.TailscaleManager
import en.redgwell.audiowagon.filestorage.subsonic.api.SubsonicApiClient
import en.redgwell.audiowagon.filestorage.usb.USBAudioDataSource
import en.redgwell.audiowagon.filestorage.usb.USBDeviceConnections
import en.redgwell.audiowagon.filestorage.usb.USBDeviceStorageLocation
import en.redgwell.audiowagon.filestorage.usb.USBMediaDevice
import en.redgwell.audiowagon.log.CrashReporting
import en.redgwell.audiowagon.log.Logger
import en.redgwell.audiowagon.medialibrary.RESOURCE_ROOT_URI
import en.redgwell.audiowagon.medialibrary.contenthierarchy.ContentHierarchyElement
import en.redgwell.audiowagon.medialibrary.contenthierarchy.ContentHierarchyID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.channels.produce
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.io.InputStream
import kotlin.coroutines.coroutineContext

private const val TAG = "AudioFileStor"
private val logger = Logger
private const val SD_CARD_ID = "1404-9F0B"
private const val MAX_NUM_ALBUM_ART_DIRS_TO_CACHE = 100

/**
 * This class manages storage locations and provides functions to index them for audio files
 *
 * We need to implement this ourselves, none of the stuff in https://developer.android.com/training/data-storage will
 * work for USB
 */
@ExperimentalCoroutinesApi
open class AudioFileStorage(
    private val context: Context,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    usbDevicePermissions: USBDevicePermissions,
    private val sharedPrefs: SharedPrefs,
    crashReporting: CrashReporting
) {
    // TODO: this was originally intended to support multiple storage locations, but we only allow a single one now
    private val audioFileStorageLocations: MutableList<AudioFileStorageLocation> = mutableListOf()
    private val audioFileStorageLocationMutex = Mutex()
    var usbDeviceConnections: USBDeviceConnections = USBDeviceConnections(
        context, scope, usbDevicePermissions, sharedPrefs, crashReporting
    )
    private var dataSources = mutableListOf<MediaDataSource>()
    private val dataSourcesMutex = Mutex()
    private var isSuspended = false
    private val fileProducerChannels = mutableListOf<ReceiveChannel<FileLike>>()
    val storageObservers = mutableListOf<(StorageChange) -> Unit>()
    val mediaDevicesForTest = mutableListOf<MediaDevice>()
    private val recentDirToAlbumArtMap = DirectoryToAlbumArtMapCache()
    private var subsonicInitStarted = false
    @Volatile
    var isSubsonicEnabled = false
        private set
    @Volatile
    var isSubsonicInitializing = false
        private set

    private class DirectoryToAlbumArtMapCache : LinkedHashMap<String, FileLike?>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FileLike?>?): Boolean {
            return size > MAX_NUM_ALBUM_ART_DIRS_TO_CACHE
        }
    }

    init {
        logger.debug(TAG, "Init AudioFileStorage()")
        cleanAlbumArtCache()
        initUSBObservers()
        try {
            initAssetsForEmulator()
        } catch (exc: NoSuchDeviceException) {
            logger.exception(TAG, exc.message.toString(), exc)
        }
    }

    private fun initUSBObservers() {
        // this callback is called from a coroutine
        usbDeviceConnections.deviceObservers.add { deviceChange ->
            coroutineContext.ensureActive()
            if (deviceChange.error.isNotBlank()) {
                val storageChange = StorageChange(error = deviceChange.error)
                notifyObservers(storageChange)
                return@add
            }
            when (deviceChange.action) {
                DeviceAction.CONNECT -> deviceChange.device?.let {
                    addDevice(it)
                }
                DeviceAction.DISCONNECT -> deviceChange.device?.let {
                    setAllDataSourcesClosed()
                    detachStorageForDevice(it)
                    removeDevice(it)
                }
                DeviceAction.REFRESH -> {
                    notifyObservers(StorageChange("", StorageAction.REFRESH))
                }
                else -> {
                    // ignore
                }
            }
        }
    }

    /**
     * This is only used to provide demo soundfiles to Google during automatic review of production builds
     */
    @Suppress("KotlinConstantConditions")
    private fun initAssetsForEmulator() {
        logger.verbose(TAG, "initAssetsForEmulator()")
        if (!Util.isRunningInEmulator()) {
            logger.verbose(TAG, "Not on emulator")
            return
        }
        logger.verbose(TAG, "Running on emulator")
        if (!Util.isDebugBuild(context)) {
            logger.debug(TAG, "Running a release build on emulator")
            try {
                // agree to the legal disclaimer automatically in case this is automatically reviewed
                sharedPrefs.setLegalDisclaimerAgreed(context)
                val assetManager = context.assets
                val assetMediaDevice = AssetMediaDevice(assetManager)
                mediaDevicesForTest.add(assetMediaDevice)
            } catch (exc: Exception) {
                logger.exception(TAG, exc.message.toString(), exc)
            }
        } else if (BuildConfig.BUILD_TYPE == Util.BUILD_VARIANT_EMULATOR_SD_CARD) {
            logger.debug(TAG, "Loading SD card for testing in emulator")
            val sdCardMediaDevice = SDCardMediaDevice(context, SD_CARD_ID, "/many_files")
            mediaDevicesForTest.add(sdCardMediaDevice)
        }
    }

    // this will notify the AudioBrowserService
    private fun notifyObservers(storageChange: StorageChange) {
        logger.debug(TAG, "Notifying storage observers: $storageChange")
        storageObservers.forEach { it(storageChange) }
    }

    private fun addDevice(device: MediaDevice) {
        logger.debug(TAG, "Adding device to storage: ${device.getName()}")
        try {
            val storageLocation = createStorageLocationForDevice(device)
            logger.debug(TAG, "Created storage location: $storageLocation")
            runBlocking(dispatcher) {
                audioFileStorageLocationMutex.withLock {
                    if (audioFileStorageLocations.isNotEmpty()) {
                        logger.warning(TAG, "Already a device in storage, clearing: ${audioFileStorageLocations}}")
                        audioFileStorageLocations.clear()
                    }
                    audioFileStorageLocations.add(storageLocation)
                }
            }
            val storageChange = StorageChange(storageLocation.storageID, StorageAction.ADD)
            notifyObservers(storageChange)
        } catch (exc: RuntimeException) {
            logger.exception(TAG, exc.message.toString(), exc)
        }
    }

    private fun createStorageLocationForDevice(device: MediaDevice): AudioFileStorageLocation {
        return when (device) {
            is USBMediaDevice -> {
                USBDeviceStorageLocation(device)
            }
            is SDCardMediaDevice -> {
                SDCardStorageLocation(device)
            }
            is AssetMediaDevice -> {
                AssetStorageLocation(device)
            }
            is LocalFileMediaDevice -> {
                LocalFileStorageLocation(device)
            }
            is SubsonicMediaDevice -> {
                SubsonicStorageLocation(device)
            }
            else -> {
                throw RuntimeException("Unhandled device type when creating storage location: $device")
            }
        }
    }

    private suspend fun removeDevice(device: MediaDevice) {
        var storageLocations: List<AudioFileStorageLocation> = listOf()
        audioFileStorageLocationMutex.withLock {
            logger.debug(Util.TAGCRT(TAG, coroutineContext), "Removing device from storage: ${device.getName()}")
            storageLocations = audioFileStorageLocations.filter { it.device == device }
            logger.debug(Util.TAGCRT(TAG, coroutineContext), "audioFileStorageLocations at start of removeDevice(): $audioFileStorageLocations")
        }
        if (storageLocations.isEmpty()) {
            logger.warning(Util.TAGCRT(TAG, coroutineContext), "Device ${device.getID()} is not in storage (storage is empty)")
            val storageChange = StorageChange(id = "", StorageAction.REMOVE)
            notifyObservers(storageChange)
            return
        }
        val storageLocation = storageLocations.first()
        // we first notify the observers before removing the storage location, the observer will access it
        val storageChange = StorageChange(storageLocation.storageID, StorageAction.REMOVE)
        notifyObservers(storageChange)
        audioFileStorageLocationMutex.withLock {
            // TODO: the initial design of the app allowed for multiple audio file storage locations in parallel, I
            //  gave up on that midway, should re-design the classes a bit
            audioFileStorageLocations.clear()
            logger.debug(
                Util.TAGCRT(TAG, coroutineContext),
                "audioFileStorageLocations cleared at end of removeDevice()"
            )
        }
    }

    private suspend fun detachStorageForDevice(device: MediaDevice) {
        audioFileStorageLocationMutex.withLock {
            logger.debug(
                Util.TAGCRT(TAG, coroutineContext), "Setting storage location for device as already " +
                        "detached: ${device.getName()}"
            )
            val storageLocations: List<AudioFileStorageLocation> =
                audioFileStorageLocations.filter { it.device == device }
            if (storageLocations.isEmpty()) {
                return
            }
            storageLocations.first().setDetached()
        }
    }

    fun updateAttachedDevices(permissionBehaviour: PermissionBehaviour) {
        val isDebugBuild = Util.isDebugBuild(context)
        val isInEmulator = Util.isRunningInEmulator()
        usbDeviceConnections.updateAttachedDevices(permissionBehaviour)
        if (isDebugBuild) {
            // TODO: remove
            val sdCardDevicePermissions = SDCardDevicePermissions(context)
            if (mediaDevicesForTest.any { it is SDCardMediaDevice } && !sdCardDevicePermissions.isPermitted()) {
                logger.warning(TAG, "We do not yet have permission to access an SD card")
                return
            }
            mediaDevicesForTest.forEach {
                addDevice(it)
            }
        } else {
            if (isInEmulator) {
                // release builds in emulator is likely how Google is testing the app during Play Store approval
                mediaDevicesForTest.forEach {
                    addDevice(it)
                }
            }
        }
        // Check if Subsonic streaming is configured and activate it
        initSubsonicIfConfigured()
    }

    /**
     * If Subsonic is enabled and fully configured (server URL, credentials, Tailscale auth key),
     * start the Tailscale connection and register the Subsonic media device.
     * Runs async since Tailscale startup takes a few seconds.
     */
    private fun initSubsonicIfConfigured() {
        if (subsonicInitStarted) return
        val credManager = SubsonicCredentialManager(context)
        isSubsonicEnabled = credManager.isEnabled()
        if (!isSubsonicEnabled) {
            logger.debug(TAG, "Subsonic is not enabled, skipping")
            return
        }
        if (!credManager.isConfigured() || !credManager.isTailscaleConfigured()) {
            logger.debug(TAG, "Subsonic not fully configured, skipping")
            return
        }
        subsonicInitStarted = true
        isSubsonicInitializing = true
        logger.info(TAG, "Subsonic is configured, starting Tailscale and registering device")
        scope.launch(dispatcher) {
            try {
                val tailscale = TailscaleManager(context)
                if (!tailscale.isRunning()) {
                    tailscale.start(credManager.getTailscaleAuthKey(), credManager.getTailscaleHostname())
                }
                val apiClient = SubsonicApiClient(credManager, tailscale)
                val trackCache = SubsonicTrackCache(context)
                val device = SubsonicMediaDevice(apiClient, tailscale, trackCache)
                addDevice(device)
                logger.info(TAG, "Subsonic media device registered successfully")
            } catch (exc: Exception) {
                logger.exception(TAG, "Failed to initialize Subsonic: ${exc.message}", exc)
                subsonicInitStarted = false
            } finally {
                isSubsonicInitializing = false
            }
        }
    }

    /**
     * Called when the Subsonic enabled preference changes.
     * Resets initialization state so the next updateAttachedDevices() will re-evaluate.
     */
    fun reinitSubsonic() {
        logger.info(TAG, "Reinitializing Subsonic connection")
        subsonicInitStarted = false
        isSubsonicInitializing = false
        initSubsonicIfConfigured()
    }

    /**
     * Traverses all files/directories in all storages and produces a list of audio files
     */
    @ExperimentalCoroutinesApi
    fun indexStorageLocations(storageIDs: List<String>): ReceiveChannel<FileLike> {
        if (!storageIDs.all { isStorageIDKnown(it) }) {
            throw RuntimeException("Unknown storage id(s) given in: $storageIDs")
        }
        fileProducerChannels.clear()
        storageIDs.forEach {
            logger.debug(TAG, "Creating file producer channel for storage: $it")
            val storageLoc = getStorageLocationForID(it)
            val rootDirectory = Directory(storageLoc.getRootURI())
            val fileChannel = storageLoc.indexAudioFiles(rootDirectory, scope, dispatcher)
            storageLoc.indexingStatus = IndexingStatus.INDEXING
            fileProducerChannels.add(fileChannel)
        }
        logger.debug(TAG, "Merging file producer channels: $fileProducerChannels")
        return scope.produce(dispatcher) {
            fileProducerChannels.forEach { channel ->
                channel.consumeEach {
                    logger.verbose(TAG, "Channel produced audiofile: $it")
                    if (isClosedForSend) {
                        logger.error(TAG, "File producer channel was closed")
                        return@consumeEach
                    }
                    send(it)
                }
            }
        }
    }

    fun cancelIndexing(cause: CancellationException? = null) {
        logger.debug(TAG, "cancelIndexing()")
        runBlocking(dispatcher) {
            audioFileStorageLocationMutex.withLock {
                audioFileStorageLocations.forEach {
                    it.cancelIndexAudioFiles()
                }
            }
        }
        fileProducerChannels.forEach {
            logger.debug(TAG, "Cancelling audio file producer channel: $it")
            it.cancel(cause)
        }
        fileProducerChannels.clear()
    }

    private fun isStorageIDKnown(storageID: String): Boolean {
        return audioFileStorageLocations.any { it.storageID == storageID }
    }

    fun getStorageLocationForID(storageID: String): AudioFileStorageLocation {
        return runBlocking(dispatcher) {
            audioFileStorageLocationMutex.withLock {
                if (!isStorageIDKnown(storageID)) {
                    throw RuntimeException("Unknown storage id: $storageID")
                }
                return@runBlocking audioFileStorageLocations.first { it.storageID == storageID }
            }
        }
    }

    suspend fun getPrimaryStorageLocation(): AudioFileStorageLocation {
        audioFileStorageLocationMutex.withLock {
            if (audioFileStorageLocations.isEmpty()) {
                throw NoSuchElementException("No storage locations")
            }
            return audioFileStorageLocations.first()
        }
    }

    suspend fun getDataSourceForAudioFile(audioFile: AudioFile): MediaDataSource {
        cleanClosedDataSources()
        val dataSource = getStorageLocationForID(audioFile.storageID).getDataSourceForURI(audioFile.uri)
        dataSourcesMutex.withLock {
            dataSources.add(dataSource)
        }
        return dataSource
    }

    suspend fun getDataSourceForURI(uri: Uri): MediaDataSource {
        cleanClosedDataSources()
        val dataSource = getStorageLocationForURI(uri).getDataSourceForURI(uri)
        dataSourcesMutex.withLock {
            dataSources.add(dataSource)
        }
        return dataSource
    }

    suspend fun getBufferedDataSourceForURI(uri: Uri): MediaDataSource {
        cleanClosedDataSources()
        val dataSource = getStorageLocationForURI(uri).getBufferedDataSourceForURI(uri)
        dataSourcesMutex.withLock {
            dataSources.add(dataSource)
        }
        return dataSource
    }

    private suspend fun cleanClosedDataSources() {
        dataSourcesMutex.withLock {
            dataSources = dataSources.filterNot {
                when (it) {
                    is USBAudioDataSource -> it.isClosed
                    is SDCardAudioDataSource -> it.isClosed
                    else -> true
                }
            }.toMutableList()
        }
    }

    private fun setAllDataSourcesClosed() {
        runBlocking(dispatcher) {
            dataSourcesMutex.withLock {
                dataSources.forEach {
                    when (it) {
                        is USBAudioDataSource -> it.isClosed = true
                        is SDCardAudioDataSource -> it.isClosed = true
                        else -> {
                            // SubsonicAudioDataSource and others — just close them
                            try { it.close() } catch (_: Exception) {}
                        }
                    }
                }
                dataSources = mutableListOf()
            }
        }
    }

    private fun getStorageLocationForURI(uri: Uri): AudioFileStorageLocation {
        val audioFile = AudioFile(uri)
        return getStorageLocationForID(audioFile.storageID)
    }

    suspend fun prepareForEject() {
        var storageLocations: MutableList<AudioFileStorageLocation>
        audioFileStorageLocationMutex.withLock {
            storageLocations = audioFileStorageLocations
        }
        storageLocations.forEach {
            val storageChange = StorageChange(it.storageID, StorageAction.REMOVE)
            notifyObservers(storageChange)
            it.cancelIndexAudioFiles()
            it.close()
        }
        audioFileStorageLocationMutex.withLock {
            audioFileStorageLocations.clear()
        }
        usbDeviceConnections.updateUSBStatusInSettings(R.string.setting_USB_status_ejected)
        notifyObservers(StorageChange("", StorageAction.REFRESH))
    }

    suspend fun enableLogToUSBPreference() {
        usbDeviceConnections.enableLogToUSBPreference()
    }

    fun disableLogToUSBPreference() {
        usbDeviceConnections.disableLogToUSBPreference()
    }

    fun disableLogToUSB() {
        usbDeviceConnections.disableLogToUSB()
    }

    fun getNumAttachedPermittedDevices(): Int {
        return usbDeviceConnections.getNumAttachedPermittedDevices() + mediaDevicesForTest.size
    }

    fun setIndexingStatus(storageID: String, indexingStatus: IndexingStatus) {
        val storageLoc = getStorageLocationForID(storageID)
        storageLoc.indexingStatus = indexingStatus
    }

    suspend fun shutdown() {
        logger.debug(Util.TAGCRT(TAG, coroutineContext), "shutdown()")
        usbDeviceConnections.cancelCoroutines()
        closeDataSources()
        disableLogToUSB()
        audioFileStorageLocationMutex.withLock {
            audioFileStorageLocations.forEach {
                it.cancelIndexAudioFiles()
                it.close()
            }
            audioFileStorageLocations.clear()
        }
        cleanAlbumArtCache()
    }

    suspend fun suspend() {
        logger.debug(Util.TAGCRT(TAG, coroutineContext), "suspend()")
        usbDeviceConnections.cancelCoroutines()
        closeDataSources()
        disableLogToUSB()
        audioFileStorageLocationMutex.withLock {
            audioFileStorageLocations.forEach {
                it.cancelIndexAudioFiles()
                it.close()
            }
            audioFileStorageLocations.clear()
        }
        cleanAlbumArtCache()
        usbDeviceConnections.isSuspended = true
        isSuspended = true
    }

    fun wakeup() {
        isSuspended = false
        usbDeviceConnections.isSuspended = false
    }

    private fun closeDataSources() {
        runBlocking(dispatcher) {
            dataSourcesMutex.withLock {
                dataSources.forEach {
                    try {
                        withTimeout(1000) {
                            @Suppress("BlockingMethodInNonBlockingContext")
                            it.close()
                        }
                    } catch (exc: TimeoutCancellationException) {
                        logger.exception(TAG, "Could not close data source in time", exc)
                    }
                }
                dataSources.clear()
            }
        }
    }

    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    fun getIndexingStatus(): List<IndexingStatus> {
        val indexingStatusList = mutableListOf<IndexingStatus>()
        audioFileStorageLocations.forEach {
            indexingStatusList.add(it.indexingStatus)
        }
        return indexingStatusList
    }

    /**
     * This will determine what files in the browse tree will look like in the GUI
     */
    fun createAudioFileDescription(file: AudioFile): MediaDescriptionCompat {
        val contentHierarchyID = ContentHierarchyID(ContentHierarchyType.FILE)
        contentHierarchyID.path = file.uri.path.toString()
        val builder = MediaDescriptionCompat.Builder().apply {
            setTitle(file.name)
            setIconUri((RESOURCE_ROOT_URI + context.resources.getResourceEntryName(R.drawable.draft)).toUri())
            setMediaId(ContentHierarchyElement.serialize(contentHierarchyID))
            setMediaUri(file.uri)
        }
        return builder.build()
    }

    /**
     * This will determine what directories in the browse tree will look like in the GUI
     */
    fun createDirectoryDescription(directory: Directory): MediaDescriptionCompat {
        val contentHierarchyID = ContentHierarchyID(ContentHierarchyType.DIRECTORY)
        contentHierarchyID.path = directory.uri.path.toString()
        val builder = MediaDescriptionCompat.Builder().apply {
            setTitle(directory.name)
            setIconUri((RESOURCE_ROOT_URI + context.resources.getResourceEntryName(R.drawable.folder)).toUri())
            setMediaId(ContentHierarchyElement.serialize(contentHierarchyID))
            setMediaUri(directory.uri)
        }
        return builder.build()
    }

    fun createPlaylistFileDescription(file: PlaylistFile): MediaDescriptionCompat {
        val contentHierarchyID = ContentHierarchyID(ContentHierarchyType.PLAYLIST)
        contentHierarchyID.path = file.uri.path.toString()
        val builder = MediaDescriptionCompat.Builder().apply {
            setTitle(file.name)
            setIconUri((RESOURCE_ROOT_URI + context.resources.getResourceEntryName(R.drawable.description)).toUri())
            setMediaId(ContentHierarchyElement.serialize(contentHierarchyID))
            setMediaUri(file.uri)
        }
        return builder.build()
    }

    suspend fun areAnyStoragesAvail(): Boolean {
        audioFileStorageLocationMutex.withLock {
            return audioFileStorageLocations.isNotEmpty()
        }
    }

    suspend fun getAlbumArtFileInDirectoryForURI(uri: Uri): FileLike? {
        val directory = Util.getParentPath(AudioFile(uri).path)
        logger.debug(Util.TAGCRT(TAG, coroutineContext), "Looking for album art in directory: $directory")
        if (recentDirToAlbumArtMap.containsKey(directory)) {
            val albumArtInCache = recentDirToAlbumArtMap[directory]
            logger.verbose(
                Util.TAGCRT(TAG, coroutineContext),
                "Returning album art for $directory from cache: ${albumArtInCache?.uri}"
            )
            return albumArtInCache
        }
        val storageLocation = getStorageLocationForURI(uri)
        val directoryURI = Util.createURIForPath(storageLocation.storageID, directory)
        val directoryContents: List<FileLike> = storageLocation.getDirectoryContents(Directory(directoryURI))
        val imageFiles =
            directoryContents.filter { it.name.matches(Regex(".*\\.(jpe?g|png)$", RegexOption.IGNORE_CASE)) }
                .reversed()
        val albumArtFile = imageFiles.firstOrNull {
            it.name.matches(Regex("^(cover|folder|front|index|albumart.*|art\\.).*", RegexOption.IGNORE_CASE))
        }
        recentDirToAlbumArtMap[directory] = albumArtFile
        return albumArtFile
    }

    fun cleanAlbumArtCache() {
        recentDirToAlbumArtMap.clear()
    }

    fun isUpdatingDevices(): Boolean {
        return usbDeviceConnections.isUpdatingDevices.get()
    }

    fun setIsUpdatingDevices(value: Boolean) {
        usbDeviceConnections.isUpdatingDevices.set(value)
    }

    fun isUpdateDevicesCoroutineStarted(): Boolean {
        return usbDeviceConnections.isUpdateDevicesCoroutineStarted.get()
    }

    fun setIsUpdateDevicesCoroutineStarted(value: Boolean) {
        usbDeviceConnections.isUpdateDevicesCoroutineStarted.set(value)
    }

    fun isAnyDeviceAttached(): Boolean {
        return usbDeviceConnections.isAnyDeviceAttached.get()
    }

    fun isAnyDevicePermitted(): Boolean {
        return usbDeviceConnections.isAnyDevicePermitted.get()
    }

    suspend fun getByteArrayForURI(uri: Uri): ByteArray {
        val storageLocation = getStorageLocationForURI(uri)
        return storageLocation.getByteArrayForURI(uri)
    }

    suspend fun getInputStream(uri: Uri): InputStream {
        val storageLocation = getStorageLocationForURI(uri)
        return storageLocation.getInputStreamForURI(uri)
    }

    fun requestUSBPermissionIfMissing() {
        usbDeviceConnections.requestUSBPermissionIfMissing()
    }

    fun isAnyStorageAvailable(): Boolean {
        return runBlocking(dispatcher) {
            return@runBlocking areAnyStoragesAvail()
        }
    }

}
