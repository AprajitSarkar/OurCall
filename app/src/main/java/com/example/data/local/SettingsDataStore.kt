package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.pulseSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "pulsecall_settings"
)

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark")
}

enum class VideoQualityPreset(val label: String, val description: String) {
    AUTO_MAX("Auto Maximum", "Up to hardware max resolution & 60/120fps"),
    BALANCED_1080P("Balanced HD", "Up to 1080p at 60fps"),
    DATA_SAVER("Data Saver", "720p at 30fps for low bandwidth")
}

enum class ResolutionOption(val label: String, val width: Int, val height: Int, val maxBitrateBps: Int) {
    AUTO("Auto", 1920, 1080, 6_000_000),
    P480("480p", 854, 480, 1_500_000),
    P720("720p", 1280, 720, 3_000_000),
    P1080("1080p", 1920, 1080, 6_500_000),
    P1440("1440p", 2560, 1440, 10_000_000),
    UHD_4K("4K", 3840, 2160, 16_000_000),
    DEVICE_MAX("Device Max", 3840, 2160, 18_000_000)
}

enum class FpsOption(val label: String, val fps: Int) {
    FPS_30("30 FPS", 30),
    FPS_60("60 FPS", 60),
    FPS_120("120 FPS", 120)
}

data class UserSettings(
    val publicDiscoverable: Boolean = true,
    val secureScreenEnabled: Boolean = true,
    val noiseSuppressionEnabled: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val videoQualityPreset: VideoQualityPreset = VideoQualityPreset.AUTO_MAX,
    val cameraResolution: ResolutionOption = ResolutionOption.AUTO,
    val cameraFps: FpsOption = FpsOption.FPS_60,
    val screenShareResolution: ResolutionOption = ResolutionOption.P1080,
    val screenShareFps: FpsOption = FpsOption.FPS_60,
    val adaptiveBitrateEnabled: Boolean = true,
    val saveChatMediaToGallery: Boolean = false
)

class SettingsDataStore(private val context: Context) {

    private object Keys {
        val PUBLIC_DISCOVERABLE = booleanPreferencesKey("public_discoverable")
        val SECURE_SCREEN = booleanPreferencesKey("secure_screen")
        val NOISE_SUPPRESSION = booleanPreferencesKey("noise_suppression")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val VIDEO_QUALITY = stringPreferencesKey("video_quality")
        val CAMERA_RESOLUTION = stringPreferencesKey("camera_resolution")
        val CAMERA_FPS = intPreferencesKey("camera_fps")
        val SCREEN_SHARE_RESOLUTION = stringPreferencesKey("screen_share_resolution")
        val SCREEN_SHARE_FPS = intPreferencesKey("screen_share_fps")
        val ADAPTIVE_BITRATE = booleanPreferencesKey("adaptive_bitrate")
        val SAVE_CHAT_MEDIA_TO_GALLERY = booleanPreferencesKey("save_chat_media_to_gallery")
    }

    val settingsFlow: Flow<UserSettings> = context.pulseSettingsDataStore.data.map { prefs ->
        UserSettings(
            publicDiscoverable = prefs[Keys.PUBLIC_DISCOVERABLE] ?: true,
            secureScreenEnabled = prefs[Keys.SECURE_SCREEN] ?: true,
            noiseSuppressionEnabled = prefs[Keys.NOISE_SUPPRESSION] ?: true,
            themeMode = prefs[Keys.THEME_MODE]?.let { raw ->
                ThemeMode.entries.firstOrNull { it.name == raw }
            } ?: ThemeMode.DARK,
            videoQualityPreset = prefs[Keys.VIDEO_QUALITY]?.let { raw ->
                VideoQualityPreset.entries.firstOrNull { it.name == raw }
            } ?: VideoQualityPreset.AUTO_MAX,
            cameraResolution = prefs[Keys.CAMERA_RESOLUTION]?.let { raw ->
                ResolutionOption.entries.firstOrNull { it.name == raw }
            } ?: ResolutionOption.AUTO,
            cameraFps = prefs[Keys.CAMERA_FPS]?.let { fps ->
                FpsOption.entries.firstOrNull { it.fps == fps }
            } ?: FpsOption.FPS_60,
            screenShareResolution = prefs[Keys.SCREEN_SHARE_RESOLUTION]?.let { raw ->
                ResolutionOption.entries.firstOrNull { it.name == raw }
            } ?: ResolutionOption.P1080,
            screenShareFps = prefs[Keys.SCREEN_SHARE_FPS]?.let { fps ->
                FpsOption.entries.firstOrNull { it.fps == fps }
            } ?: FpsOption.FPS_60,
            adaptiveBitrateEnabled = prefs[Keys.ADAPTIVE_BITRATE] ?: true,
            saveChatMediaToGallery = prefs[Keys.SAVE_CHAT_MEDIA_TO_GALLERY] ?: false
        )
    }

    suspend fun setPublicDiscoverable(enabled: Boolean) {
        context.pulseSettingsDataStore.edit { it[Keys.PUBLIC_DISCOVERABLE] = enabled }
    }

    suspend fun setSecureScreenEnabled(enabled: Boolean) {
        context.pulseSettingsDataStore.edit { it[Keys.SECURE_SCREEN] = enabled }
    }

    suspend fun setNoiseSuppressionEnabled(enabled: Boolean) {
        context.pulseSettingsDataStore.edit { it[Keys.NOISE_SUPPRESSION] = enabled }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.pulseSettingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setVideoQualityPreset(preset: VideoQualityPreset) {
        context.pulseSettingsDataStore.edit { it[Keys.VIDEO_QUALITY] = preset.name }
    }

    suspend fun setCameraResolution(option: ResolutionOption) {
        context.pulseSettingsDataStore.edit { it[Keys.CAMERA_RESOLUTION] = option.name }
    }

    suspend fun setCameraFps(option: FpsOption) {
        context.pulseSettingsDataStore.edit { it[Keys.CAMERA_FPS] = option.fps }
    }

    suspend fun setScreenShareResolution(option: ResolutionOption) {
        context.pulseSettingsDataStore.edit { it[Keys.SCREEN_SHARE_RESOLUTION] = option.name }
    }

    suspend fun setScreenShareFps(option: FpsOption) {
        context.pulseSettingsDataStore.edit { it[Keys.SCREEN_SHARE_FPS] = option.fps }
    }

    suspend fun setAdaptiveBitrateEnabled(enabled: Boolean) {
        context.pulseSettingsDataStore.edit { it[Keys.ADAPTIVE_BITRATE] = enabled }
    }

    suspend fun setSaveChatMediaToGallery(enabled: Boolean) {
        context.pulseSettingsDataStore.edit { it[Keys.SAVE_CHAT_MEDIA_TO_GALLERY] = enabled }
    }
}
