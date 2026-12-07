package com.secretarrow.fl.core.data.repo

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.secretarrow.fl.core.data.model.AppSettings
import com.secretarrow.fl.core.data.model.NotificationPrefs
import com.secretarrow.fl.testing.newTestDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsRepositoryImplTest {
    private lateinit var repo: SettingsRepositoryImpl
    private lateinit var dataStore: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>

    @Before
    fun setUp() {
        dataStore = newTestDataStore("settings")
        repo = SettingsRepositoryImpl(dataStore)
    }

    @Test
    fun `empty store yields default settings`() =
        runTest {
            assertEquals(AppSettings(), repo.settings.first())
            assertTrue(
                repo.settings
                    .first()
                    .notifications.dailyReminderEnabled,
            )
            assertEquals(
                9,
                repo.settings
                    .first()
                    .notifications.reminderHour,
            )
            assertFalse(repo.settings.first().appLockEnabled)
            assertNull(repo.settings.first().activeAiConfigId)
        }

    @Test
    fun `update persists each field and reads back`() =
        runTest {
            repo.update {
                it.copy(
                    firstRunDone = true,
                    appLockEnabled = true,
                    notifications = NotificationPrefs(reminderHour = 8, reminderMinute = 30, dailyReminderEnabled = false),
                )
            }

            val settings = repo.settings.first()
            assertTrue(settings.firstRunDone)
            assertTrue(settings.appLockEnabled)
            assertFalse(settings.notifications.dailyReminderEnabled)
            assertEquals(8, settings.notifications.reminderHour)
            assertEquals(30, settings.notifications.reminderMinute)
        }

    @Test
    fun `activeAiConfigId is sourced from the shared ai_active_config key`() =
        runTest {
            dataStore.edit { prefs -> prefs[AiRepoKeys.ACTIVE_CONFIG] = "cfg-9" }

            assertEquals("cfg-9", repo.settings.first().activeAiConfigId)
        }

    @Test
    fun `update write-through keeps the settings json and the shared key in sync`() =
        runTest {
            repo.update { it.copy(activeAiConfigId = "cfg-2") }

            assertEquals("cfg-2", repo.settings.first().activeAiConfigId)
            // The raw store must hold the mirrored key as well.
            assertEquals("cfg-2", dataStore.data.first()[AiRepoKeys.ACTIVE_CONFIG])
        }

    @Test
    fun `update clears the shared key when the active config is removed`() =
        runTest {
            repo.update { it.copy(activeAiConfigId = "cfg-2") }
            repo.update { it.copy(activeAiConfigId = null) }

            assertNull(repo.settings.first().activeAiConfigId)
            assertEquals(null, dataStore.data.first()[AiRepoKeys.ACTIVE_CONFIG])
        }

    @Test
    fun `corrupt stored settings degrade to defaults`() =
        runTest {
            dataStore.edit { prefs -> prefs[stringPreferencesKey("app_settings")] = "{not valid json" }

            assertEquals(AppSettings(), repo.settings.first())
        }
}
