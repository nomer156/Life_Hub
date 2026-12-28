package dev.lifehub.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Network
import android.os.Build
import dev.lifehub.BuildConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException

internal data class UpdateState(
    val automatic: Boolean = false, val seen: Boolean = false, val lastCheck: Long = 0,
    val release: Release? = null, val ready: Boolean = false, val busy: String? = null,
    val percent: Int? = null, val message: String? = null
)

internal enum class Action { CHECK, DOWNLOAD, INSTALL, AUTO, BACKGROUND_INSTALL }

internal class UpdateEngine(private val app: BetaApp) {
    private val prefs = app.getSharedPreferences("direct_updates_v1", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val folder = File(app.noBackupFilesDir, "updates")
    private val staged = File(folder, "ready.apk")
    private val incoming = File(folder, "incoming.apk")
    private val installed = BuildConfig.VERSION_CODE.toLong()
    private lateinit var initialization: Job
    private var work: Job? = null
    private val floor get() = maxOf(installed, prefs.getLong("highest", 0))
    val enabled get() = prefs.getBoolean("auto", false)
    val state = MutableStateFlow(UpdateState(automatic = enabled, seen = prefs.getBoolean("seen", false)))
    val checkedAt get() = prefs.getLong("checked", 0)

    fun initialize() {
        if (enabled) app.schedulePeriodic()
        initialization = scope.launch {
            val current = withContext(Dispatchers.IO) {
                incoming.delete()
                val saved = cached()
                if (saved == null || !ready(saved)) {
                    staged.delete()
                    prefs.edit().remove("ready").apply()
                }
                reconcileSession()
                view(saved)
            }
            state.value = current
        }
    }

    private fun cached(): Release? = runCatching {
        val raw = prefs.getString("feed", null) ?: return null
        signedRelease(raw.toByteArray(Charsets.US_ASCII), floor).takeIf { it.code > installed }
    }.getOrNull()

    private fun ready(release: Release) = prefs.getString("ready", null) == release.digest &&
        staged.isFile && staged.length() == release.size

    private fun view(release: Release? = cached(), message: String? = null) = UpdateState(
        enabled, prefs.getBoolean("seen", false), checkedAt, release, release != null && ready(release),
        message = message ?: prefs.getString("result", null)
    )

    fun dismissIntro() {
        prefs.edit().putBoolean("seen", true).apply()
        state.update { it.copy(seen = true) }
    }

    fun automatic(on: Boolean) {
        dismissIntro()
        prefs.edit().putBoolean("auto", on).apply()
        state.update { it.copy(automatic = on, message = null) }
        if (on) {
            if (!app.schedulePeriodic()) {
                prefs.edit().putBoolean("auto", false).apply()
                state.update { it.copy(automatic = false, message = "Android не разрешил фоновую проверку. Доступна ручная.") }
                return
            }
            if (state.value.ready) queueInstall() else app.unmetered()?.let { start(Action.AUTO, it) }
        } else {
            app.unschedule()
            work?.cancel()
            if (prefs.getBoolean("sessionAuto", false)) cancelSession()
            app.hideUpdateNotification()
        }
    }

    fun queueInstall() {
        val release = state.value.release ?: return
        if (enabled && state.value.ready && mayInstall(release)) app.scheduleInstall()
    }

    private fun mayInstall(release: Release) = Build.VERSION.SDK_INT >= 31 &&
        prefs.getLong("manual", 0) != release.code && !submitted() && app.installAllowed()

    /** Called on the main thread. A periodic job and a user gesture must never stage two sessions. */
    fun start(action: Action, network: Network? = null, finish: (Boolean) -> Unit = {}): Job? {
        val automatic = action == Action.AUTO || action == Action.BACKGROUND_INSTALL
        if (work?.isCompleted == false || automatic && !enabled) return null
        val message = when (action) {
            Action.CHECK, Action.AUTO -> "Проверяем версию…"
            Action.DOWNLOAD -> "Загружаем обновление…"
            else -> "Проверяем файл…"
        }
        return scope.launch {
            initialization.join()
            state.update { it.copy(busy = message, message = null, percent = null) }
            var retry = false
            var error: String? = null
            try {
                withContext(Dispatchers.IO) {
                    if (action == Action.AUTO && (network == null || app.unmetered(network) == null)) return@withContext
                    prefs.edit().remove("result").apply()
                    val release = if (action == Action.CHECK || action == Action.AUTO) checkFeed(network)
                        else cached() ?: throw Expired()
                    if (release == null || action == Action.CHECK) return@withContext
                    if (action == Action.AUTO || action == Action.DOWNLOAD) {
                        if (!ready(release)) fetchApk(network, release)
                    }
                    if (action == Action.DOWNLOAD) return@withContext
                    if (automatic && (!enabled || !app.idle() || !mayInstall(release))) return@withContext
                    if (!ready(release)) throw IOException("missing")
                    if (!app.installAllowed()) throw SecurityException()
                    // Any previous confirmation belongs to an interrupted attempt on this device.
                    cancelSession()
                    state.update { it.copy(busy = "Передаём обновление Android…", percent = null) }
                    try {
                        app.stageUpdate(staged, release, automatic, { id ->
                            check(prefs.edit().putInt("session", id).putBoolean("sessionAuto", automatic)
                                .putLong("sessionCode", release.code).commit())
                        }) {
                            if (automatic && (!app.idle() || !enabled)) throw CancellationException()
                            check(prefs.edit().putLong("submitted", System.currentTimeMillis())
                                .putString("result", "Ждём ответа Android").commit())
                        }
                    } catch (e: Exception) {
                        clearSession()
                        if (e is IllegalArgumentException) invalidateFile()
                        throw e
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Incompatible) {
                error = "Эта сборка не подходит устройству. Установленная версия продолжает работать."
            } catch (_: Expired) {
                error = "Проверьте дату устройства и запросите свежую версию."
            } catch (e: IOException) {
                retry = true
                error = "Не удалось получить обновление. Проверьте сеть и свободное место."
            } catch (e: IllegalArgumentException) {
                error = if (e.message == "space") "Освободите место для загрузки и установки."
                    else "Проверка обновления не пройдена. Установка остановлена."
            } catch (_: GeneralSecurityException) {
                error = "Подпись выпуска не подтверждена. Установка остановлена."
            } catch (_: Exception) {
                error = "Не удалось запустить установку. Проверьте разрешение и повторите."
            } finally {
                val snapshot = withContext(NonCancellable + Dispatchers.IO) {
                    incoming.delete()
                    view(message = error)
                }
                state.value = snapshot
                if (snapshot.ready && enabled && automatic && !submitted()) {
                    if (snapshot.release != null && !mayInstall(snapshot.release)) app.notifyReady()
                    else if (!app.idle()) queueInstall()
                }
                finish(retry)
            }
        }.also { work = it }
    }

    private suspend fun checkFeed(network: Network?): Release? {
        val bytes = fetchFeed(network)
        val release = signedRelease(bytes, floor)
        currentCoroutineContext().ensureActive()
        val previous = cached()
        if (previous?.code == release.code) require(previous.digest == release.digest)
        check(prefs.edit().putString("feed", bytes.toString(Charsets.US_ASCII))
            .putLong("highest", release.code).putLong("checked", System.currentTimeMillis()).commit())
        if (!ready(release)) invalidateFile()
        return release.takeIf { it.code > installed }
    }

    private suspend fun fetchApk(network: Network?, release: Release) {
        check(folder.isDirectory || folder.mkdirs())
        download(network, release, incoming) { progress ->
            state.update { it.copy(busy = "Загружаем обновление…", percent = progress) }
        }
        currentCoroutineContext().ensureActive()
        app.verifyPackage(incoming, release)
        currentCoroutineContext().ensureActive()
        if (!incoming.renameTo(staged)) throw IOException("storage")
        prefs.edit().putString("ready", release.digest).apply()
    }

    private fun invalidateFile() {
        staged.delete()
        prefs.edit().remove("ready").apply()
    }

    private fun submitted() = prefs.getInt("session", -1) >= 0 &&
        System.currentTimeMillis() - prefs.getLong("submitted", 0) in 0L..1_800_000L

    private fun reconcileSession() {
        val id = prefs.getInt("session", -1)
        if (id < 0) return
        val exists = runCatching { app.packageManager.packageInstaller.mySessions.any { it.sessionId == id } }
            .getOrDefault(false)
        when {
            !exists || prefs.getLong("sessionCode", 0) <= installed -> clearSession()
            !submitted() -> cancelSession()
        }
    }

    private fun cancelSession() {
        val id = prefs.getInt("session", -1)
        clearSession()
        if (id >= 0) runCatching { app.packageManager.packageInstaller.abandonSession(id) }
    }

    private fun clearSession() {
        prefs.edit().remove("session").remove("submitted").remove("sessionCode").remove("sessionAuto").remove("result").apply()
    }

    @Suppress("DEPRECATION")
    fun result(id: Int, intent: Intent) {
        if (id != prefs.getInt("session", -1)) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        // Do not retry unattended after a refusal or a request for user action.
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION ||
            status == PackageInstaller.STATUS_FAILURE_ABORTED || status == PackageInstaller.STATUS_FAILURE_BLOCKED) {
            prefs.edit().putLong("manual", prefs.getLong("sessionCode", 0)).apply()
        }
        val message = when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                app.hideUpdateNotification()
                null
            }
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val prompt = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                val screen: Activity? = app.resumed
                if (!prefs.getBoolean("sessionAuto", false) && screen != null && prompt != null &&
                    runCatching { screen.startActivity(prompt) }.isSuccess) return
                cancelSession()
                app.notifyReady()
                "Android ждёт подтверждения. Нажмите «Установить»."
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> "Установка отменена или отклонена Android. Файл сохранён."
            PackageInstaller.STATUS_FAILURE_STORAGE -> "Не хватает места для установки."
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android заблокировал установку. Проверьте разрешения."
            else -> "Android не установил обновление. Текущая версия сохранена."
        }
        clearSession()
        prefs.edit().putString("result", message).apply()
        state.update { it.copy(message = message) }
    }
}
