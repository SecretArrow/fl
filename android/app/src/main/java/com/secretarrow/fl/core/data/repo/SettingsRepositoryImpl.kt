package com.secretarrow.fl.core.data.repo

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.secretarrow.fl.core.data.model.AppSettings
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * [SettingsRepository] persisting [AppSettings] as a single JSON value under the
 * "app_settings" key (firstRunDone, appLockEnabled, notifications, activeAiConfigId).
 *
 * `activeAiConfigId` is mirrored into the shared "ai_active_config" DataStore key
 * (see [AiRepoKeys]) which is the source of truth used by [AiRepositoryImpl]: the
 * settings flow overlays that key, and every [update] write-through keeps both
 * locations in sync.
 */
@Singleton
class SettingsRepositoryImpl
    @Inject
    constructor(
        private val dataStore: DataStore<Preferences>,
    ) : SettingsRepository {
        override val settings: Flow<AppSettings> =
            dataStore.data.map { prefs ->
                stored(prefs).copy(activeAiConfigId = prefs[AiRepoKeys.ACTIVE_CONFIG])
            }

        override suspend fun update(transform: (AppSettings) -> AppSettings) {
            dataStore.edit { prefs ->
                val current = stored(prefs).copy(activeAiConfigId = prefs[AiRepoKeys.ACTIVE_CONFIG])
                val newSettings = transform(current)
                prefs[KEY_SETTINGS] = json.encodeToString(newSettings)
                val activeId = newSettings.activeAiConfigId
                if (activeId == null) {
                    prefs.remove(AiRepoKeys.ACTIVE_CONFIG)
                } else {
                    prefs[AiRepoKeys.ACTIVE_CONFIG] = activeId
                }
            }
        }

        private fun stored(prefs: Preferences): AppSettings =
            prefs[KEY_SETTINGS]?.let { raw ->
                runCatching { json.decodeFromString<AppSettings>(raw) }.getOrNull()
            } ?: AppSettings()

        companion object {
            private val KEY_SETTINGS = stringPreferencesKey("app_settings")
            private val json = Json { ignoreUnknownKeys = true }
        }
    }
