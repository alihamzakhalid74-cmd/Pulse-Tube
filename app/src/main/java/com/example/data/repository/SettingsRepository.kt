package com.example.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

enum class StorageLocationType {
    INTERNAL,
    EXTERNAL,
    CUSTOM
}

data class AppSettings(
    val storageLocationType: StorageLocationType = StorageLocationType.INTERNAL,
    val customStoragePath: String = "",
    val autoDownloadThumbnails: Boolean = true,
    val defaultVideoQuality: String = "1080p Full HD",
    val defaultAudioQuality: String = "MP3 (320 kbps)",
    val maxConcurrentDownloads: Int = 3,
    val darkThemeMode: String = "DARK", // "SYSTEM", "DARK", "LIGHT"
    val backgroundDownloadEnabled: Boolean = true
)

data class EqualizerSettings(
    val isEnabled: Boolean = true,
    val presetIndex: Int = 0,
    val presetName: String = "Normal",
    val bandLevels: List<Int> = listOf(0, 0, 0, 0, 0), // 5-band levels (-1000 to +1000 mB)
    val bassBoostStrength: Int = 300, // 0 to 1000
    val virtualizerStrength: Int = 200 // 0 to 1000
)

class SettingsRepository(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("pulsetube_settings", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _equalizerSettings = MutableStateFlow(loadEqualizerSettings())
    val equalizerSettings: StateFlow<EqualizerSettings> = _equalizerSettings.asStateFlow()

    private fun loadSettings(): AppSettings {
        val storageTypeStr = prefs.getString(KEY_STORAGE_TYPE, StorageLocationType.INTERNAL.name)
        val storageType = try {
            StorageLocationType.valueOf(storageTypeStr ?: StorageLocationType.INTERNAL.name)
        } catch (e: Exception) {
            StorageLocationType.INTERNAL
        }

        return AppSettings(
            storageLocationType = storageType,
            customStoragePath = prefs.getString(KEY_CUSTOM_STORAGE_PATH, "") ?: "",
            autoDownloadThumbnails = prefs.getBoolean(KEY_AUTO_THUMBNAILS, true),
            defaultVideoQuality = prefs.getString(KEY_DEFAULT_VIDEO_QUALITY, "1080p Full HD") ?: "1080p Full HD",
            defaultAudioQuality = prefs.getString(KEY_DEFAULT_AUDIO_QUALITY, "MP3 (320 kbps)") ?: "MP3 (320 kbps)",
            maxConcurrentDownloads = prefs.getInt(KEY_MAX_CONCURRENT, 3),
            darkThemeMode = prefs.getString(KEY_THEME_MODE, "DARK") ?: "DARK",
            backgroundDownloadEnabled = prefs.getBoolean(KEY_BG_DOWNLOAD, true)
        )
    }

    private fun loadEqualizerSettings(): EqualizerSettings {
        val enabled = prefs.getBoolean(KEY_EQ_ENABLED, true)
        val preset = prefs.getInt(KEY_EQ_PRESET, 0)
        val presetName = prefs.getString(KEY_EQ_PRESET_NAME, "Normal") ?: "Normal"
        val bass = prefs.getInt(KEY_EQ_BASS, 300)
        val virtualizer = prefs.getInt(KEY_EQ_VIRTUALIZER, 200)

        val bandsString = prefs.getString(KEY_EQ_BANDS, "0,0,0,0,0") ?: "0,0,0,0,0"
        val bands = bandsString.split(",").mapNotNull { it.toIntOrNull() }.let {
            if (it.size >= 5) it.take(5) else listOf(0, 0, 0, 0, 0)
        }

        return EqualizerSettings(
            isEnabled = enabled,
            presetIndex = preset,
            presetName = presetName,
            bandLevels = bands,
            bassBoostStrength = bass,
            virtualizerStrength = virtualizer
        )
    }

    fun updateStorageLocation(type: StorageLocationType, customPath: String = "") {
        prefs.edit()
            .putString(KEY_STORAGE_TYPE, type.name)
            .putString(KEY_CUSTOM_STORAGE_PATH, customPath)
            .apply()
        _settings.value = _settings.value.copy(
            storageLocationType = type,
            customStoragePath = customPath
        )
    }

    fun updateAutoDownloadThumbnails(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_THUMBNAILS, enabled).apply()
        _settings.value = _settings.value.copy(autoDownloadThumbnails = enabled)
    }

    fun updateDefaultVideoQuality(quality: String) {
        prefs.edit().putString(KEY_DEFAULT_VIDEO_QUALITY, quality).apply()
        _settings.value = _settings.value.copy(defaultVideoQuality = quality)
    }

    fun updateDefaultAudioQuality(quality: String) {
        prefs.edit().putString(KEY_DEFAULT_AUDIO_QUALITY, quality).apply()
        _settings.value = _settings.value.copy(defaultAudioQuality = quality)
    }

    fun updateMaxConcurrentDownloads(count: Int) {
        prefs.edit().putInt(KEY_MAX_CONCURRENT, count).apply()
        _settings.value = _settings.value.copy(maxConcurrentDownloads = count)
    }

    fun updateThemeMode(mode: String) {
        prefs.edit().putString(KEY_THEME_MODE, mode).apply()
        _settings.value = _settings.value.copy(darkThemeMode = mode)
    }

    fun updateBackgroundDownloadEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BG_DOWNLOAD, enabled).apply()
        _settings.value = _settings.value.copy(backgroundDownloadEnabled = enabled)
    }

    fun updateEqualizer(settings: EqualizerSettings) {
        prefs.edit()
            .putBoolean(KEY_EQ_ENABLED, settings.isEnabled)
            .putInt(KEY_EQ_PRESET, settings.presetIndex)
            .putString(KEY_EQ_PRESET_NAME, settings.presetName)
            .putString(KEY_EQ_BANDS, settings.bandLevels.joinToString(","))
            .putInt(KEY_EQ_BASS, settings.bassBoostStrength)
            .putInt(KEY_EQ_VIRTUALIZER, settings.virtualizerStrength)
            .apply()
        _equalizerSettings.value = settings
    }

    fun getCustomSafTreeUri(): android.net.Uri? {
        val current = _settings.value
        if (current.storageLocationType == StorageLocationType.CUSTOM &&
            current.customStoragePath.startsWith("content://")
        ) {
            return android.net.Uri.parse(current.customStoragePath)
        }
        return null
    }

    fun getEffectiveDownloadDirectory(): File {
        val current = _settings.value
        return when (current.storageLocationType) {
            StorageLocationType.INTERNAL -> {
                File(context.filesDir, "downloads").apply { mkdirs() }
            }
            StorageLocationType.EXTERNAL -> {
                val externalDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                externalDir ?: File(context.filesDir, "downloads").apply { mkdirs() }
            }
            StorageLocationType.CUSTOM -> {
                if (current.customStoragePath.startsWith("content://")) {
                    // Use app cache staging directory before copying to SAF Document URI
                    File(context.cacheDir, "saf_staging").apply { mkdirs() }
                } else if (current.customStoragePath.isNotBlank()) {
                    val customDir = File(current.customStoragePath)
                    if (customDir.exists() || customDir.mkdirs()) customDir
                    else File(context.filesDir, "downloads").apply { mkdirs() }
                } else {
                    File(context.filesDir, "downloads").apply { mkdirs() }
                }
            }
        }
    }

    fun getWorkingCacheDirectory(): File {
        return File(context.cacheDir, "mux_cache").apply { mkdirs() }
    }

    fun getThumbnailsDirectory(): File {
        return File(context.filesDir, "thumbnails").apply { mkdirs() }
    }

    fun getSubtitlesDirectory(): File {
        return File(context.filesDir, "subtitles").apply { mkdirs() }
    }

    companion object {
        private const val KEY_STORAGE_TYPE = "storage_type"
        private const val KEY_CUSTOM_STORAGE_PATH = "custom_storage_path"
        private const val KEY_AUTO_THUMBNAILS = "auto_thumbnails"
        private const val KEY_DEFAULT_VIDEO_QUALITY = "default_video_quality"
        private const val KEY_DEFAULT_AUDIO_QUALITY = "default_audio_quality"
        private const val KEY_MAX_CONCURRENT = "max_concurrent"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_BG_DOWNLOAD = "bg_download"

        private const val KEY_EQ_ENABLED = "eq_enabled"
        private const val KEY_EQ_PRESET = "eq_preset"
        private const val KEY_EQ_PRESET_NAME = "eq_preset_name"
        private const val KEY_EQ_BANDS = "eq_bands"
        private const val KEY_EQ_BASS = "eq_bass"
        private const val KEY_EQ_VIRTUALIZER = "eq_virtualizer"
    }
}
