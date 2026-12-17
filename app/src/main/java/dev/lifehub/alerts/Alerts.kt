package dev.lifehub.alerts

import android.Manifest
import android.app.AlarmManager
import android.app.KeyguardManager
import android.graphics.drawable.Icon
import androidx.room.withTransaction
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
        val due = entry.snoozeAt ?: entry.dueAt ?: return false
        if (entry.completed || entry.kind !in setOf("REMINDER", "EVENT_ALERT") || due <= System.currentTimeMillis()) return false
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

    // Access-controlled installations require opening the authenticated UI to mutate data.
    private fun appLockEnabled(context: Context): Boolean =
        context.getSharedPreferences("privacy", Context.MODE_PRIVATE).getBoolean("lock", false)

    private const val DONE = "dev.lifehub.alerts.DONE"
    private const val SNOOZE = "dev.lifehub.alerts.SNOOZE"

    private fun button(context: Context, entry: Entry, due: Long, action: String): Notification.Action {
        val uri = Uri.Builder().scheme("lifehub").authority("action").appendPath(entry.id).build()
        val intent = Intent(context, AlertReceiver::class.java).setData(uri).setAction(action)
            .putExtra("due", due)
        val pending = PendingIntent.getBroadcast(context, due.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val done = action == DONE
        val icon = Icon.createWithResource(context, if (done) R.drawable.ic_check else R.drawable.ic_reminder)
        val builder = Notification.Action.Builder(icon, if (done) "Готово" else "Отложить на 15 мин", pending)
        if (Build.VERSION.SDK_INT >= 31) builder.setAuthenticationRequired(true)
        return builder.build()
    }

    internal suspend fun handle(context: Context, db: LifeDatabase, id: String, intent: Intent) {
        if (intent.action == null) {
            db.entries().find(id)?.let { deliver(context, it) }
            return
        }
        val changed = applyAction(
            db, id, intent.action, intent.getLongExtra("due", -1),
            deviceLocked = context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false,
            appLocked = appLockEnabled(context),
        ) ?: return
        if (changed.completed) cancel(context, changed)
        else if (schedule(context, changed)) {
            context.getSystemService(NotificationManager::class.java)?.cancel(id, NOTICE)
        }
    }

    internal suspend fun applyAction(
        db: LifeDatabase, id: String, action: String?, expectedDue: Long,
        deviceLocked: Boolean, appLocked: Boolean,
    ): Entry? {
        if (deviceLocked || appLocked) return null
        // A repeated tap or an obsolete action must not mutate a rescheduled occurrence.
        return db.withTransaction {
            val row = db.entries().find(id) ?: return@withTransaction null
            val now = System.currentTimeMillis()
            val due = row.snoozeAt ?: row.dueAt ?: return@withTransaction null
            if (row.completed || due > now || due != expectedDue ||
                row.kind !in setOf("REMINDER", "EVENT_ALERT")) return@withTransaction null
            val next = when (action) {
                DONE -> row.copy(completed = true, snoozeAt = null)
                SNOOZE -> row.copy(snoozeAt = now + 15 * 60_000L)
                else -> return@withTransaction null
            }
            check(db.entries().update(next) == 1)
            next
        }
    }

    internal fun deliver(context: Context, entry: Entry) {
        if (entry.completed || entry.kind !in setOf("REMINDER", "EVENT_ALERT")) return
        val due = entry.snoozeAt ?: entry.dueAt ?: return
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
            .apply {
                if (!appLockEnabled(context)) {
                    addAction(button(context, entry, due, DONE))
                    addAction(button(context, entry, due, SNOOZE))
                }
            }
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
            Alerts.handle(context, db, id, intent)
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
