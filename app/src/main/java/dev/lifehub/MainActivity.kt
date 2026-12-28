package dev.lifehub

import androidx.compose.runtime.saveable.rememberSaveable
import dev.lifehub.planner.*
import android.Manifest
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.graphics.luminance
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.lifehub.areas.*
import dev.lifehub.storage.*
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lifehub.archive.Archive
import dev.lifehub.domain.*
import dev.lifehub.storage.Entry
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

private val pine @Composable get() = MaterialTheme.colorScheme.primary


private val ru = Locale.forLanguageTag("ru")
private val stamp = DateTimeFormatter.ofPattern("d MMM · HH:mm", ru)
private fun Long.label() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).format(stamp)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            HubTheme {
                val light = MaterialTheme.colorScheme.background.luminance() > 0.5
                SideEffect {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = light
                        isAppearanceLightNavigationBars = light
                    }
                }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                        PrivacyGate { Home() }
                    }
                }
            }
        }
    }
}

@Composable
private fun Home(model: HubModel = viewModel()) {
    val feedback by model.feedback.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(feedback) {
        val current = feedback ?: return@LaunchedEffect
        val answer = snack.showSnackbar(current.text, if (current.undo != null) "Отменить" else null,
            duration = SnackbarDuration.Short)
        if (answer == SnackbarResult.ActionPerformed) current.undo?.invoke()
        model.feedback.compareAndSet(current, null)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.persistDraft() }
    Box(Modifier.widthIn(max = 760.dp).fillMaxHeight()) {
        Routes(model)
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 74.dp))
    }
}

