package dev.lifehub.update

import android.Manifest
import android.app.*
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.runtime.Composable
import dev.lifehub.MainActivity
import dev.lifehub.UpdateChannel
import kotlinx.coroutines.Job

private const val CHECK_JOB = 37541
private const val INSTALL_JOB = 37542
private const val PERIOD = 12L * 60 * 60 * 1000
private const val NOTICE = 37543
private const val CHANNEL = "app_updates"

class BetaApp : Application(), UpdateChannel, Application.ActivityLifecycleCallbacks {
    internal lateinit var updates: UpdateEngine
        private set
    private val scheduler by lazy { getSystemService(JobScheduler::class.java)!! }
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java)!! }
    @Volatile private var visible = 0
    @Volatile private var closedAt = -60_000L
    internal var resumed: Activity? = null
        private set

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
        updates = UpdateEngine(this)
        updates.initialize()
    }

    internal fun idle() = visible == 0 && SystemClock.elapsedRealtime() - closedAt >= 60_000

    internal fun unmetered(network: Network? = connectivity.activeNetwork): Network? {
        val link = network ?: return null
        val caps = connectivity.getNetworkCapabilities(link) ?: return null
        return link.takeIf {
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
    }

    internal fun schedulePeriodic() = runCatching {
        scheduler.getPendingJob(CHECK_JOB) != null ||
            scheduler.schedule(JobInfo.Builder(CHECK_JOB, ComponentName(this, UpdateJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresStorageNotLow(true).setPersisted(true)
                .setPeriodic(PERIOD).build()) == JobScheduler.RESULT_SUCCESS
    }.getOrDefault(false)

    internal fun scheduleInstall() {
        runCatching {
            scheduler.schedule(JobInfo.Builder(INSTALL_JOB, ComponentName(this, UpdateJob::class.java))
                .setMinimumLatency(120_000L).setRequiresStorageNotLow(true).build())
        }
    }

    internal fun unschedule() {
        scheduler.cancel(CHECK_JOB)
        scheduler.cancel(INSTALL_JOB)
    }

    internal fun hideUpdateNotification() {
        getSystemService(NotificationManager::class.java)?.cancel(NOTICE)
    }

    internal fun notifyReady() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val home = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val tap = PendingIntent.getActivity(this, NOTICE, home, PendingIntent.FLAG_IMMUTABLE)
        runCatching {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Обновления Life Hub", NotificationManager.IMPORTANCE_LOW))
            manager.notify(NOTICE, Notification.Builder(this, CHANNEL)
                .setContentTitle("Обновление Life Hub загружено").setContentText("Завершите установку в настройках Life Hub")
                .setSmallIcon(android.R.drawable.stat_sys_download_done).setOnlyAlertOnce(true)
                .setContentIntent(tap).setAutoCancel(true).build())
        }
    }

    override fun onActivityStarted(activity: Activity) { visible++ }
    override fun onActivityStopped(activity: Activity) {
        visible--
        if (visible == 0) {
            closedAt = SystemClock.elapsedRealtime()
            updates.queueInstall()
        }
    }
    override fun onActivityResumed(activity: Activity) {
        resumed = activity
        if (updates.enabled && System.currentTimeMillis() - updates.checkedAt >= PERIOD &&
            !updates.state.value.ready) unmetered()?.let { updates.start(Action.AUTO, it) }
    }
    override fun onActivityPaused(activity: Activity) { if (activity === resumed) resumed = null }
    override fun onActivityCreated(activity: Activity, state: Bundle?) {}
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}

    @Composable override fun SettingsPanel() = UpdatePanel(updates)
    @Composable override fun Notice(openSettings: () -> Unit) = UpdateNotice(updates, openSettings)
}

class UpdateJob : JobService() {
    private val running = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as BetaApp
        if (!app.updates.enabled) return false
        val action = when (params.jobId) {
            CHECK_JOB -> Action.AUTO
            INSTALL_JOB -> Action.BACKGROUND_INSTALL
            else -> return false
        }
        val link = if (action == Action.AUTO) {
            val network = if (Build.VERSION.SDK_INT >= 28) params.network else null
            app.unmetered(network ?: app.unmetered()) ?: return false
        } else null
        val task = app.updates.start(action, link) { retry ->
            if (running.remove(params.jobId) != null) jobFinished(params, retry && action == Action.AUTO)
        } ?: return false
        running[params.jobId] = task
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return params.jobId == CHECK_JOB && (application as BetaApp).updates.enabled
    }
}
