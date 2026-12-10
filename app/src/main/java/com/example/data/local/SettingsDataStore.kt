package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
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

data class UserSettings(
    val publicDiscoverable: Boolean = true,
    val secureScreenEnabled: Boolean = true,
    val noiseSuppressionEnabled: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val videoQualityPreset: VideoQualityPreset = VideoQualityPreset.AUTO_MAX
)

class SettingsDataStore(private val context: Context) {

    private object Keys {
        val PUBLIC_DISCOVERABLE = booleanPreferencesKey("public_discoverable")
        val SECURE_SCREEN = booleanPreferencesKey("secure_screen")
        val NOISE_SUPPRESSION = booleanPreferencesKey("noise_suppression")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val VIDEO_QUALITY = stringPreferencesKey("video_quality")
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
            } ?: VideoQualityPreset.AUTO_MAX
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
}