@Composable
private fun Routes(model: HubModel) {
    val data by model.rows.collectAsStateWithLifecycle()
    val broken by model.error.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val draft by model.draft.collectAsStateWithLifecycle()
    var archive by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Entry?>(null) }
    var destination by rememberSaveable { mutableStateOf("home") }
    var assetId by rememberSaveable { mutableStateOf<String?>(null) }
    var factId by rememberSaveable { mutableStateOf<String?>(null) }
    var editFailure by remember(selected) { mutableStateOf<String?>(null) }
    var plannedAsset by remember { mutableStateOf<Asset?>(null) }
    var createDay by remember { mutableStateOf<LocalDate?>(null) }
    var history by remember { mutableStateOf(false) }
    var board by remember { mutableStateOf<String?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) model.reschedule() else model.say("Записи сохранены. Уведомления отключены.")
    }
    fun enable() {
        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else model.reschedule()
    }
    var documentId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    if (archive && model.db != null && !broken) { Archive(model.db ?: return, documentId, if (documentId == null) "" else query) { archive = false; documentId = null }; return }
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val store = remember { dev.lifehub.storage.ArchiveStore(context) }
    val revision by store.indexRevision.collectAsStateWithLifecycle()
    var library by remember { mutableStateOf<List<ArchiveVersion>>(emptyList()) }
    LaunchedEffect(store, destination == "settings") {
        if (destination != "settings") try {
            val snapshot = store.snapshot()
            library = snapshot.files
            if (snapshot.unavailableCount > 0) model.say("Часть файлов недоступна. Проверьте архив.")
            store.resumeIndexing()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { model.say("Не удалось прочитать архив") }
    }
    val searching = query.isNotBlank()
    val requested = query.trim()
    var files by remember(requested, library) { mutableStateOf<List<ArchiveHit>>(emptyList()) }
    var waitingForIndex by remember(requested, library) { mutableStateOf(searching && library.isNotEmpty()) }
    LaunchedEffect(requested, revision, library) {
        waitingForIndex = searching && library.isNotEmpty()
        if (searching) {
            kotlinx.coroutines.delay(160)
            try { files = store.searchWithContext(requested, library) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { model.say("Архив недоступен для поиска") }
            finally { waitingForIndex = false }
        }
    }
    val matches = if (searching) files else emptyList()
    if (broken || data == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (!broken) CircularProgressIndicator()
            else Column(Modifier.padding(28.dp)) {
                Text("Хранилище недоступно. Данные не сброшены.")
                Button(onClick = model::open) { Text("Повторить") }
            }
        }
        return
    }
    val list = data.orEmpty()
    val database = model.db ?: return
    val products = remember(list) { list.filter { it.kind == "SHOPPING" } }
    val areas = database.areas()
    val assets by remember(areas) { areas.observeAssets() }.collectAsStateWithLifecycle(emptyList())
    val facts by remember(areas) { areas.observeFacts() }.collectAsStateWithLifecycle(emptyList())
    val plans by remember(areas) { areas.plans() }.collectAsStateWithLifecycle(emptyList())
    val now by produceState(ZonedDateTime.now()) {
        while (true) { kotlinx.coroutines.delay(30_000); value = ZonedDateTime.now() }
    }
    val today = now.toLocalDate()
    val details by remember(database) { database.documents().observe() }.collectAsStateWithLifecycle(emptyList())
    val foundAssets = remember(query, assets) {
        if (!searching) emptyList() else assets.filter { it.title.contains(query.trim(), true) }
    }
    val foundFacts = remember(query, facts) {
        if (!searching) emptyList() else facts.filter { row ->
            listOf(row.title, row.category, row.track, Tool.valueOf(row.preset).label).any { it.contains(query.trim(), true) }
        }
    }
    val household = remember(database) { database.household() }
    val people by remember(household) { household.members() }.collectAsStateWithLifecycle(emptyList())
    val chores by remember(household) { household.chores() }.collectAsStateWithLifecycle(emptyList())
    var targetChore by rememberSaveable { mutableStateOf<String?>(null) }
    val dates = remember(assets, facts, details, library, today, plans, people, chores) {
        val members = people.associateBy { it.id }
        val family = chores.mapNotNull { task ->
            val owner = members[task.memberId] ?: return@mapNotNull null
            val day = task.dueDay ?: return@mapNotNull null
            if (task.finished != null || owner.archived) return@mapNotNull null
            Due("family-" + task.id, LocalDate.ofEpochDay(day), owner.name + " · " + task.title)
        }
        (upcomingDates(assets, facts, plans, details, library, today) + family).sortedBy { it.date }
    }
    fun openDate(due: Due) {
        if (due.id.startsWith("family-")) {
            targetChore = due.id.removePrefix("family-")
            destination = "family"
            return
        }
        if (due.document != null) { documentId = due.document; archive = true }
        else { assetId = due.asset; destination = "areas" }
    }
    var fromHistory by rememberSaveable { mutableStateOf(false) }
    var historyQuery by remember { mutableStateOf("") }
    var historyGroup by rememberSaveable { mutableStateOf("Все") }
    fun back() {
        destination = if (fromHistory) "timeline" else "home"
        fromHistory = false
        targetChore = null
        assetId = null
        factId = null
    }
    fun toggle(row: Entry) = model.change(row, row.copy(completed = !row.completed, snoozeAt = null,
        buyerId = row.buyerId?.takeUnless { id -> people.any { it.id == id && it.archived } }))
    fun askPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) enable()
    }
    if (selected != null || createDay != null) {
        fun close() { selected = null; createDay = null; plannedAsset = null; editFailure = null }
        val product = selected?.takeIf { it.kind == "SHOPPING" }
        if (product != null) ProductEditor(product, people,
            list.mapNotNull { it.shoppingList.takeIf(String::isNotBlank) }.distinct(),
            facts.find { it.id == product.expenseId }, busy, editFailure, ::close,
            save = { result ->
                model.change(product, result, failed = { editFailure = it }, done = {
                    if (board != null && result != null) board = result.shoppingList
                    close()
                })
            },
            repeat = { next ->
                model.change(null, next, failed = { editFailure = it }, done = {
                    close()
                    destination = "home"
                    board = next.shoppingList
                    history = false
                    query = ""
                })
            },
            openReceipt = { id ->
                close()
                fromHistory = destination == "timeline"
                assetId = "finance"
                factId = id
                destination = "areas"
            })
        else EntryEditor(selected, createDay, { entry ->
            editFailure = null
            model.change(selected, entry, failed = { editFailure = it }, done = {
                close()
                if (entry.kind in setOf("REMINDER", "EVENT_ALERT")) askPermission()
            })
        }, { row -> model.change(row, null, failed = { editFailure = it }, done = ::close) },
            ::close, plannedAsset, saving = busy, failure = editFailure)
    }
    BackHandler(destination != "home") { back() }
    when (destination) {
        "timeline" -> {
            HistoryScreen(list, assets, facts, library, historyQuery, { historyQuery = it },
                historyGroup, { historyGroup = it }, { key ->
                    val id = key.substringAfter(':')
                    when (key.first()) {
                        'e' -> selected = list.find { it.id == id }
                        'f' -> {
                            factId = id
                            fromHistory = true
                            destination = "areas"
                        }
                        'd' -> { documentId = id; archive = true }
                    }
                }, ::back)
            return
        }
        "areas" -> { Areas(areas, database, initialAssetId = assetId, initialFactId = factId, onPlan = { plannedAsset = it; createDay = LocalDate.now() }, documents = { id ->
            val linked = details.filter { id in it.links.split(",") }
            val versions = library.filter { row -> linked.any { it.versionId == row.id } }
            versions.forEach { file ->
                TextButton({ documentId = file.id; archive = true }) { Text("${file.title} · версия ${file.version}") }
            }
        }, onBack = ::back); return }
        "settings" -> { Settings(database, ::back, model::afterRestore); return }
        "family" -> { dev.lifehub.family.FamilyScreen(database, ::back, targetChore, products, ::toggle); return }
        "calendar" -> { Planner(list, { selected = it }, { createDay = it }, ::toggle, ::back, dates, ::openDate, database); return }
    }
    val shoppingFirst = !history && !searching && draft.mode == "SHOPPING"
    val names = remember(people) { people.associate { it.id to it.name } }
    val expenses = remember(facts) { facts.filter { it.preset == "EXPENSE" }.mapTo(hashSetOf()) { it.id } }
    val visible = remember(list, query, history, today, board, shoppingFirst, names) {
        list.filter {
            if (query.isBlank()) it.completed == history &&
                (!shoppingFirst || board == null || it.kind != "SHOPPING" || it.shoppingList == board)
            else it.title.contains(query.trim(), true) || it.shoppingList.contains(query.trim(), true) ||
                names[it.buyerId]?.contains(query.trim(), true) == true
        }
            .sortedBy { row -> row.snoozeAt ?: row.dueAt ?: row.calendarDate(ZoneId.systemDefault())
                ?.atStartOfDay(ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: Long.MAX_VALUE }
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val groups = remember(visible, now, history, searching, shoppingFirst) {
        val grouped = visible.groupBy { row ->
            val at = row.snoozeAt ?: row.dueAt
            val date = at?.let { Instant.ofEpochMilli(it).atZone(now.zone).toLocalDate() }
                ?: row.calendarDate(now.zone)
            when {
                row.kind == "SHOPPING" -> "Покупки"
                history || searching -> ""
                date == null -> "Без даты"
                date < today || (at != null && at < now.toInstant().toEpochMilli()) -> "Просрочено"
                date == today -> "Сегодня"
                date == today.plusDays(1) -> "Завтра"
                else -> "Позже"
            }
        }
        val sections = listOf("", "Просрочено", "Сегодня", "Завтра", "Без даты", "Позже")
        val order = if (shoppingFirst) listOf("Покупки") + sections else sections + "Покупки"
        order.mapNotNull { name -> grouped[name]?.let { name to it } }
    }
    BackHandler(query.isNotEmpty() || history) { query = ""; history = false }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
        LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.ic_logo), null, Modifier.size(44.dp))
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text("Life Hub", fontWeight = FontWeight.Bold, fontSize = 23.sp)
                        Text(today.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", ru)), color = pine)
                    }
                    IconButton(onClick = { destination = "timeline" }) {
                        Icon(painterResource(R.drawable.ic_history), "История")
                    }
                    TextButton(onClick = { archive = true }) {
                        Icon(painterResource(R.drawable.ic_archive), null)
                        Text(" Архив")
                    }
                }
            }
            if (context is UpdateChannel && !history && query.isBlank()) item {
                context.Notice { destination = "settings" }
            }
            item {
                OutlinedTextField(query, { query = it.take(150) }, Modifier.fillMaxWidth(), singleLine = true,
                    shape = RoundedCornerShape(20.dp), placeholder = { Text("Поиск по записям и файлам", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) {
                        Icon(painterResource(R.drawable.ic_close), "Очистить")
                    } })
            }
            if (query.isBlank() && !history) item {
                Capture(draft, busy, model::changeDraft) { entries, source ->
                    val assigned = if (source.mode == "SHOPPING") entries.map { it.copy(shoppingList = board.orEmpty()) } else entries
                    model.capture(assigned, source) {
                        if (entries.any { it.kind == "REMINDER" }) askPermission()
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(when { query.isNotBlank() -> "Найдено · ${visible.size + matches.size + foundAssets.size + foundFacts.size}"
                        history -> "Выполнено"; shoppingFirst -> "Список покупок"; else -> "В планах" },
                        Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    if (query.isBlank()) TextButton({ history = !history }) {
                        Text(if (history) "К планам" else "Выполнено · ${list.count { it.completed }}")
                    }
                }
            }
            if (shoppingFirst) item {
                ShoppingBoard(products, board, { board = it }, expenses, busy, model) { selected = it }
            }
            if (!searching && !history && draft.mode != "SHOPPING") {
                val nearby = dates.filter { it.date <= today.plusDays(30) }
                items(nearby.take(3), key = { "due-" + it.id }) { row ->
                    Surface(onClick = { openDate(row) }, color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text(row.label, fontWeight = FontWeight.SemiBold)
                            Text(row.date.format(DateTimeFormatter.ofPattern("d MMMM yyyy", ru)) + " · без сигнала",
                                color = if (row.date < today) MaterialTheme.colorScheme.error else pine)
                        }
                    }
                }
                if (nearby.size > 3) item { TextButton({ destination = "calendar" }) { Text("Перейти в календарь") } }
            }
            items(foundFacts, key = { "fact-" + it.id }) { row ->
                Surface(onClick = { factId = row.id; assetId = row.assetId ?: "finance"; destination = "areas" },
                    shape = RoundedCornerShape(18.dp)) {
                    Text(row.title + " · " + LocalDate.ofEpochDay(row.onDay).format(dayFormat) +
                        (row.amount?.let { " · " + rub(it) } ?: ""), Modifier.fillMaxWidth().padding(16.dp))
                }
            }
            items(foundAssets, key = { "asset-" + it.id }) { asset ->
                Surface(onClick = { assetId = asset.id; destination = "areas" }, shape = RoundedCornerShape(18.dp)) {
                    Text(asset.title, Modifier.fillMaxWidth().padding(16.dp))
                }
            }
            items(matches, key = { "archive-" + it.file.id }) { hit ->
                Surface(onClick = { documentId = hit.file.id; archive = true }, shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${hit.file.title} · версия ${hit.file.version}", fontWeight = FontWeight.SemiBold)
                        dev.lifehub.archive.MatchExcerpt(hit, requested)
                    }
                }
            }
            if (waitingForIndex) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (!waitingForIndex && visible.isEmpty() && matches.isEmpty() && foundAssets.isEmpty() && foundFacts.isEmpty() && (history || shoppingFirst || dates.none { it.date <= today.plusDays(30) } || searching)) item {
                Text(when { query.isNotBlank() -> "Совпадений нет"
                    history -> "Здесь появятся завершённые дела"
                    shoppingFirst -> "Список пуст. Введите товары через запятую."
                    else -> "Пока дел нет. Добавьте первое в строке выше." }, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            for ((section, group) in groups) {
                val late = section == "Просрочено"
                if (late) item(key = "overdue-control") {
                    Surface(onClick = { expanded = !expanded }, shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Просрочено · ${group.size}", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Text(if (expanded) "Свернуть" else "Показать")
                        }
                    }
                } else if (section.isNotEmpty()) item(key = "section-$section") {
                    Text("$section · ${group.size}", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
                if (late && !expanded) continue
                if (section == "Покупки") {
                    shoppingNotes(group, names, busy, { selected = it }, ::toggle)
                    continue
                }
                items(group, key = { it.id }) { row ->
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
                        Row(Modifier.fillMaxWidth().clickable { selected = row }.padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(row.completed, { toggle(row) }, enabled = !busy)
                            Column(Modifier.weight(1f)) {
                                row.assetId?.let { id -> assets.find { it.id == id }?.let { Text(it.title, color = pine, fontSize = 12.sp) } }
                                Text(row.title, textDecoration = if (row.completed) TextDecoration.LineThrough else null)
                                (row.snoozeAt ?: row.dueAt)?.let { Text(it.label(), fontSize = 13.sp, color = pine) } ?: row.calendarDate(now.zone)?.let {
                                    Text(it.format(dayTitle), fontSize = 13.sp, color = pine)
                                }
                            }
                            if (row.kind == "TASK" && late && row.dueAt == null) {
                                TextButton({
                                    model.change(row, row.copy(day = today.toString()))
                                }, enabled = !busy) { Text("На сегодня") }
                            }
                            if (row.kind in setOf("REMINDER", "EVENT_ALERT")) Icon(painterResource(R.drawable.ic_reminder), "Напоминание")
                            Icon(painterResource(R.drawable.ic_chevron_right), "Изменить", Modifier.padding(10.dp))
                        }
                    }
                }
            }
            if (!searching && !history) item {
                Tiles(areas, assets, facts) { section ->
                    assetId = assets.singleOrNull { !it.archived && Kind.valueOf(it.kind).section == section }?.id
                        ?: "section:" + section.name
                    destination = "areas"
                }
            }
            if (!searching && list.any { it.kind in setOf("REMINDER", "EVENT_ALERT") && !it.completed }) item {
                TextButton({ enable() }) { Text("Проверить и восстановить сигналы") }
            }
        }
        NavigationBar(containerColor = MaterialTheme.colorScheme.surface, windowInsets = WindowInsets(0)) {
            listOf(Triple("home", "Сегодня", R.drawable.ic_today), Triple("calendar", "Календарь", R.drawable.ic_calendar),
                Triple("family", "Семья", R.drawable.ic_family), Triple("areas", "Области", R.drawable.ic_home), Triple("settings", "Настройки", R.drawable.ic_settings))
                .forEach { (route, label, icon) ->
                    NavigationBarItem(selected = route == "home", onClick = { destination = route; query = ""; history = false },
                        icon = { Icon(painterResource(icon), null) }, label = { Text(label, maxLines = 1, fontSize = 10.sp, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) })
                }
        }
        }
    }
}
