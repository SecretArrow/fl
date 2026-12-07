package com.secretarrow.fl.work

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import com.secretarrow.fl.core.data.model.AppSettings
import com.secretarrow.fl.testing.FakeNotifier
import com.secretarrow.fl.testing.FakeSettingsRepository
import com.secretarrow.fl.testing.FakeStatsRepository
import com.secretarrow.fl.testing.FakeWalletRepository
import com.secretarrow.fl.testing.networkError
import com.secretarrow.fl.testing.testAccount
import com.secretarrow.fl.testing.testNotifications
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Worker behavior tests via [TestListenableWorkerBuilder] with a custom [WorkerFactory]
 * that injects fakes. No WorkManager instance and no FlCore JNI involved.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorkersTest {
    private lateinit var context: Context
    private val settingsRepo = FakeSettingsRepository()
    private val notifier = FakeNotifier()
    private val walletRepo = FakeWalletRepository()
    private val statsRepo = FakeStatsRepository()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        settingsRepo.settingsFlow.value = AppSettings(notifications = testNotifications())
    }

    private inline fun <reified W : ListenableWorker> workerOf(crossinline create: (Context, WorkerParameters) -> W): W =
        TestListenableWorkerBuilder<W>(context)
            .setWorkerFactory(
                object : WorkerFactory() {
                    override fun createWorker(
                        appContext: Context,
                        workerClassName: String,
                        workerParameters: WorkerParameters,
                    ): ListenableWorker? = create(appContext, workerParameters)
                },
            ).build()

    // ------------------------------------------------------------------
    // DailyReminderWorker
    // ------------------------------------------------------------------

    @Test
    fun `daily reminder worker posts the reminder with the configured hour`() =
        runTest {
            settingsRepo.settingsFlow.value =
                AppSettings(
                    notifications = testNotifications(dailyReminderEnabled = true, reminderHour = 9, reminderMinute = 30),
                )
            val worker = workerOf { ctx, params -> DailyReminderWorker(ctx, params, settingsRepo, notifier) }

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(listOf(true to 9), notifier.dailyReminders)
        }

    @Test
    fun `daily reminder worker stays silent when reminders are disabled`() =
        runTest {
            settingsRepo.settingsFlow.value =
                AppSettings(
                    notifications = testNotifications(dailyReminderEnabled = false),
                )
            val worker = workerOf { ctx, params -> DailyReminderWorker(ctx, params, settingsRepo, notifier) }

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertTrue(notifier.dailyReminders.isEmpty())
        }

    @Test
    fun `daily reminder worker succeeds without posting when settings cannot be read`() =
        runTest {
            settingsRepo.failSettings()
            val worker = workerOf { ctx, params -> DailyReminderWorker(ctx, params, settingsRepo, notifier) }

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertTrue(notifier.dailyReminders.isEmpty())
        }

    // ------------------------------------------------------------------
    // FaucetCooldownWorker
    // ------------------------------------------------------------------

    @Test
    fun `faucet cooldown worker posts the faucet-ready notification when enabled`() =
        runTest {
            val worker = workerOf { ctx, params -> FaucetCooldownWorker(ctx, params, settingsRepo, notifier) }

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(listOf(true), notifier.faucetReadyCalls)
        }

    @Test
    fun `faucet cooldown worker stays silent when faucet reminders are disabled`() =
        runTest {
            settingsRepo.settingsFlow.value =
                AppSettings(
                    notifications = testNotifications(faucetReminderEnabled = false),
                )
            val worker = workerOf { ctx, params -> FaucetCooldownWorker(ctx, params, settingsRepo, notifier) }

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertTrue(notifier.faucetReadyCalls.isEmpty())
        }

    // ------------------------------------------------------------------
    // StatsSyncWorker
    // ------------------------------------------------------------------

    @Test
    fun `stats sync worker refreshes stats and succeeds`() =
        runTest {
            val worker =
                workerOf { ctx, params ->
                    StatsSyncWorker(ctx, params, walletRepo, statsRepo, notifier, settingsRepo)
                }

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(1, statsRepo.refreshCalls.size)
        }

    @Test
    fun `stats sync worker retries on IO failures`() =
        runTest {
            statsRepo.refreshImpl = { throw networkError() }
            val worker =
                workerOf { ctx, params ->
                    StatsSyncWorker(ctx, params, walletRepo, statsRepo, notifier, settingsRepo)
                }

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.retry(), result)
        }

    @Test
    fun `stats sync worker fails on unrecoverable errors`() =
        runTest {
            statsRepo.refreshImpl = { throw IllegalStateException("corrupt cache") }
            val worker =
                workerOf { ctx, params ->
                    StatsSyncWorker(ctx, params, walletRepo, statsRepo, notifier, settingsRepo)
                }

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.failure(), result)
        }

    // ------------------------------------------------------------------
    // BalanceSyncWorker
    // ------------------------------------------------------------------

    @Test
    fun `balance sync worker refreshes every stored account and succeeds`() =
        runTest {
            walletRepo.accountsFlow.value =
                listOf(
                    testAccount(id = "a1"),
                    testAccount(id = "a2"),
                )
            val worker =
                workerOf { ctx, params ->
                    BalanceSyncWorker(ctx, params, walletRepo, statsRepo, notifier, settingsRepo)
                }

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(listOf("a1", "a2"), walletRepo.refreshBalanceCalls)
        }

    @Test
    fun `balance sync worker succeeds with an empty wallet list`() =
        runTest {
            val worker =
                workerOf { ctx, params ->
                    BalanceSyncWorker(ctx, params, walletRepo, statsRepo, notifier, settingsRepo)
                }

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertTrue(walletRepo.refreshBalanceCalls.isEmpty())
        }

    @Test
    fun `balance sync worker retries when any account refresh fails with an IO error`() =
        runTest {
            walletRepo.accountsFlow.value = listOf(testAccount(id = "a1"))
            walletRepo.refreshBalanceError = networkError()
            val worker =
                workerOf { ctx, params ->
                    BalanceSyncWorker(ctx, params, walletRepo, statsRepo, notifier, settingsRepo)
                }

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.retry(), result)
        }

    @Test
    fun `balance sync worker swallows a rejected account and still succeeds`() =
        runTest {
            walletRepo.accountsFlow.value = listOf(testAccount(id = "a1"))
            walletRepo.refreshBalanceError = IllegalStateException("account rejected")
            val worker =
                workerOf { ctx, params ->
                    BalanceSyncWorker(ctx, params, walletRepo, statsRepo, notifier, settingsRepo)
                }

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
        }
}
