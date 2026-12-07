package com.secretarrow.fl.feature.settings

import com.secretarrow.fl.core.data.model.AppSettings
import com.secretarrow.fl.testing.FakeAiRepository
import com.secretarrow.fl.testing.FakeFlCoreBridge
import com.secretarrow.fl.testing.FakeSettingsRepository
import com.secretarrow.fl.testing.MainDispatcherRule
import com.secretarrow.fl.testing.testAiProviderConfig
import com.secretarrow.fl.testing.testNotifications
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SettingsViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val settingsRepo = FakeSettingsRepository()
    private val aiRepo = FakeAiRepository()
    private val bridge = FakeFlCoreBridge()

    @Test
    fun `init collects settings and providers`() =
        runTest {
            settingsRepo.settingsFlow.value =
                AppSettings(
                    firstRunDone = true,
                    appLockEnabled = true,
                    notifications = testNotifications(reminderHour = 8, reminderMinute = 45),
                )
            aiRepo.configsFlow.value = listOf(testAiProviderConfig(id = "cfg-1", apiKey = "sk-test-1234"))
            aiRepo.activeConfigFlow.value = aiRepo.configsFlow.value.single()
            val vm = SettingsViewModel(settingsRepo, aiRepo, bridge)

            advanceUntilIdle()
            val state = vm.uiState.value

            assertTrue(!state.loading)
            assertTrue(state.settings.firstRunDone)
            assertTrue(state.settings.appLockEnabled)
            assertEquals(8, state.settings.notifications.reminderHour)
            assertEquals(45, state.settings.notifications.reminderMinute)
            assertEquals(listOf("cfg-1"), state.providers.map { it.config.id })
            assertEquals("••••1234", state.providers.single().maskedKey)
            assertEquals("cfg-1", state.activeConfigId)
        }

    @Test
    fun `a provider without a key shows a No key set label`() =
        runTest {
            aiRepo.configsFlow.value = listOf(testAiProviderConfig(id = "cfg-1", apiKey = ""))
            val vm = SettingsViewModel(settingsRepo, aiRepo, bridge)

            advanceUntilIdle()

            assertEquals(
                "No key set",
                vm.uiState.value.providers
                    .single()
                    .maskedKey,
            )
        }

    @Test
    fun `testProvider reports the number of available models`() =
        runTest {
            bridge.aiModelsResult = listOf("model-a", "model-b", "model-c")
            val vm = SettingsViewModel(settingsRepo, aiRepo, bridge)

            advanceUntilIdle()
            vm.testProvider(testAiProviderConfig(id = "cfg-1"))
            advanceUntilIdle()
            val state = vm.uiState.value

            assertTrue(!state.testing)
            assertEquals(SettingsViewModel.TestResult(ok = true, message = "Connection OK: 3 models"), state.testResult)
        }

    @Test
    fun `testProvider reports a failed connection`() =
        runTest {
            bridge.aiModelsError = java.io.IOException("connection refused")
            val vm = SettingsViewModel(settingsRepo, aiRepo, bridge)

            advanceUntilIdle()
            vm.testProvider(testAiProviderConfig(id = "cfg-1"))
            advanceUntilIdle()

            assertEquals(
                SettingsViewModel.TestResult(ok = false, message = "Connection failed: connection refused"),
                vm.uiState.value.testResult,
            )
        }

    @Test
    fun `reminder time is coerced into the valid range`() =
        runTest {
            val vm = SettingsViewModel(settingsRepo, aiRepo, bridge)

            advanceUntilIdle()
            vm.setReminderTime(hour = 25, minute = 75)
            advanceUntilIdle()

            assertEquals(23, settingsRepo.settingsFlow.value.notifications.reminderHour)
            assertEquals(59, settingsRepo.settingsFlow.value.notifications.reminderMinute)
        }

    @Test
    fun `toggles persist through the settings repository`() =
        runTest {
            val vm = SettingsViewModel(settingsRepo, aiRepo, bridge)

            advanceUntilIdle()
            vm.setDailyReminder(false)
            vm.setFaucetReminder(false)
            vm.setSnapshotAlerts(false)
            vm.setAppLock(true)
            advanceUntilIdle()

            val notifications = settingsRepo.settingsFlow.value.notifications
            assertTrue(!notifications.dailyReminderEnabled)
            assertTrue(!notifications.faucetReminderEnabled)
            assertTrue(!notifications.snapshotAlertsEnabled)
            assertTrue(settingsRepo.settingsFlow.value.appLockEnabled)
        }

    @Test
    fun `deleting the active provider clears the mirrored active setting`() =
        runTest {
            val config = testAiProviderConfig(id = "cfg-1")
            aiRepo.configsFlow.value = listOf(config)
            aiRepo.activeConfigFlow.value = config
            settingsRepo.settingsFlow.value = AppSettings(activeAiConfigId = "cfg-1")
            val vm = SettingsViewModel(settingsRepo, aiRepo, bridge)

            advanceUntilIdle()
            vm.deleteProvider("cfg-1")
            advanceUntilIdle()

            assertEquals(listOf("cfg-1"), aiRepo.deleteConfigCalls)
            assertNull(settingsRepo.settingsFlow.value.activeAiConfigId)
            assertNull(vm.uiState.value.activeConfigId)
        }

    @Test
    fun `setActiveProvider null clears the mirrored setting`() =
        runTest {
            settingsRepo.settingsFlow.value = AppSettings(activeAiConfigId = "cfg-1")
            val vm = SettingsViewModel(settingsRepo, aiRepo, bridge)

            advanceUntilIdle()
            vm.setActiveProvider(null)
            advanceUntilIdle()

            assertEquals(listOf<String?>(null), aiRepo.setActiveConfigCalls)
            assertNull(settingsRepo.settingsFlow.value.activeAiConfigId)
        }

    @Test
    fun `a failing save surfaces an inline error`() =
        runTest {
            val config = testAiProviderConfig(id = "cfg-1")
            aiRepo.saveConfigError = java.io.IOException("disk full")
            val vm = SettingsViewModel(settingsRepo, aiRepo, bridge)
            advanceUntilIdle()

            vm.saveProvider(config)
            advanceUntilIdle()

            assertEquals("Could not save provider: disk full", vm.uiState.value.error)

            vm.clearError()
            assertNull(vm.uiState.value.error)
        }
}
