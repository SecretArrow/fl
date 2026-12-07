package com.secretarrow.fl.core.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import com.secretarrow.fl.MainActivity
import com.secretarrow.fl.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Notification contract. Implementations must check in-app prefs AND system
 * permission before posting, and reuse stable IDs per logical notification so
 * updates replace (never stack) notifications.
 */
interface Notifier {
    fun ensureChannels()

    fun areNotificationsEnabled(): Boolean

    fun postDailyReminder(
        enabled: Boolean,
        hour: Int,
    )

    fun postFaucetReady(enabled: Boolean)

    fun postSnapshotAlert(
        enabled: Boolean,
        daysLeft: Long,
    )

    fun cancelAll()
}

/** Stable channel + notification ids. */
object NotifIds {
    const val CHANNEL_REMINDERS = "fl_reminders"
    const val CHANNEL_FAUCET = "fl_faucet"
    const val CHANNEL_ALERTS = "fl_alerts"
    const val CHANNEL_SYNC = "fl_sync"
    const val ID_DAILY = 1001
    const val ID_FAUCET = 1002
    const val ID_SNAPSHOT = 1003
    const val ID_SYNC = 1004
}

/**
 * Default implementation. Uses the compat builder, immutable PendingIntents and
 * deep links back into the right screen (fl://airdrop etc.).
 */
@Singleton
class SystemNotifier
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : Notifier {
        private val manager = NotificationManagerCompat.from(context)

        override fun ensureChannels() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channels =
                    listOf(
                        NotificationChannel(
                            NotifIds.CHANNEL_REMINDERS,
                            context.getString(R.string.channel_reminders),
                            NotificationManager.IMPORTANCE_HIGH,
                        ).apply { description = context.getString(R.string.channel_reminders_desc) },
                        NotificationChannel(
                            NotifIds.CHANNEL_FAUCET,
                            context.getString(R.string.channel_faucet),
                            NotificationManager.IMPORTANCE_DEFAULT,
                        ).apply { description = context.getString(R.string.channel_faucet_desc) },
                        NotificationChannel(
                            NotifIds.CHANNEL_ALERTS,
                            context.getString(R.string.channel_alerts),
                            NotificationManager.IMPORTANCE_HIGH,
                        ).apply { description = context.getString(R.string.channel_alerts_desc) },
                        NotificationChannel(
                            NotifIds.CHANNEL_SYNC,
                            context.getString(R.string.channel_sync),
                            NotificationManager.IMPORTANCE_LOW,
                        ).apply { description = context.getString(R.string.channel_sync_desc) },
                    )
                manager.createNotificationChannels(channels)
            }
        }

        override fun areNotificationsEnabled(): Boolean = manager.areNotificationsEnabled()

        private fun pendingIntent(route: String): PendingIntent {
            val intent =
                Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    data = Uri.parse("fl://$route")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
            return PendingIntent.getActivity(
                context,
                route.hashCode(),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        private fun post(
            id: Int,
            channel: String,
            title: String,
            text: String,
            route: String,
        ) {
            // Explicit POST_NOTIFICATIONS gate (Android 13+); areNotificationsEnabled()
            // covers older versions and revoked-channel states.
            if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            if (!areNotificationsEnabled()) return
            val notification =
                NotificationCompat
                    .Builder(context, channel)
                    .setSmallIcon(R.drawable.ic_stat_fl)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setContentIntent(pendingIntent(route))
                    .setAutoCancel(true)
                    .build()
            runCatching { manager.notify(id, notification) }
        }

        override fun postDailyReminder(
            enabled: Boolean,
            hour: Int,
        ) {
            if (!enabled) return
            post(
                NotifIds.ID_DAILY,
                NotifIds.CHANNEL_REMINDERS,
                context.getString(R.string.notif_daily_title),
                context.getString(R.string.notif_daily_text),
                "airdrop",
            )
        }

        override fun postFaucetReady(enabled: Boolean) {
            if (!enabled) return
            post(
                NotifIds.ID_FAUCET,
                NotifIds.CHANNEL_FAUCET,
                context.getString(R.string.notif_faucet_title),
                context.getString(R.string.notif_faucet_text),
                "wallet",
            )
        }

        override fun postSnapshotAlert(
            enabled: Boolean,
            daysLeft: Long,
        ) {
            if (!enabled) return
            post(
                NotifIds.ID_SNAPSHOT,
                NotifIds.CHANNEL_ALERTS,
                context.getString(R.string.notif_snapshot_title),
                context.getString(R.string.notif_snapshot_text, daysLeft),
                "guide",
            )
        }

        override fun cancelAll() {
            manager.cancelAll()
        }
    }
