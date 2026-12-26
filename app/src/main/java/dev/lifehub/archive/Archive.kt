package dev.lifehub.archive

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.lifehub.storage.ArchiveException
import dev.lifehub.storage.ArchiveFailure
import dev.lifehub.storage.ArchiveHit
import dev.lifehub.storage.ArchiveStore
import dev.lifehub.storage.ArchiveVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private fun importError(error: Exception): String = when ((error as? ArchiveException)?.reason) {
    ArchiveFailure.TOO_LARGE -> "Размер файла превышает 12 МиБ."
    ArchiveFailure.UNSUPPORTED -> "Выберите PDF, JPEG, PNG или WebP."
    ArchiveFailure.INVALID -> "Не удалось прочитать файл. Проверьте формат, размер и защиту паролем."
    ArchiveFailure.DUPLICATE -> "Этот файл уже есть в архиве."
    else -> "Не удалось импортировать файл. Проверьте доступ к нему и свободное место."
}

@Composable
fun Archive(db: dev.lifehub.storage.LifeDatabase, initialId: String?, initialQuery: String = "", onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { ArchiveStore(context) }
    val scope = rememberCoroutineScope()
    var versions by remember { mutableStateOf<List<ArchiveVersion>?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf(initialQuery) }
    var format by rememberSaveable { mutableStateOf(ArchiveFormat.ALL) }
    var limit by remember(query, format) { mutableIntStateOf(40) }
    var trash by rememberSaveable { mutableStateOf(false) }
    var removed by remember { mutableStateOf<List<ArchiveVersion>>(emptyList()) }
    var unavailable by remember { mutableIntStateOf(0) }
    var deleting by remember { mutableStateOf<ArchiveVersion?>(null) }
    val details by remember(db) { db.documents().observe() }.collectAsState(emptyList())
    val labels = remember(details, versions) { versionLabels(versions.orEmpty(), details, java.time.LocalDate.now()) }
    var selected by rememberSaveable { mutableStateOf(initialId) }
    var startPage by remember { mutableIntStateOf(-1) }
    var pendingSeries by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val indexStatus by store.indexStatus.collectAsState()
    val filtered = remember(versions, format) { versions?.filter(format::accepts) }
    var hits by remember(query, filtered, refresh, trash) { mutableStateOf<List<ArchiveHit>?>(null) }

    LaunchedEffect(refresh) { store.resumeIndexing() }
    LaunchedEffect(query, filtered, refresh, trash, selected, limit) {
        val requested = query.trim()
        val catalog = filtered ?: return@LaunchedEffect
        if (requested.isNotEmpty() && !trash && selected == null) {
            kotlinx.coroutines.delay(160)
            try {
                // Conflate indexing updates without restarting the debounce on every page.
                store.indexRevision.collect {
                    hits = store.searchWithContext(requested, catalog, limit)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "Не удалось выполнить поиск"
            }
        }
    }
    LaunchedEffect(refresh) {
        try {
            val active = store.snapshot()
            val deleted = store.snapshot(trash = true)
            versions = active.files
            removed = deleted.files
            unavailable = active.unavailableCount + deleted.unavailableCount
            if (selected != null && active.files.none { it.id == selected }) {
                selected = null
                error = "Эта версия документа недоступна."
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "Не удалось прочитать архив."
        }
    }

    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri: Uri? ->
        val series = pendingSeries
        pendingSeries = null
        if (uri != null) {
            busy = true
            error = null
            scope.launch {
                try {
                    val item = store.importFile(uri, series)
                    selected = item.id
                    startPage = 0
                    format = ArchiveFormat.ALL
                    query = ""
                    refresh++
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = importError(failure)
                } finally {
                    busy = false
                }
            }
        }
    }
    fun pick(series: String?) {
        if (busy) return
        pendingSeries = series
        try {
            picker.launch(arrayOf("application/pdf", "image/jpeg", "image/png", "image/webp"))
        } catch (_: Exception) {
            pendingSeries = null
            error = "Системный выбор файлов недоступен."
        }
    }
    fun remove(file: ArchiveVersion, restore: Boolean = false) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                if (trash && !restore) store.eraseTrashed(file.id, db)
                else store.moveToTrash(file.id, restore)
                selected = null
                versions = null
                removed = emptyList()
                hits = null
                refresh++
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Не удалось изменить архив. Обновите список." }
            finally { busy = false }
        }
    }
    deleting?.let { file ->
        AlertDialog(onDismissRequest = { deleting = null },
            title = { Text(if (trash) "Удалить навсегда?" else "Переместить в корзину?") },
            text = { Text("Версия ${file.version} · ${file.title}\n" + if (trash)
                "Восстановить эту версию из приложения будет нельзя." else
                "Версия исчезнет из поиска и сроков. Вернуть её можно из корзины.") },
            confirmButton = { TextButton({ deleting = null; remove(file) }) { Text(if (trash) "Удалить" else "В корзину") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Отмена") } })
    }
    fun back() {
        if (busy) return
        if (trash) { trash = false; return }
        if (selected == null) onBack() else {
            selected = null
            error = null
        }
    }
    BackHandler { back() }
    val current = versions?.find { it.id == selected }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = ::back, enabled = !busy) { Text("Назад") }
            Text(
                current?.title ?: if (trash) "Корзина" else "Архив", Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge, maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (current != null) IconButton({ deleting = current }, enabled = !busy) {
                Icon(androidx.compose.ui.res.painterResource(dev.lifehub.R.drawable.ic_delete), "В корзину")
            } else if (!trash) TextButton({ trash = true }, enabled = !busy) { Text("Корзина · ${removed.size}") }
        }
        indexStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (unavailable > 0) Text(
            "Недоступно файлов в архиве и корзине · $unavailable. Они сохранены на устройстве. Добавление временно отключено.",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall
        )
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { error = null; refresh++ }) { Text("Обновить архив") }
        }
        if (trash) {
            if (removed.isEmpty()) Text("Корзина пуста")
            LazyColumn {
                items(removed, key = { it.id }) { row ->
                    Text("${row.title} · версия ${row.version}")
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton({ remove(row, true) }, enabled = !busy) { Text("Восстановить") }
                        TextButton({ deleting = row }, enabled = !busy) { Text("Удалить навсегда") }
                    }
                }
            }
        } else if (current != null) {
            key(current.id) {
                Details(current, db)
                Viewer(store, current, query, startPage, canImport = !busy && unavailable == 0) {
                    pick(current.seriesId)
                }
            }
        } else {
            OutlinedTextField(
                query, { query = it.take(150) }, Modifier.fillMaxWidth(),
                label = { Text("Поиск по названию и тексту") }, singleLine = true,
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton({ query = "" }) {
                        Icon(androidx.compose.ui.res.painterResource(dev.lifehub.R.drawable.ic_close), "Очистить поиск")
                    }
                }
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                ArchiveFormat.entries.forEach { option ->
                    FilterChip(format == option, { format = option }, { Text(option.label) })
                }
            }
            val all = remember(filtered) { filtered?.map { ArchiveHit(it) } }
            val result = if (query.isBlank()) all else hits
            val latest = remember(versions) {
                versions.orEmpty().groupBy { it.seriesId }.mapValues { (_, files) -> files.maxOf { it.version } }
            }
            val rows = remember(result, limit) {
                result.orEmpty().take(limit).groupBy { it.file.seriesId }.values.map { group ->
                    group.sortedByDescending { it.file.version }
                }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (query.isBlank()) item {
                    Button({ pick(null) }, Modifier.fillMaxWidth(), enabled = !busy && versions != null && unavailable == 0) {
                        Text("Добавить документ или фото")
                    }
                    Text("PDF, JPEG, PNG, WebP до 12 МиБ · Фото до 50 Мп · Только на устройстве",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (result == null && error == null) item { CircularProgressIndicator() }
                if (result != null && rows.isEmpty()) item {
                    Text(if (query.isBlank() && format == ArchiveFormat.ALL)
                        "Здесь появятся ваши документы и фото." else "Нет совпадений")
                }
                items(rows, key = { it.first().file.seriesId }) { group ->
                    var expanded by remember(query, format) { mutableStateOf(query.isNotBlank()) }
                    Card(Modifier.fillMaxWidth()) {
                        for (hit in if (expanded) group else group.take(1)) {
                            val file = hit.file
                            TextButton(
                                { startPage = hit.page ?: 0; selected = file.id; error = null },
                                Modifier.fillMaxWidth(), enabled = !busy
                            ) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(file.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val date = DateFormat.getDateInstance().format(Date(file.createdAt))
                                    labels[file.id]?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                                    val newer = latest[file.seriesId]?.takeIf { it > file.version }
                                    val version = if (newer == null) "Версия ${file.version}"
                                        else "Версия ${file.version} из $newer"
                                    Text("$version · ${file.mime.substringAfter('/').uppercase()} · $date",
                                        style = MaterialTheme.typography.bodySmall)
                                    MatchExcerpt(hit, query)
                                }
                            }
                        }
                        if (group.size > 1) TextButton({ expanded = !expanded }) {
                            Text(if (expanded) "Свернуть" else "История версий (${group.size})")
                        }
                    }
                }
                if (result != null && result.size > limit) item {
                    OutlinedButton({ limit += 40 }, Modifier.fillMaxWidth()) {
                        Text("Показать ещё · ${result.size - limit}")
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Viewer(
    store: ArchiveStore,
    file: ArchiveVersion,
    query: String,
    startPage: Int,
    canImport: Boolean,
    addVersion: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    var page by rememberSaveable { mutableIntStateOf(startPage) }
    var preview by remember { mutableStateOf<Preview?>(null) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(page, retry) {
        preview = null
        failed = false
        if (page == -1) { page = store.matchingPage(file.id, query); return@LaunchedEffect }
        val requestedPage = page
        try {
            preview = withContext(Dispatchers.IO) {
                val bytes = store.read(file.id)
                try {
                    loadPreview(context, bytes, file.mime, requestedPage)
                } finally {
                    bytes.fill(0)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    Text("Версия ${file.version} · ${file.mime.substringAfter('/').uppercase()}")
    Box(Modifier.fillMaxWidth().weight(1f).clipToBounds(), contentAlignment = Alignment.Center) {
        val image = preview
        if (image != null) {
            key(page) {
                var zoom by remember { mutableFloatStateOf(1f) }
                var offset by remember { mutableStateOf(Offset.Zero) }
                Image(
                    image.bitmap.asImageBitmap(), file.title,
                    Modifier.fillMaxSize().pointerInput(Unit) {
                        detectTransformGestures { _, pan, factor, _ ->
                            zoom = (zoom * factor).coerceIn(1f, 5f)
                            val horizontal = size.width * (zoom - 1f) / 2f
                            val vertical = size.height * (zoom - 1f) / 2f
                            offset = Offset(
                                (offset.x + pan.x).coerceIn(-horizontal, horizontal),
                                (offset.y + pan.y).coerceIn(-vertical, vertical)
                            )
                        }
                    }.graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = offset.x
                        translationY = offset.y
                    }
                )
            }
        } else if (failed) {
            TextButton({ retry++ }) { Text("Не удалось открыть. Повторить") }
        } else CircularProgressIndicator()
    }
    if (file.mime == "application/pdf") {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            TextButton({ if (page > 0) page-- }, enabled = page > 0) { Text("Раньше") }
            Text("${page + 1} / ${preview?.pageCount ?: "…"}")
            TextButton({ if (page + 1 < (preview?.pageCount ?: 0)) page++ }, enabled = page + 1 < (preview?.pageCount ?: 0)) { Text("Дальше") }
        }
    }
    OutlinedButton({ confirm = true }, Modifier.fillMaxWidth(), enabled = canImport) { Text("Добавить новую версию") }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Новая версия") },
        text = { Text("Выберите обновлённый файл этого документа. Все предыдущие версии сохранятся.") },
        confirmButton = {
            TextButton({ confirm = false; addVersion() }) { Text("Выбрать файл") }
        },
        dismissButton = { TextButton({ confirm = false }) { Text("Отмена") } }
    )
}
