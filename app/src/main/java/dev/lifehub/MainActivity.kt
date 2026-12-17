package dev.lifehub

import android.Manifest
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
import dev.lifehub.domain.*
import dev.lifehub.storage.Entry
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

private val pine = Color(0xff123b36)
private val mint = Color(0xffd5f4df)
private val paper = Color(0xfff5f6f0)
private val ru = Locale.forLanguageTag("ru")
private val stamp = DateTimeFormatter.ofPattern("d MMM · HH:mm", ru)
private fun Long.label() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).format(stamp)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = pine, secondaryContainer = mint,
                surface = Color.White, background = paper, onBackground = pine)) {
                Surface(Modifier.fillMaxSize(), color = paper) {
                    Box(Modifier.safeDrawingPadding().imePadding()) { Home() }
                }
            }
        }
    }
}

@Composable
private fun Home(model: HubModel = viewModel()) {
    val data by model.rows.collectAsStateWithLifecycle()
    val broken by model.error.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val message by model.notice.collectAsStateWithLifecycle()
    val draft by model.draft.collectAsStateWithLifecycle()
    var archive by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(CaptureKind.TASK) }
    var selected by remember { mutableStateOf<Entry?>(null) }
    var history by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) model.reschedule() else model.notice.value = "Записи сохранены. Уведомления отключены."
    }
    fun enable() {
        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else model.reschedule()
    }
    var documentId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    if (archive) { Archive(documentId) { archive = false; documentId = null }; return }
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    var files by remember { mutableStateOf<List<dev.lifehub.storage.ArchiveVersion>>(emptyList()) }
    val searching = query.isNotBlank()
    LaunchedEffect(searching) {
        if (searching) {
            try { files = dev.lifehub.storage.ArchiveStore(context).list() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { model.notice.value = "Архив недоступен для поиска" }
        } else files = emptyList()
    }
    val matches = if (searching) files.filter { it.title.contains(query.trim(), true) } else emptyList()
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
    val visible = remember(list, query, history) {
        list.filter { if (query.isBlank()) it.completed == history else it.title.contains(query.trim(), true) }
            .sortedBy { it.dueAt ?: Long.MAX_VALUE }
    }
    val snacks = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let { snacks.showSnackbar(it); model.notice.value = null }
    }
    BackHandler(query.isNotEmpty() || history) { query = ""; history = false }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                Capture(kind, { kind = it }, draft, { model.draft.value = it }, busy) { entry ->
                    model.save(entry, new = true)
                    if (entry.kind == "REMINDER" && Build.VERSION.SDK_INT >= 33) enable()
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(when { query.isNotBlank() -> "Найдено · ${visible.size + matches.size}"
                        history -> "Выполнено"; else -> "В планах" },
                        Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    if (query.isBlank()) TextButton({ history = !history }) {
                        Text(if (history) "К планам" else "Выполнено · ${list.count { it.completed }}")
                    }
                }
            }
            items(matches, key = { "archive-" + it.id }) { file ->
                Surface(onClick = { documentId = file.id; archive = true }, shape = RoundedCornerShape(18.dp)) {
                    Text("${file.title} · версия ${file.version}", Modifier.fillMaxWidth().padding(16.dp))
                }
            }
            if (visible.isEmpty() && matches.isEmpty()) item {
                Text(when { query.isNotBlank() -> "Совпадений нет"
                    history -> "Здесь появятся завершённые дела"
                    else -> "Пока дел нет. Добавьте первое в строке выше." }, color = Color.DarkGray)
            }
            for (shopping in listOf(false, true)) {
                val group = visible.filter { (it.kind == "SHOPPING") == shopping }
                if (shopping && group.isNotEmpty()) item {
                    Text("Покупки · ${group.size}", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
                items(group, key = { it.id }) { row ->
                    Surface(shape = RoundedCornerShape(18.dp), color = Color.White) {
                        Row(Modifier.fillMaxWidth().clickable { selected = row }.padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(row.completed, { model.save(row.copy(completed = it)) }, enabled = !busy)
                            Column(Modifier.weight(1f)) {
                                Text(row.title, textDecoration = if (row.completed) TextDecoration.LineThrough else null)
                                row.dueAt?.let { Text(it.label(), fontSize = 13.sp, color = pine) }
                            }
                            if (row.kind == "REMINDER") Icon(painterResource(R.drawable.ic_reminder), "Напоминание")
                            Icon(painterResource(R.drawable.ic_chevron_right), "Изменить", Modifier.padding(10.dp))
                        }
                    }
                }
            }
            if (list.any { it.kind == "REMINDER" && !it.completed }) item {
                TextButton({ enable() }) { Text("Проверить и восстановить сигналы") }
            }
        }
        SnackbarHost(snacks, Modifier.align(Alignment.BottomCenter))
    }
    selected?.let { item ->
        var name by remember(item.id) { mutableStateOf(item.title) }
        var delete by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { selected = null },
            title = { Text(if (delete) "Удалить запись?" else "Изменить название") },
            text = { if (delete) Text(item.title) else OutlinedTextField(name, { name = it.take(300) }) },
            confirmButton = {
                TextButton({
                    model.save(item.copy(title = name.trim()), remove = delete)
                    selected = null
                }, enabled = !busy && (delete || name.isNotBlank())) { Text(if (delete) "Удалить" else "Сохранить") }
            }, dismissButton = {
                TextButton({ if (delete) selected = null else delete = true }) { Text(if (delete) "Отмена" else "Удалить…") }
            })
    }
}

