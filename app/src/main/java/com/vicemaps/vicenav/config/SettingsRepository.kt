package com.vicemaps.vicenav.config

import android.content.Context
import androidx.datastore.core.DataStore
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
)

/**
 * Persists [AppSettings] with Jetpack DataStore Preferences and kotlinx.serialization.
 * Corrupted or missing entries fall back to defaults instead of crashing the drive screen.
 */
class SettingsRepository(context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
    }
    private val dataStore = context.applicationContext.viceNavDataStore
    private val settingsKey = stringPreferencesKey("app_settings_json")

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
        dataStore.edit { preferences ->
            val raw = preferences[settingsKey]
            val current = if (raw == null) {
                AppSettings()
            } else {
                runCatching { json.decodeFromString<AppSettings>(raw) }.getOrNull() ?: return@edit
            }
            preferences[settingsKey] = json.encodeToString(transform(current))
        }
    }

    private fun decode(raw: String): AppSettings =
        runCatching { json.decodeFromString<AppSettings>(raw) }.getOrDefault(AppSettings())
}
