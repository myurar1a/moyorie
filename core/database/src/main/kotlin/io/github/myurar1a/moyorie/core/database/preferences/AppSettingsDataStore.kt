package io.github.myurar1a.moyorie.core.database.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.myurar1a.moyorie.core.model.AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val Context.appSettingsStore: DataStore<Preferences> by preferencesDataStore(
    name = "app_settings",
)

/**
 * Backup-eligible settings store (`app_settings.preferences_pb`).
 * Completely isolated from [DeviceLocalStateDataSource].
 */
class AppSettingsDataStore(
    private val dataStore: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.applicationContext.appSettingsStore)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val settings: Flow<AppSettings> = dataStore.data.map { prefs ->
        decodeAndMigrate(prefs[KEY_SETTINGS_JSON])
    }

    suspend fun get(): AppSettings = settings.first()

    suspend fun set(value: AppSettings) {
        val encoded = json.encodeToString(AppSettings.serializer(), value)
        dataStore.edit { prefs ->
            prefs[KEY_SETTINGS_JSON] = encoded
        }
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { prefs ->
            val raw = prefs[KEY_SETTINGS_JSON]
            // Refuse to replace settings we cannot decode (corruption or a
            // downgrade with unknown enum values) with defaults-based values;
            // that would permanently destroy the stored settings.
            val current = decodeOrNull(raw)
                ?: throw IllegalStateException("Stored app settings cannot be decoded; refusing to overwrite them")
            prefs[KEY_SETTINGS_JSON] = json.encodeToString(AppSettings.serializer(), transform(current))
        }
    }

    private fun decodeAndMigrate(raw: String?): AppSettings =
        decodeOrNull(raw) ?: AppSettings()

    private fun decodeOrNull(raw: String?): AppSettings? {
        if (raw.isNullOrBlank()) return AppSettings()
        val decoded = runCatching { json.decodeFromString(AppSettings.serializer(), raw) }
            .getOrNull() ?: return null
        // Migrate legacy bright positron dark URL to genuine OpenFreeMap dark style.
        // normalized(): legacy vibration migration + banner alpha/width clamp.
        return (if (decoded.darkStyleUrl == AppSettings.LEGACY_BUGGY_DARK_STYLE_URL) {
            decoded.copy(darkStyleUrl = AppSettings.DEFAULT_DARK_STYLE_URL)
        } else {
            decoded
        }).normalized()
    }

    companion object {
        const val FILE_NAME = "app_settings.preferences_pb"
        private val KEY_SETTINGS_JSON = stringPreferencesKey("app_settings_json")
    }
}
