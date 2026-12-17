package dev.lifehub

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lifehub.alerts.Alerts
import dev.lifehub.storage.Entry
import dev.lifehub.storage.LifeDatabase
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class HubModel(private val app: Application) : AndroidViewModel(app) {
    @Volatile var db: LifeDatabase? = null
        private set
    val rows = MutableStateFlow<List<Entry>?>(null)
    val error = MutableStateFlow(false)
    val notice = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val draft = MutableStateFlow("")
    private var observer: Job? = null

    init { open() }

    fun open() {
        if (observer?.isActive == true) return
        error.value = false
        observer = viewModelScope.launch(Dispatchers.IO) {
            try {
                val database = LifeDatabase.open(app)
                db = database
                database.entries().observeAll().collect { rows.value = it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                db?.close()
                db = null
                error.value = true
            }
        }
    }

    fun save(item: Entry, new: Boolean = false, remove: Boolean = false) {
        val dao = db?.entries() ?: return
        if (!busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                when {
                    remove -> check(dao.delete(item) == 1)
                    new -> dao.insert(item)
                    else -> check(dao.update(item) == 1)
                }
                if (new) draft.value = ""
                if (!new) Alerts.cancel(app, item)
                if (item.kind in setOf("REMINDER", "EVENT_ALERT")) {
                    if (!remove && !item.completed) notice.value = if (Alerts.schedule(app, item))
                        "Напоминание сохранено. Время сигнала приблизительное."
                    else "Сохранено без сигнала. Проверьте время и доступ к уведомлениям."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice.value = "Не удалось завершить операцию. Проверьте список."
            } finally { busy.value = false }
        }
    }

    fun reschedule() {
        val reminders = rows.value.orEmpty().filter {
            it.kind in setOf("REMINDER", "EVENT_ALERT") && !it.completed && (it.snoozeAt ?: it.dueAt ?: 0L) > System.currentTimeMillis()
        }
        val count = reminders.count { Alerts.schedule(app, it) }
        notice.value = "Запланировано сигналов — $count из ${reminders.size}"
    }

    override fun onCleared() { db?.close() }
}
