package com.vicemaps.vicenav.config

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.viceNavDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "vicenav_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * Persists [AppSettings] with Jetpack DataStore Preferences and kotlinx.serialization.
 * Corrupted or missing entries fall back to defaults instead of crashing the drive screen.
 */
class SettingsRepository(context: Context) {
    private val dataStore = context.applicationContext.viceNavDataStore
    private val settingsKey = stringPreferencesKey("app_settings_json")
    private val unreadableKey = stringPreferencesKey("app_settings_json_backup")

    val settings: Flow<AppSettings> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { preferences ->
            preferences[settingsKey]?.let(::decode) ?: AppSettings()
        }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        try {
            dataStore.edit { preferences ->
                val raw = preferences[settingsKey]
                val decoded = raw?.let { SettingsJson.decodeOrNull(it) }
                // Unreadable settings: keep a copy aside and start again, instead of never saving.
                if (raw != null && decoded == null) preferences[unreadableKey] = raw
                preferences[settingsKey] = SettingsJson.encode(transform(decoded ?: AppSettings()))
            }
        } catch (error: IOException) {
            // Full or failing storage: the change stays in memory only.
            Log.w(TAG, "Settings not saved", error)
        }
    }

    private fun decode(raw: String): AppSettings = SettingsJson.decodeOrNull(raw) ?: AppSettings()

    private companion object {
        const val TAG = "SettingsRepository"
    }
}

/** JSON form of [AppSettings]; tolerant to fields added or removed by other versions. */
internal object SettingsJson {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
    }

    fun encode(settings: AppSettings): String = json.encodeToString(settings)

    fun decodeOrNull(raw: String): AppSettings? =
        runCatching { json.decodeFromString<AppSettings>(raw) }.getOrNull()
}
