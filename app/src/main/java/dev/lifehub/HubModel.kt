package dev.lifehub

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import dev.lifehub.alerts.Alerts
import dev.lifehub.domain.CaptureKind
import dev.lifehub.storage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class Feedback(val text: String, val undo: (() -> Unit)? = null)

class HubModel(private val app: Application) : AndroidViewModel(app) {
    @Volatile var db: LifeDatabase? = null
        private set
    val rows = MutableStateFlow<List<Entry>?>(null)
    val error = MutableStateFlow(false)
    val feedback = MutableStateFlow<Feedback?>(null)
    val busy = MutableStateFlow(false)
    val draft = MutableStateFlow(CaptureDraft())
    private var observer: Job? = null
    private var draftJob: Job? = null
    private val writes = Mutex()

    init { open() }

    fun say(message: String) { feedback.value = Feedback(message) }

    fun open() {
        if (observer?.isActive == true) return
        error.value = false
        observer = viewModelScope.launch(Dispatchers.IO) {
            try {
                val database = LifeDatabase.open(app)
                db = database
                ArchiveStore(app).recoverRestore(database)
                draft.value = database.entries().draft() ?: CaptureDraft()
                // Recover a committed reminder even if the previous process died before scheduling it.
                registerUpcoming(database, false)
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

    fun changeDraft(body: String, kind: CaptureKind) {
        draft.value = CaptureDraft(body = body.take(600), mode = kind.name)
        persistDraft(220)
    }

    fun persistDraft(wait: Long = 0) {
        val database = db ?: return
        if (rows.value == null) return
        draftJob?.cancel()
        draftJob = viewModelScope.launch {
            delay(wait)
            try {
                writes.withLock {
                    val current = draft.value
                    if (current.body.isEmpty()) database.entries().clearDraft()
                    else database.entries().rememberDraft(current)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { say("Не удалось сохранить черновик") }
        }
    }

    private fun effect(entry: Entry, cancel: Boolean = false): String? {
        return try {
            if (cancel || entry.completed || entry.kind !in setOf("REMINDER", "EVENT_ALERT")) {
                Alerts.cancel(app, entry)
                null
            } else if (Alerts.schedule(app, entry)) "Время сигнала приблизительное"
            else "Сохранено без сигнала. Проверьте время и разрешение."
        } catch (_: Exception) { "Запись сохранена. Проверьте сигналы в настройках." }
    }

    private fun commit(failed: (String) -> Unit = ::say, action: suspend (LifeDatabase) -> Unit) {
        val database = db ?: return
        if (!busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try { writes.withLock { action(database) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed("Не удалось сохранить. Проверьте, не изменилась ли запись.") }
            finally { busy.value = false }
        }
    }

    internal val pantrySession=androidx.compose.runtime.mutableStateOf<PantrySession?>(null)
    internal val mealSession = androidx.compose.runtime.mutableStateOf<MealSession?>(null)

    internal fun forgetMenu(failed: (String) -> Unit) {
        commit(failed) { db ->
            db.withTransaction {
                db.planning().removeMealHistory()
                db.planning().remove("pantry")
            }
            mealSession.value = null
            say("Меню, цены и запасы удалены. Списки покупок сохранены.")
        }
    }

    internal fun saveMenu(body: Map<String,String>, list: String, items: List<Entry>, cooking:Int?, failed: (String) -> Unit, done: () -> Unit) {
        commit(failed) { database ->
            val saved = database.withTransaction {
                val dao = database.entries()
                if (items.isNotEmpty() && dao.hasShoppingList(list)) return@withTransaction false
                val planning=database.planning()
                check(planning.readPantry()==mealSession.value?.initialStock)
                val nextStock=if(cooking==null) body else {
                    val mealDay=java.time.LocalDate.parse(body.getValue("start")).plusDays(cooking/3L)
                    val key="cooked/$mealDay/${cooking%3}"
                    check(planning.read(key)==null)
                    planning.save(key,mapOf("dish" to body.getValue("meal$cooking"), "people" to body.getValue("people")))
                    consumeDish(body,cooking,maxOf(mealDay,java.time.LocalDate.now()))
                }
                planning.writePantry(nextStock)
                planning.save("menu", body.filterKeys { !it.startsWith("stock") && !it.startsWith("expiry") })
                database.planning().save("week/"+body.getValue("start"),body.filterKeys { it.startsWith("meal") })
                items.forEach {
                    require(it.kind == "SHOPPING" && it.shoppingList == list && list.length <= 40)
                    require(it.quantity.length <= 40 && it.title.length in 1..600)
                    require(it.estimate == null || it.estimate in 1..999_999_999_999L)
                    dao.insert(it)
                }
                true
            }
            if (saved) done() else failed("Список уже есть. Откройте его в покупках или выберите другую неделю.")
        }
    }

    fun capture(items: List<Entry>, source: CaptureDraft, done: () -> Unit = {}) {
        if (items.isEmpty() || draft.value != source || source.body.isBlank()) return
        commit { database ->
            val dao = database.entries()
            database.withTransaction {
                items.forEach { dao.insert(it) }
                dao.clearDraft()
            }
            if (source == draft.value) draft.value = source.copy(body = "")
            val result = items.firstOrNull { it.kind == "REMINDER" }?.let { effect(it) }
            done()
            feedback.value = Feedback(result ?: if (items.size == 1) "Добавлено" else "Добавлено · ${items.size}") {
                commit { db ->
                    db.withTransaction {
                        items.forEach { check(dao.find(it.id) == it && dao.delete(it) == 1) }
                    }
                    items.forEach { effect(it, true) }
                    if (draft.value.body.isBlank()) changeDraft(source.body, CaptureKind.valueOf(source.mode))
                    say("Добавление отменено")
                }
            }
        }
    }

    internal fun finishRecipe(
        original: Map<String, String>, edited: Map<String, String>, request: PantryAction,
        failed: (String) -> Unit, done: (String?) -> Unit,
    ) {
        commit(failed) { db ->
            val warning = db.withTransaction {
                val plans = db.planning()
                val entries = db.entries()
                request.checkValues()
                check(plans.readPantry() == original)
                val dish = request.idea.dish
                val menu = plans.read("menu")?.values().orEmpty()
                require(dish.parts.keys.none { menu["ban$it"] == "1" })
                val slot = request.slot
                if (slot == null) {
                    if (entries.hasShoppingList(request.list)) return@withTransaction "Список для этого блюда уже есть в покупках."
                    plans.writePantry(edited)
                    request.idea.bill.shoppingEntries(request.list).forEach { entries.insert(it) }
                } else {
                    val key = "cooked/${request.date}/$slot"
                    if (plans.read(key) != null) return@withTransaction "Этот приём пищи уже отмечен. Выберите другой."
                    val fields = edited + mapOf("people" to request.portions.toString(), "meal$slot" to dish.name)
                    val remaining = consumeDish(fields, slot, request.date)
                    plans.save(key, mapOf("dish" to dish.name, "people" to request.portions.toString()))
                    plans.writePantry(remaining)
                }
                null
            }
            if (warning != null) failed(warning) else {
                done(if (request.slot == null) request.list else null)
                say(if (request.slot == null) "Список для блюда добавлен" else "Приготовлено · запасы обновлены")
            }
        }
    }

    internal fun saveStock(original:Map<String,String>,next:Map<String,String>,failed:(String)->Unit,done:()->Unit) {
        commit(failed) { db ->
            db.withTransaction {
                val dao=db.planning()
                check(dao.readPantry()==original)
                dao.writePantry(next)
            }
            done()
            say("Запасы обновлены")
        }
    }

    fun checkout(items: List<Entry>, amount: Long, title: String, toStock:Boolean, failed: (String) -> Unit, done: () -> Unit) {
        if (items.isEmpty()) return
        commit(failed) { database ->
            val expense = dev.lifehub.areas.AreaFact(
                assetId = null, preset = "EXPENSE", title = title.trim(),
                onDay = java.time.LocalDate.now().toEpochDay(), amount = amount, category = "Покупки"
            )
            val posted=database.withTransaction {
                if(toStock) {
                    val dao=database.planning()
                    val updated=try {
                        addGroceries(dao.readPantry(),items,java.time.LocalDate.now())
                    } catch(_:IllegalArgumentException) {
                        return@withTransaction false
                    }
                    dao.writePantry(updated)
                }
                database.areas().save(expense)
                val entries = database.entries()
                for (item in items) {
                    check(item.completed && item.kind == "SHOPPING" && entries.find(item.id) == item)
                    if (item.expenseId != null) {
                        database.openHelper.readableDatabase.query(
                            "SELECT 1 FROM area_facts WHERE id=? AND deleted=0", arrayOf<Any>(item.expenseId)
                        ).use { check(!it.moveToFirst()) }
                    }
                    check(entries.update(item.copy(expenseId = expense.id,stocked=item.stocked || toStock && item.canStock())) == 1)
                }
                true
            }
            if(!posted) {
                failed("Проверьте сроки и количество в запасах или снимите пополнение. Чек не записан.")
                return@commit
            }
            done()
            say("Чек добавлен в финансы · " + dev.lifehub.areas.rub(amount))
        }
    }

    fun change(before: Entry?, after: Entry?, undoable: Boolean = true, failed: (String) -> Unit = ::say, done: () -> Unit = {}) {
        val row = after ?: before ?: return
        commit(failed) { database ->
            val dao = database.entries()
            database.withTransaction {
                check(dao.find(row.id) == before)
                when {
                    after == null -> check(dao.delete(row) == 1)
                    before == null -> dao.insert(row)
                    else -> check(dao.update(row) == 1)
                }
            }
            val result = effect(row, after == null)
            done()
            if (undoable) {
                val label = when {
                    after == null -> "Запись удалена"
                    after.completed -> "Готово"
                    else -> result ?: "Сохранено"
                }
                feedback.value = Feedback(label) { change(after, before, false) }
            } else say(result ?: "Изменение отменено")
        }
    }

    private suspend fun registerUpcoming(database: LifeDatabase, report: Boolean) {
        val items = database.entries().upcomingReminders(System.currentTimeMillis())
        val count = items.count { runCatching { Alerts.schedule(app, it) }.getOrDefault(false) }
        if (report && count < items.size) say("Запланировано $count из ${items.size}. Проверьте доступ к уведомлениям.")
        else if (report && items.isNotEmpty()) say("Запланировано сигналов — $count из ${items.size}")
        else if (items.size > count) say("Часть сигналов не установлена. Проверьте доступ к уведомлениям.")
    }

    fun afterRestore() {
        // The picker can leave the screen before the IO coroutine returns. Keep
        // reminder registration in the activity model and invalidate the old undo.
        feedback.value = null
        reschedule()
    }

    fun reschedule() {
        val database = db ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try { writes.withLock { registerUpcoming(database, true) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { say("Не удалось проверить сигналы") }
        }
    }

    override fun onCleared() { db?.close() }
}
