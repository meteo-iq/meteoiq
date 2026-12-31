package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.najmDataStore: DataStore<Preferences> by preferencesDataStore(name = "najm_settings")

enum class ThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromKey(k: String?): ThemeMode = entries.firstOrNull { it.key == k } ?: SYSTEM
    }
}

data class NajmSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val redNightVision: Boolean = false,
    val clockVerifiedEpochMs: Long = 0L,
    val clockOffsetSeconds: Long = 0L,
    val selectedLensId: String = ""
)

class NajmSettingsRepository(private val context: Context) {
    private val keyTheme = stringPreferencesKey("theme_mode")
    private val keyRedNight = booleanPreferencesKey("red_night_vision")
    private val keyClockVerified = longPreferencesKey("clock_verified_ms")
    private val keyClockOffset = longPreferencesKey("clock_offset_sec")
    private val keyLensId = stringPreferencesKey("selected_lens_id")

    val settings: Flow<NajmSettings> = context.najmDataStore.data.map { prefs ->
        NajmSettings(
            themeMode = ThemeMode.fromKey(prefs[keyTheme]),
            redNightVision = prefs[keyRedNight] ?: false,
            clockVerifiedEpochMs = prefs[keyClockVerified] ?: 0L,
            clockOffsetSeconds = prefs[keyClockOffset] ?: 0L,
            selectedLensId = prefs[keyLensId] ?: ""
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.najmDataStore.edit { it[keyTheme] = mode.key }
    }

    suspend fun setRedNightVision(enabled: Boolean) {
        context.najmDataStore.edit { it[keyRedNight] = enabled }
    }

    suspend fun markClockVerified(offsetSeconds: Long) {
        context.najmDataStore.edit {
            it[keyClockVerified] = System.currentTimeMillis()
            it[keyClockOffset] = offsetSeconds
        }
    }

    suspend fun setSelectedLensId(lensId: String) {
        context.najmDataStore.edit { it[keyLensId] = lensId }
    }
}
