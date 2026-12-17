package dev.lifehub

import androidx.compose.runtime.saveable.rememberSaveable
import dev.lifehub.planner.*
import dev.lifehub.areas.Areas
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lifehub.archive.Archive
import dev.lifehub.archive.period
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
    var createDay by remember { mutableStateOf<LocalDate?>(null) }
    var history by remember { mutableStateOf(false) }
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
    var files by remember { mutableStateOf<List<dev.lifehub.storage.ArchiveVersion>>(emptyList()) }
    val store = remember { dev.lifehub.storage.ArchiveStore(context) }
    val revision by store.indexRevision.collectAsStateWithLifecycle()
    var library by remember { mutableStateOf<List<ArchiveVersion>>(emptyList()) }
    LaunchedEffect(store, destination == "settings") {
        if (destination != "settings") try {
            library = store.list()
            store.resumeIndexing()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { model.say("Не удалось прочитать архив") }
    }
    val searching = query.isNotBlank()
    LaunchedEffect(query, revision, library) {
        files = emptyList()
        if (searching) {
            kotlinx.coroutines.delay(160)
            try { files = store.search(query.trim(), library) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { model.say("Архив недоступен для поиска") }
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
    val areas = database.areas()
    val assets by remember(areas) { areas.observeAssets() }.collectAsStateWithLifecycle(emptyList())
    val facts by remember(areas) { areas.observeFacts() }.collectAsStateWithLifecycle(emptyList())
    val details by remember(database) { database.documents().observe() }.collectAsStateWithLifecycle(emptyList())
    val foundAssets = if (!searching) emptyList() else assets.filter { asset ->
        asset.title.contains(query.trim(), true) || facts.any { it.assetId == asset.id && it.title.contains(query.trim(), true) }
    }
    fun back() { destination = "home"; assetId = null }
    fun toggle(row: Entry) = model.change(row, row.copy(completed = !row.completed, snoozeAt = null))
    if (selected != null || createDay != null) {
        fun close() { selected = null; createDay = null }
        EntryEditor(selected, createDay, { entry ->
            model.change(selected, entry, done = ::close)
            if (entry.kind in setOf("REMINDER", "EVENT_ALERT") && Build.VERSION.SDK_INT >= 33) enable()
        }, { model.change(it, null, done = ::close) }, ::close)
    }
    BackHandler(destination != "home") { back() }
    when (destination) {
        "areas" -> { Areas(areas, initialAssetId = assetId, documents = { id ->
            val linked = details.filter { id in it.links.split(",") }
            val versions = library.filter { row -> linked.any { it.versionId == row.id } }
            versions.forEach { file ->
                TextButton({ documentId = file.id; archive = true }) { Text("${file.title} · версия ${file.version}") }
            }
        }, onBack = ::back); return }
        "settings" -> { Settings(database, ::back); return }
        "calendar" -> { Planner(list, { selected = it }, { createDay = it }, ::toggle, ::back); return }
    }
    val visible = remember(list, query, history) {
        list.filter { if (query.isBlank()) it.completed == history else it.title.contains(query.trim(), true) }
            .sortedBy { it.dueAt ?: Long.MAX_VALUE }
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
                        Text(LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM", ru)), color = pine)
                    }
                    TextButton(onClick = { archive = true }) {
                        Icon(painterResource(R.drawable.ic_archive), null)
                        Text(" Архив")
                    }
                }
            }
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    shape = RoundedCornerShape(20.dp), placeholder = { Text("Поиск по делам и файлам") },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) {
                        Icon(painterResource(R.drawable.ic_close), "Очистить")
                    } })
            }
            if (query.isBlank() && !history) item {
                Capture(draft, busy, model::changeDraft) { entries, source ->
                    model.capture(entries, source)
                    if (entries.any { it.kind == "REMINDER" } && Build.VERSION.SDK_INT >= 33) enable()
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(when { query.isNotBlank() -> "Найдено · ${visible.size + matches.size + foundAssets.size}"
                        history -> "Выполнено"; else -> "В планах" },
                        Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    if (query.isBlank()) TextButton({ history = !history }) {
                        Text(if (history) "К планам" else "Выполнено · ${list.count { it.completed }}")
                    }
                }
            }
            if (!searching && !history) {
                val today = LocalDate.now()
                val byId = library.associateBy { it.id }
                val upcoming = details.filterNot { it.archived || it.versionId !in byId }
                    .groupBy { it.seriesId }.values.mapNotNull { group ->
                        val state = seriesState(group.map { it.period() }, today)
                        val due = state.due ?: return@mapNotNull null
                        if (due.end!! > today.plusDays(30)) return@mapNotNull null
                        val file = byId.getValue(due.id)
                        Triple(file, state.gapAfter != null, due.end)
                    }.sortedBy { it.third }
                items(upcoming, key = { "due-" + it.first.id }) { (file, gap, end) ->
                    val prefix = if (gap) "Разрыв после" else if (end < today) "Истёк" else "До"
                    TextButton({ documentId = file.id; archive = true }) {
                        Text("${file.title} · $prefix ${end.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}")
                    }
                }
            }
            items(foundAssets, key = { "asset-" + it.id }) { asset ->
                Surface(onClick = { assetId = asset.id; destination = "areas" }, shape = RoundedCornerShape(18.dp)) {
                    Text(asset.title, Modifier.fillMaxWidth().padding(16.dp))
                }
            }
            items(matches, key = { "archive-" + it.id }) { file ->
                Surface(onClick = { documentId = file.id; archive = true }, shape = RoundedCornerShape(18.dp)) {
                    Text("${file.title} · версия ${file.version}", Modifier.fillMaxWidth().padding(16.dp))
                }
            }
            if (visible.isEmpty() && matches.isEmpty() && foundAssets.isEmpty()) item {
                Text(when { query.isNotBlank() -> "Совпадений нет"
                    history -> "Здесь появятся завершённые дела"
                    else -> "Пока дел нет. Добавьте первое в строке выше." }, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            for (shopping in listOf(false, true)) {
                val group = visible.filter { (it.kind == "SHOPPING") == shopping }
                if (shopping && group.isNotEmpty()) item {
                    Text("Покупки · ${group.size}", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
                items(group, key = { it.id }) { row ->
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
                        Row(Modifier.fillMaxWidth().clickable { selected = row }.padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(row.completed, { toggle(row) }, enabled = !busy)
                            Column(Modifier.weight(1f)) {
                                Text(row.title, textDecoration = if (row.completed) TextDecoration.LineThrough else null)
                                (row.snoozeAt ?: row.dueAt)?.let { Text(it.label(), fontSize = 13.sp, color = pine) } ?: row.day?.let { Text(it, fontSize = 13.sp) }
                            }
                            if (row.kind in setOf("REMINDER", "EVENT_ALERT")) Icon(painterResource(R.drawable.ic_reminder), "Напоминание")
                            Icon(painterResource(R.drawable.ic_chevron_right), "Изменить", Modifier.padding(10.dp))
                        }
                    }
                }
            }
            if (list.any { it.kind in setOf("REMINDER", "EVENT_ALERT") && !it.completed }) item {
                TextButton({ enable() }) { Text("Проверить и восстановить сигналы") }
            }
        }
        NavigationBar(containerColor = MaterialTheme.colorScheme.surface, windowInsets = WindowInsets(0)) {
            listOf(Triple("home", "Сегодня", R.drawable.ic_today), Triple("calendar", "Календарь", R.drawable.ic_calendar),
                Triple("areas", "Области", R.drawable.ic_home), Triple("settings", "Настройки", R.drawable.ic_settings))
                .forEach { (route, label, icon) ->
                    NavigationBarItem(selected = route == "home", onClick = { destination = route; query = ""; history = false },
                        icon = { Icon(painterResource(icon), null) }, label = { Text(label, maxLines = 1, fontSize = 11.sp) })
                }
        }
        }
    }
}