@Composable
private fun Capture(kind: CaptureKind, choose: (CaptureKind) -> Unit, draft: String,
                    change: (String) -> Unit, busy: Boolean, save: (Entry) -> Unit) {
    // Refresh relative times and reject an expired absolute time while the form is open.
    val preview by key(draft, kind) { produceState(QuickCapture.parse(draft, kind)) {
        do {
            value = QuickCapture.parse(draft, kind)
            if (value.dueAt == null) break
            kotlinx.coroutines.delay(1000)
        } while (true)
    } }
    Surface(shape = RoundedCornerShape(26.dp), color = pine, contentColor = Color.White) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Что нужно сделать?", fontWeight = FontWeight.SemiBold, fontSize = 21.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(CaptureKind.TASK to "Дело", CaptureKind.SHOPPING to "Покупки",
                    CaptureKind.REMINDER to "Напомнить").forEach { (type, label) ->
                    Surface(onClick = { choose(type) }, shape = RoundedCornerShape(16.dp),
                        color = if (kind == type) mint else Color(0xff28514a),
                        contentColor = if (kind == type) pine else Color.White) {
                        Text(label, Modifier.padding(horizontal = 12.dp, vertical = 12.dp), fontSize = 14.sp)
                    }
                }
            }
            Surface(shape = RoundedCornerShape(17.dp), color = Color.White) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextField(draft, { change(it.take(300)) }, Modifier.weight(1f), maxLines = 3,
                        enabled = !busy, placeholder = { Text(when (kind) {
                            CaptureKind.SHOPPING -> "Добавить товар"
                            CaptureKind.REMINDER -> "Завтра в 19:00 забрать заказ"
                            else -> "Например, полить цветы"
                        }) },
                        colors = TextFieldDefaults.colors(focusedContainerColor = Color.White,
                            unfocusedContainerColor = Color.White, focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent))
                    IconButton(onClick = {
                        save(Entry(title = if (preview.date != null && preview.dueAt == null) draft.trim()
                            else preview.title, kind = kind.name, dueAt = preview.dueAt?.toInstant()?.toEpochMilli()))
                    }, enabled = preview.error == null && !busy) {
                        Icon(painterResource(R.drawable.ic_add), "Добавить")
                    }
                }
            }
            if (draft.isNotBlank()) {
                val hint = preview.error ?: preview.dueAt?.let {
                    it.format(stamp) + if (kind == CaptureKind.REMINDER) " · сигнал приблизительно" else " · без сигнала"
                }
                hint?.let { Text(it, color = mint, fontSize = 14.sp) }
            }
        }
    }
}
