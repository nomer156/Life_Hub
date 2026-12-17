package dev.lifehub.alerts

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import dev.lifehub.MainActivity
import dev.lifehub.R
import dev.lifehub.storage.Entry
import dev.lifehub.storage.LifeDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Inexact alarms. Registration is not a guarantee of delivery while the OS restricts the app. */
object Alerts {
    private const val CHANNEL = "personal_reminders"
    private const val NOTICE = 1

    private fun enabled(context: Context, manager: NotificationManager): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        if (!manager.areNotificationsEnabled()) return false
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Напоминания", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        return (manager.getNotificationChannel(CHANNEL)?.importance ?: 0) > NotificationManager.IMPORTANCE_NONE
    }

    // Only an opaque local ID participates in the PendingIntent identity. No content in extras.
    private fun alarm(context: Context, id: String, flags: Int): PendingIntent? {
        val uri = Uri.Builder().scheme("lifehub").authority("alert").appendPath(id).build()
        val intent = Intent(context, AlertReceiver::class.java).setData(uri)
        return PendingIntent.getBroadcast(context, 0, intent, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    fun schedule(context: Context, entry: Entry): Boolean {
        val due = entry.dueAt ?: return false
        if (entry.completed || entry.kind != "REMINDER" || due <= System.currentTimeMillis()) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return false
        return try {
            if (!enabled(context, manager)) return false
            val operation = alarm(context, entry.id, PendingIntent.FLAG_UPDATE_CURRENT) ?: return false
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, operation)
            true
        } catch (_: RuntimeException) {
            // The local entry has already been committed. Let the UI report the failed OS effect.
            false
        }
    }

    fun cancel(context: Context, entry: Entry) {
        alarm(context, entry.id, PendingIntent.FLAG_NO_CREATE)?.let {
            context.getSystemService(AlarmManager::class.java)?.cancel(it)
        }
        context.getSystemService(NotificationManager::class.java)?.cancel(entry.id, NOTICE)
    }

    internal fun deliver(context: Context, entry: Entry) {
        if (entry.completed || entry.kind != "REMINDER") return
        val due = entry.dueAt ?: return
        if (due > System.currentTimeMillis()) return // a stale alarm after editing the entry
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!enabled(context, manager)) return
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_reminder)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setContentTitle("Напоминание")
            .setContentText("Откройте Life Hub, чтобы посмотреть детали")
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        manager.notify(entry.id, NOTICE, notification)
    }
}

private fun BroadcastReceiver.readLocal(context: Context, block: suspend (LifeDatabase) -> Unit) {
    val pending = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
        try {
            withTimeout(8_000) {
                val db = LifeDatabase.open(context.applicationContext)
                try {
                    block(db)
                } finally {
                    db.close()
                }
            }
        } catch (_: TimeoutCancellationException) {
            // Never display an unverified reminder if the encrypted database is unavailable.
        } catch (_: Exception) {
            // Do not reset storage or expose private exception details in logcat.
        } finally {
            pending.finish()
        }
    }
}

class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.data?.lastPathSegment ?: return
        readLocal(context) { db ->
            db.entries().find(id)?.let { Alerts.deliver(context, it) }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        readLocal(context) { db ->
            db.entries().upcomingReminders(System.currentTimeMillis()).forEach { entry ->
                kotlinx.coroutines.yield()
                Alerts.schedule(context, entry)
            }
        }
    }
}
