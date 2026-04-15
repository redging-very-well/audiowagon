/*
SPDX-FileCopyrightText: 2021 MoleMan1024 <moleman1024dev@gmail.com>
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.activities

import android.content.Intent
import android.content.SharedPreferences
import android.content.Context
import android.os.Bundle
import android.text.format.Formatter.formatShortFileSize
import android.widget.Toast
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.lifecycleScope
import androidx.preference.*
import en.redgwell.audiowagon.*
import en.redgwell.audiowagon.R
import en.redgwell.audiowagon.log.Logger
import en.redgwell.audiowagon.enums.MetadataReadSetting
import en.redgwell.audiowagon.filestorage.subsonic.SubsonicCredentialManager
import en.redgwell.audiowagon.filestorage.subsonic.TailscaleManager
import en.redgwell.audiowagon.filestorage.subsonic.api.SubsonicApiClient
import en.redgwell.audiowagon.medialibrary.AlbumArtLibrary.Companion.getStorageRootDir
import en.redgwell.audiowagon.repository.AUDIOITEM_REPO_DB_PREFIX
import kotlinx.coroutines.*
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.*

private const val TAG = "SettingsFragm"
private val logger = Logger
private const val PREF_EJECT = "eject"
private const val PREF_DATABASE_STATUS = "databaseStatus"
private const val PREF_MANAGE_STORAGE = "manageStorage"
private const val PREF_LEGAL_DISCLAIMER = "legalDisclaimer"
private const val PREF_READ_METADATA_NOW = "readMetaDataNow"
private const val PREF_VERSION = "version"
private const val PREF_TAILSCALE_PASTE_AUTH_KEY = "tailscaleFetchAuthKey"
private const val PREF_TAILSCALE_TEST_CONNECTION = "tailscaleTestConnection"
private const val PREF_TAILSCALE_CONNECTION_STATUS = "tailscaleConnectionStatus"
private const val PREF_SUBSONIC_TEST_CONNECTION = "subsonicTestConnection"
private const val PREF_SUBSONIC_CONNECTION_STATUS = "subsonicConnectionStatus"

@ExperimentalCoroutinesApi
class SettingsFragment : PreferenceFragmentCompat() {
    private var updateDatabaseStatusJob: Job? = null
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { sharedPreferences, key ->
        run {
            logger.debug(TAG, "sharedPrefChanged(key=$key)")
            when (key) {
                SHARED_PREF_USB_STATUS -> {
                    updateUSBAndEjectStatus(sharedPreferences)
                    updateDatabaseStatusJob?.cancelChildren()
                    updateDatabaseStatusJob = lifecycleScope.launch(dispatcher) {
                        // the database is marked as in-use a bit later
                        delay(100)
                        updateDatabaseStatus()
                        updateDatabaseStatusJob = null
                    }
                }
                SHARED_PREF_ENABLE_REPLAYGAIN -> {
                    updateReplayGainSwitch(sharedPreferences)
                }
                SHARED_PREF_SHOW_ALBUM_ART -> {
                    updateShowAlbumArtSwitch(sharedPreferences)
                }
                SHARED_PREF_READ_METADATA -> {
                    updateReadMetadataList(sharedPreferences)
                    updateReadMetadataNowButton(sharedPreferences)
                    val metadataReadSettingStr = getSharedPrefs().getMetadataReadSetting(sharedPreferences)
                    getParentSettingsActivity().setMetadataReadSetting(metadataReadSettingStr)
                }
                SHARED_PREF_AUDIOFOCUS -> {
                    updateAudioFocusList(sharedPreferences)
                    val audioFocusSettingStr = getSharedPrefs().getAudioFocusSetting(sharedPreferences)
                    getParentSettingsActivity().setAudioFocusSetting(audioFocusSettingStr)
                }
                SHARED_PREF_INCR_PLAYBACK_SPEED -> {
                    updateIncreasedPlaybackSpeed(sharedPreferences)
                    getParentSettingsActivity().notifyIncreasedPlaybackSpeedSettingChanged()
                }
                SHARED_PREF_ALBUM_STYLE -> {
                    updateAlbumStyleList(sharedPreferences)
                    val albumStyleStr = getSharedPrefs().getAlbumStyleSetting(sharedPreferences)
                    getParentSettingsActivity().setAlbumStyleSetting(albumStyleStr)
                }
                else -> {
                    if (key?.startsWith(SHARED_PREF_VIEW_TAB_PREFIX) == true) {
                        updateViewTabs(sharedPreferences)
                        val viewTabs = mutableListOf<String>()
                        for (viewTabNum in 0 until NUM_VIEW_TABS) {
                            viewTabs.add(getSharedPrefs().getViewTabSetting(viewTabNum, sharedPreferences))
                        }
                        getParentSettingsActivity().setViewTabSettings(viewTabs)
                    } else {
                        // ignore
                    }
                }
            }
        }
    }
    private val subsonicPrefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            "subsonicServerUrl", "subsonicUsername", "subsonicPassword",
            "tailscaleAuthKey", "tailscaleAuthKeyUrl", "tailscaleHostname" -> {
                updateSubsonicSettingsSummaries()
            }
            "subsonicEnabled" -> {
                updateSubsonicSettingsSummaries()
                try {
                    getParentSettingsActivity().reinitSubsonic()
                } catch (exc: Exception) {
                    logger.exception(TAG, "Failed to reinit Subsonic: ${exc.message}", exc)
                }
            }
        }
    }
    private val manageStorageListener = Preference.OnPreferenceChangeListener { _, newValue ->
        val entriesToDelete = newValue as HashSet<*>
        logger.debug(TAG, entriesToDelete.toString())
        entriesToDelete.forEach {
            val databaseFile = File(it as String)
            deleteDatabaseAndAlbumArt(databaseFile)
        }
        // return false to not store the checked entries
        false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        logger.debug(TAG, "onCreate()")
        super.onCreate(savedInstanceState)
        preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(listener)
        preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(subsonicPrefListener)
        val multiListPref = findPreference<MultiSelectListPreference>(PREF_MANAGE_STORAGE)
        multiListPref?.onPreferenceChangeListener = manageStorageListener
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        logger.debug(TAG, "onCreatePreferences(rootKey=${rootKey})")
        setPreferencesFromResource(R.xml.preferences, rootKey)
        setSummaryProviderDisplayAlbumSetting()
        updateFromSharedPrefs(preferenceManager.sharedPreferences)
        updateDatabaseStatus()
        updateDatabaseFilesAndCachedAlbumArt()
        updateSubsonicSettingsSummaries()
    }

    private fun setSummaryProviderDisplayAlbumSetting() {
        val pref = findPreference<ListPreference>(SHARED_PREF_ALBUM_STYLE)
        pref?.summaryProvider = Preference.SummaryProvider<ListPreference> { preference ->
            "${preference.entry}\n${context?.getString(R.string.setting_requires_media_center_restart)}"
        }
    }

    private fun updateFromSharedPrefs(sharedPreferences: SharedPreferences?) {
        updateLogToUSB(sharedPreferences)
        updateCrashReporting(sharedPreferences)
        updateReplayGainSwitch(sharedPreferences)
        updateAudioFocusList(sharedPreferences)
        updateIncreasedPlaybackSpeed(sharedPreferences)
        updateAlbumStyleList(sharedPreferences)
        updateShowAlbumArtSwitch(sharedPreferences)
        updateViewTabs(sharedPreferences)
        updateReadMetadataList(sharedPreferences)
        updateReadMetadataNowButton(sharedPreferences)
        updateUSBAndEjectStatus(sharedPreferences)
    }

    private fun updateLogToUSB(sharedPreferences: SharedPreferences?) {
        val logToUSBPref = findPreference<SwitchPreferenceCompat>(SHARED_PREF_LOG_TO_USB)
        logToUSBPref?.isVisible = true
        val value = getSharedPrefs().isLogToUSBEnabled(sharedPreferences)
        logToUSBPref?.isChecked = value
        logger.debug(TAG, "${SHARED_PREF_LOG_TO_USB}=${value}")
    }

    private fun updateCrashReporting(sharedPreferences: SharedPreferences?) {
        val value = getSharedPrefs().isCrashReportingEnabled(sharedPreferences)
        findPreference<SwitchPreferenceCompat>(SHARED_PREF_CRASH_REPORTING)?.isChecked = value
        logger.debug(TAG, "${SHARED_PREF_CRASH_REPORTING}=${value}")
    }

    private fun updateReplayGainSwitch(sharedPreferences: SharedPreferences?) {
        val value = getSharedPrefs().isReplayGainEnabled(sharedPreferences)
        findPreference<SwitchPreferenceCompat>(SHARED_PREF_ENABLE_REPLAYGAIN)?.isChecked = value
        logger.debug(TAG, "${SHARED_PREF_ENABLE_REPLAYGAIN}=${value}")
    }

    private fun updateShowAlbumArtSwitch(sharedPreferences: SharedPreferences?) {
        val value = getSharedPrefs().isShowAlbumArtEnabled(sharedPreferences)
        findPreference<SwitchPreferenceCompat>(SHARED_PREF_SHOW_ALBUM_ART)?.isChecked = value
        logger.debug(TAG, "${SHARED_PREF_SHOW_ALBUM_ART}=${value}")
    }

    private fun updateReadMetadataList(sharedPreferences: SharedPreferences?) {
        val metadataReadSetting = getSharedPrefs().getMetadataReadSetting(sharedPreferences)
        findPreference<ListPreference>(SHARED_PREF_READ_METADATA)?.value = metadataReadSetting
        logger.debug(TAG, "${SHARED_PREF_READ_METADATA}=${metadataReadSetting}")
    }

    private fun updateReadMetadataNowButton(sharedPreferences: SharedPreferences?) {
        val usbStatusValue = getSharedPrefs().getUSBStatusResID(sharedPreferences)
        if (usbStatusValue in listOf(
                R.string.setting_USB_status_ejected,
                R.string.setting_USB_status_not_connected
            )
        ) {
            findPreference<Preference>(PREF_READ_METADATA_NOW)?.isEnabled = false
            return
        }
        val isMetadataReadSetToManual = isMetadataReadSetToManual(sharedPreferences)
        findPreference<Preference>(PREF_READ_METADATA_NOW)?.isEnabled = isMetadataReadSetToManual
    }

    private fun isMetadataReadSetToManual(sharedPreferences: SharedPreferences?): Boolean {
        val metadataReadSetting = getSharedPrefs().getMetadataReadSetting(sharedPreferences)
        return metadataReadSetting == MetadataReadSetting.MANUALLY.name
    }

    private fun updateAudioFocusList(sharedPreferences: SharedPreferences?) {
        val audioFocusSetting = getSharedPrefs().getAudioFocusSetting(sharedPreferences)
        findPreference<ListPreference>(SHARED_PREF_AUDIOFOCUS)?.value = audioFocusSetting
        logger.debug(TAG, "${SHARED_PREF_AUDIOFOCUS}=${audioFocusSetting}")
    }

    private fun updateIncreasedPlaybackSpeed(sharedPreferences: SharedPreferences?) {
        val increasedPlaybackSpeedSetting = getSharedPrefs().getIncreasedPlaybackSpeedSetting(sharedPreferences)
        findPreference<ListPreference>(SHARED_PREF_INCR_PLAYBACK_SPEED)?.value = increasedPlaybackSpeedSetting.name
        logger.debug(TAG, "${SHARED_PREF_INCR_PLAYBACK_SPEED}=${increasedPlaybackSpeedSetting}")
    }

    private fun updateAlbumStyleList(sharedPreferences: SharedPreferences?) {
        val albumStyleSetting = getSharedPrefs().getAlbumStyleSetting(sharedPreferences)
        findPreference<ListPreference>(SHARED_PREF_ALBUM_STYLE)?.value = albumStyleSetting
    }

    private fun updateViewTabs(sharedPreferences: SharedPreferences?) {
        for (viewTabNum in 0 until NUM_VIEW_TABS) {
            val viewTabSetting = getSharedPrefs().getViewTabSetting(viewTabNum, sharedPreferences)
            findPreference<ListPreference>("${SHARED_PREF_VIEW_TAB_PREFIX}${viewTabNum}")?.value = viewTabSetting
        }
    }

    private fun updateUSBAndEjectStatus(sharedPreferences: SharedPreferences?) {
        val value = getSharedPrefs().getUSBStatusResID(sharedPreferences)
        var text = context?.getString(R.string.setting_USB_status_unknown)
        try {
            text = context?.getString(value)
            logger.debug(TAG, "updateUSBStatus(): $text")
        } catch (exc: RuntimeException) {
            logger.exception(TAG, "Invalid resource id: $value", exc)
        }
        if (text == null) {
            logger.warning(TAG, "text is null")
            return
        }
        val usbStatusPref = findPreference<Preference>(SHARED_PREF_USB_STATUS)
        val ejectPref = findPreference<Preference>(PREF_EJECT)
        usbStatusPref?.isVisible = true
        ejectPref?.isVisible = true
        usbStatusPref?.summary = text
        @Suppress("KotlinConstantConditions")
        if (BuildConfig.BUILD_TYPE != Util.BUILD_VARIANT_EMULATOR_SD_CARD
            && value in listOf(R.string.setting_USB_status_ejected, R.string.setting_USB_status_not_connected)
        ) {
            disableSettingsThatNeedRemovableDrive()
        } else {
            enableSettingsThatNeedRemovableDrive(sharedPreferences)
        }
    }

    private fun enableSettingsThatNeedRemovableDrive(sharedPreferences: SharedPreferences?) {
        val ejectPref = findPreference<Preference>(PREF_EJECT)
        ejectPref?.isEnabled = true
        val isMetadataReadSetToManual = isMetadataReadSetToManual(sharedPreferences)
        if (!isMetadataReadSetToManual) {
            return
        }
        val readMetadataNowPref = findPreference<Preference>(PREF_READ_METADATA_NOW)
        readMetadataNowPref?.isEnabled = true
    }

    private fun disableSettingsThatNeedRemovableDrive() {
        val ejectPref = findPreference<Preference>(PREF_EJECT)
        ejectPref?.isEnabled = false
        val readMetadataNowPref = findPreference<Preference>(PREF_READ_METADATA_NOW)
        readMetadataNowPref?.isEnabled = false
    }

    private fun updateDatabaseFilesAndCachedAlbumArt() {
        logger.debug(TAG, "updateDatabaseFilesAndCachedAlbumArt()")
        val multiListPref = findPreference<MultiSelectListPreference>(PREF_MANAGE_STORAGE)
        val entries = mutableListOf<Pair<String, String>>()
        var databaseFiles: List<File> = listOf()
        try {
            databaseFiles = getDatabaseFilesNotInUse()
        } catch (exc: IOException) {
            logger.exception(TAG, exc.message.toString(), exc)
        } catch (exc: RuntimeException) {
            logger.exception(TAG, exc.message.toString(), exc)
        }
        databaseFiles.forEach {
            val albumArtCacheDir: File? = getAlbumArtCacheDirForDatabaseFile(it)
            entries.add(Pair(it.absolutePath, createManageStorageGUIListEntry(it, albumArtCacheDir)))
        }
        multiListPref?.entryValues = entries.map { it.first }.toTypedArray()
        multiListPref?.entries = entries.map { it.second }.toTypedArray()
    }

    private fun getAlbumArtCacheDirForDatabaseFile(databaseFile: File): File? {
        val fileStorageID = shortenDatabaseName(databaseFile.name)
        val storageRootDir = context?.applicationContext?.let { getStorageRootDir(it, fileStorageID) }
        if (storageRootDir == null || !storageRootDir.exists()) {
            return null
        }
        return storageRootDir
    }

    private fun createManageStorageGUIListEntry(databaseFile: File, albumArtRootDir: File?): String {
        val fileStorageID = shortenDatabaseName(databaseFile.name)
        var fileSizeStr = "???"
        var lastModifiedDateStr = "???"
        try {
            var totalSizeBytes = databaseFile.length()
            logger.debug(TAG, "Database file $databaseFile size: $totalSizeBytes bytes")
            // FIXME: this can lead to an ANR if it takes too long
            val albumArtDirSize = albumArtRootDir?.walkTopDown()?.filter { it.isFile }?.map { it.length() }?.sum() ?: 0
            logger.debug(TAG, "Album art directory $albumArtRootDir size: $albumArtDirSize bytes")
            totalSizeBytes += albumArtDirSize
            fileSizeStr = formatShortFileSize(context, totalSizeBytes)
        } catch (exc: Exception) {
            logger.exception(TAG, exc.message.toString(), exc)
        }
        try {
            val lastModifiedMS = databaseFile.lastModified()
            val lastModifiedDate = Date(lastModifiedMS)
            lastModifiedDateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(lastModifiedDate)
        } catch (exc: Exception) {
            logger.exception(TAG, exc.message.toString(), exc)
        }
        return "\u26C3 ${fileStorageID}\n     $fileSizeStr \u2014 $lastModifiedDateStr"
    }

    private fun deleteFile(file: File) {
        logger.debug(TAG, "Deleting file: $file")
        if (!file.exists()) {
            throw IOException("Database file does not exist: $file")
        }
        if (!file.isFile) {
            throw IOException("Not a database file: $file")
        }
        val success = file.delete()
        if (!success) {
            throw IOException("Could not delete database file: $file")
        }
    }

    private fun getDatabaseFilesNotInUse(): List<File> {
        val databaseFiles = getDatabasesFiles()
        return databaseFiles.filterNot { isDatabaseFileInUse(it) }
    }

    private fun getDatabaseNameInUse(): String {
        val databaseFiles = getDatabasesFiles()
        val databasesInUse = databaseFiles.filter { isDatabaseFileInUse(it) }
        if (databasesInUse.isEmpty()) {
            return context?.getString(R.string.setting_USB_status_not_connected) ?: ""
        }
        return shortenDatabaseName(databasesInUse.first().name)
    }

    // Shortens the metadata database name .sqlite filename for showing on GUI. Is equal to FileStorage ID
    private fun shortenDatabaseName(fileName: String): String {
        try {
            val shortName = fileName.replace("^${AUDIOITEM_REPO_DB_PREFIX}(aw-)?".toRegex(), "")
            return shortName.replace("\\.sqlite.*$".toRegex(), "")
        } catch (exc: Exception) {
            logger.exception(TAG, exc.message.toString(), exc)
            return fileName
        }
    }

    private fun getDatabasesFiles(): List<File> {
        val databasesDir = File(context?.dataDir.toString() + "/databases")
        if (!databasesDir.exists()) {
            throw FileNotFoundException("No databases directory")
        }
        return databasesDir.listFiles { _, name -> name.endsWith(".sqlite") }?.toList()?.sorted()
            ?: throw RuntimeException("Could not get database files")
    }

    private fun isDatabaseFileInUse(file: File): Boolean {
        val writeHeadLogFilePath = file.absolutePath + "-wal"
        return File(writeHeadLogFilePath).exists()
    }

    private fun updateDatabaseStatus() {
        val pref = findPreference<Preference>(PREF_DATABASE_STATUS)
        try {
            pref?.summary = getDatabaseNameInUse()
        } catch (exc: RuntimeException) {
            logger.exception(TAG, exc.message.toString(), exc)
        } catch (exc: IOException) {
            logger.exception(TAG, exc.message.toString(), exc)
        }
    }

    @VisibleForTesting(otherwise = VisibleForTesting.Companion.PRIVATE)
    fun deleteDatabaseAndAlbumArt(databaseFile: File) {
        logger.debug(TAG, "User marked database file for deletion: $databaseFile")
        try {
            deleteFile(databaseFile)
        } catch (exc: IOException) {
            logger.exception(TAG, exc.message.toString(), exc)
        }
        val albumArtCacheDir: File? = getAlbumArtCacheDirForDatabaseFile(databaseFile)
        if (albumArtCacheDir != null && albumArtCacheDir.exists()) {
            logger.debug(TAG, "User marked album art cache directory for deletion: $albumArtCacheDir")
            albumArtCacheDir.deleteRecursively()
        }
    }

    override fun onResume() {
        logger.debug(TAG, "onResume()")
        super.onResume()
    }

    override fun onPause() {
        logger.debug(TAG, "onPause()")
        super.onPause()
    }

    override fun onDestroy() {
        logger.debug(TAG, "onDestroy()")
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(listener)
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(subsonicPrefListener)
        super.onDestroy()
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        // this shows the state when the user clicks the preference, before it is being updated via SharedPreferences
        logger.debug(TAG, "onPreferenceTreeClick(preference=$preference)")
        val settingsActivity = getParentSettingsActivity()
        try {
            when (preference.key) {
                SHARED_PREF_LOG_TO_USB -> {
                    if ((preference as SwitchPreferenceCompat).isChecked) {
                        settingsActivity.enableLogToUSB()
                    } else {
                        settingsActivity.disableLogToUSB()
                    }
                }
                SHARED_PREF_CRASH_REPORTING -> {
                    if ((preference as SwitchPreferenceCompat).isChecked) {
                        settingsActivity.enableCrashReporting()
                    } else {
                        settingsActivity.disableCrashReporting()
                    }
                }
                PREF_LEGAL_DISCLAIMER -> {
                    val showLegalDisclaimerIntent = Intent(context, LegalDisclaimerActivity::class.java)
                    startActivity(showLegalDisclaimerIntent)
                }
                PREF_EJECT -> {
                    settingsActivity.eject()
                }
                PREF_READ_METADATA_NOW -> {
                    settingsActivity.readMetadataNow()
                }
                SHARED_PREF_ENABLE_REPLAYGAIN -> {
                    if ((preference as SwitchPreferenceCompat).isChecked) {
                        settingsActivity.enableReplayGain()
                    } else {
                        settingsActivity.disableReplayGain()
                    }
                }
                SHARED_PREF_SHOW_ALBUM_ART -> {
                    if ((preference as SwitchPreferenceCompat).isChecked) {
                        settingsActivity.enableShowAlbumArt()
                    } else {
                        settingsActivity.disableShowAlbumArt()
                    }
                }
                PREF_MANAGE_STORAGE -> {
                    updateDatabaseFilesAndCachedAlbumArt()
                }
                PREF_VERSION -> {
                    settingsActivity.showLog()
                }
                PREF_TAILSCALE_PASTE_AUTH_KEY -> {
                    fetchAuthKeyFromUrl()
                }
                PREF_TAILSCALE_TEST_CONNECTION -> {
                    testTailscaleConnection()
                }
                PREF_SUBSONIC_TEST_CONNECTION -> {
                    testSubsonicConnection()
                }
            }
        } catch (exc: RuntimeException) {
            logger.exception(TAG, exc.message.toString(), exc)
            revertSwitch(preference)
        }
        return super.onPreferenceTreeClick(preference)
    }

    private fun revertSwitch(preference: Preference) {
        when (preference.key) {
            SHARED_PREF_LOG_TO_USB,
            SHARED_PREF_CRASH_REPORTING,
            SHARED_PREF_ENABLE_EQUALIZER,
            SHARED_PREF_ENABLE_REPLAYGAIN -> {
                val switch = (preference as SwitchPreferenceCompat)
                switch.isChecked = !switch.isChecked
            }
        }
    }

    private fun getParentSettingsActivity(): SettingsActivity {
        return activity as SettingsActivity
    }

    // --- Subsonic / Tailscale settings ---

    private fun updateSubsonicSettingsSummaries() {
        val ctx = context ?: return
        val credManager = SubsonicCredentialManager(ctx)

        // Password: show "Password set" or "Not set"
        val passwordPref = findPreference<EditTextPreference>("subsonicPassword")
        passwordPref?.summary = if (credManager.getPassword().isNotBlank()) {
            getString(R.string.setting_subsonic_password_set)
        } else {
            getString(R.string.setting_subsonic_password_not_set)
        }

        // Fetch auth key button: show current key status
        val fetchPref = findPreference<Preference>(PREF_TAILSCALE_PASTE_AUTH_KEY)
        val authKey = credManager.getTailscaleAuthKey()
        fetchPref?.summary = if (authKey.isNotBlank()) {
            getString(R.string.setting_tailscale_auth_key_set, authKey.take(8))
        } else {
            getString(R.string.setting_tailscale_auth_key_not_set)
        }
    }

    private fun fetchAuthKeyFromUrl() {
        val ctx = context ?: return
        val credManager = SubsonicCredentialManager(ctx)
        val url = credManager.getTailscaleAuthKeyUrl()

        val fetchPref = findPreference<Preference>(PREF_TAILSCALE_PASTE_AUTH_KEY)
        fetchPref?.summary = getString(R.string.setting_tailscale_auth_key_fetching)

        if (url.isBlank()) {
            fetchPref?.summary = "❌ Auth key URL not set"
            return
        }

        lifecycleScope.launch {
            try {
                val key = withContext(Dispatchers.IO) {
                    val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                    connection.connectTimeout = 5000
                    connection.readTimeout = 5000
                    try {
                        val responseCode = connection.responseCode
                        if (responseCode != 200) {
                            throw IOException("HTTP $responseCode from $url")
                        }
                        connection.inputStream.bufferedReader().readText().trim()
                    } finally {
                        connection.disconnect()
                    }
                }

                if (key.isNotBlank()) {
                    credManager.setTailscaleAuthKey(key)
                    updateSubsonicSettingsSummaries()
                    Toast.makeText(ctx, R.string.setting_tailscale_auth_key_pasted, Toast.LENGTH_SHORT).show()
                } else {
                    fetchPref?.summary = "❌ Response was empty"
                }
            } catch (e: Exception) {
                logger.exception(TAG, "Failed to fetch auth key from $url", e)
                fetchPref?.summary = "❌ ${e.message ?: "Unknown error"}"
            }
        }
    }

    private fun testTailscaleConnection() {
        val ctx = context ?: return
        val statusPref = findPreference<Preference>(PREF_TAILSCALE_CONNECTION_STATUS)
        statusPref?.summary = getString(R.string.setting_testing_connection)

        val credManager = SubsonicCredentialManager(ctx)
        if (!credManager.isTailscaleConfigured()) {
            statusPref?.summary = "❌ Tailscale auth key not configured"
            return
        }

        lifecycleScope.launch {
            try {
                val tailscale = TailscaleManager(ctx)
                if (!tailscale.isRunning()) {
                    statusPref?.summary = "⏳ Starting Tailscale…"
                    tailscale.start(credManager.getTailscaleAuthKey(), credManager.getTailscaleHostname())
                }
                val ip = tailscale.getIP()
                if (ip.isNotBlank()) {
                    statusPref?.summary = "✅ Connected — IP: $ip"
                } else {
                    statusPref?.summary = "⚠️ Running but no IP assigned yet"
                }
            } catch (e: Exception) {
                logger.exception(TAG, "Tailscale test failed", e)
                statusPref?.summary = "❌ ${e.message ?: "Unknown error"}"
            }
        }
    }

    private fun testSubsonicConnection() {
        val ctx = context ?: return
        val statusPref = findPreference<Preference>(PREF_SUBSONIC_CONNECTION_STATUS)
        statusPref?.summary = getString(R.string.setting_testing_connection)

        val credManager = SubsonicCredentialManager(ctx)
        if (!credManager.isConfigured()) {
            statusPref?.summary = "❌ Server URL, username, or password not set"
            return
        }
        if (!credManager.isTailscaleConfigured()) {
            statusPref?.summary = "❌ Tailscale auth key not configured — test Tailscale first"
            return
        }

        lifecycleScope.launch {
            try {
                val tailscale = TailscaleManager(ctx)
                if (!tailscale.isRunning()) {
                    statusPref?.summary = "⏳ Starting Tailscale first…"
                    tailscale.start(credManager.getTailscaleAuthKey(), credManager.getTailscaleHostname())
                }

                statusPref?.summary = "⏳ Pinging Subsonic server…"
                val apiClient = SubsonicApiClient(credManager, tailscale)
                val pingOk = apiClient.ping()
                if (pingOk) {
                    // Try fetching artist count for extra info
                    try {
                        val artists = apiClient.getArtists()
                        val artistCount = artists.index.sumOf { it.artist.size }
                        statusPref?.summary = "✅ Connected — $artistCount artists found"
                    } catch (_: Exception) {
                        statusPref?.summary = "✅ Connected (ping OK)"
                    }
                } else {
                    statusPref?.summary = "❌ Server responded but ping failed — check credentials"
                }
            } catch (e: Exception) {
                logger.exception(TAG, "Subsonic test failed", e)
                val msg = e.message ?: "Unknown error"
                statusPref?.summary = "❌ $msg"
            }
        }
    }

    private fun getSharedPrefs(): SharedPrefs {
        return if (activity is SettingsActivity) {
            getParentSettingsActivity().getSharedPrefs()
        } else {
            // used by test cases
            SharedPrefs()
        }
    }
}
