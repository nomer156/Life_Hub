package dev.lifehub

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lifehub.domain.*
import dev.lifehub.storage.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import java.util.Locale

private val hintFormat = DateTimeFormatter.ofPattern("d MMM · HH:mm", Locale.forLanguageTag("ru"))

@Composable
internal fun Capture(source: CaptureDraft, busy: Boolean, change: (String, CaptureKind) -> Unit,
                     save: (List<Entry>, CaptureDraft) -> Unit) {
    val ink = Color(0xff133f38)
    val mint = Color(0xffc7f5de)
    val kind = CaptureKind.valueOf(source.mode)
    val text = source.body
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var batch by remember { mutableStateOf(false) }
    val products = remember(source) {
        if (kind == CaptureKind.SHOPPING) QuickCapture.shoppingItems(text) else emptyList()
    }
    val preview by key(source) {
        produceState(QuickCapture.parse(text, kind)) {
            while (value.dueAt != null) {
                delay(1000)
                value = QuickCapture.parse(text, kind)
            }
        }
    }
    fun submit() {
        if (busy) return
        val parsed = QuickCapture.parse(text, kind)
        if (parsed.error != null) return
        if (products.size > 1) { batch = true; return }
        save(listOf(Entry(title = parsed.title, kind = kind.name, day = parsed.date?.takeIf { parsed.dueAt == null }?.toString(),
            dueAt = parsed.dueAt?.toInstant()?.toEpochMilli())), source)
        if (kind != CaptureKind.SHOPPING) manager.clearFocus()
    }
    Surface(shape = RoundedCornerShape(24.dp), color = ink, contentColor = Color.White) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Что нужно сделать?", style = MaterialTheme.typography.titleLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(CaptureKind.TASK to "Дело", CaptureKind.SHOPPING to "Покупки",
                    CaptureKind.REMINDER to "Напомнить", CaptureKind.EVENT to "Встреча").forEach { (type, label) ->
                    Surface(selected = kind == type, onClick = {
                        change(text, type)
                        scope.launch { focus.requestFocus() }
                    }, shape = RoundedCornerShape(16.dp), color = if (kind == type) mint else Color(0xff28564c),
                        contentColor = if (kind == type) ink else Color.White) {
                        Text(label, Modifier.padding(horizontal = 10.dp, vertical = 10.dp), fontSize = 14.sp)
                    }
                }
            }
            Surface(shape = RoundedCornerShape(16.dp)) {
                TextField(text, { change(it, kind) }, Modifier.fillMaxWidth().focusRequester(focus),
                    singleLine = true, placeholder = { Text(when (kind) {
                        CaptureKind.SHOPPING -> "Молоко, яйца, хлеб"
                        CaptureKind.REMINDER -> "Завтра в 19:00 забрать заказ"
                        CaptureKind.EVENT -> "Встреча в 15:00"
                        CaptureKind.TASK -> "Например, полить цветы"
                    }, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    trailingIcon = {
                        IconButton({ submit() }, enabled = preview.error == null && !busy) {
                            Icon(painterResource(R.drawable.ic_add), "Добавить")
                        }
                    },
                    colors = TextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface, focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent))
            }
            if (text.isNotBlank() && kind != CaptureKind.SHOPPING) {
                val options = when (kind) {
                    CaptureKind.TASK -> listOf("Сегодня" to "сегодня", "Завтра" to "завтра", "Послезавтра" to "послезавтра")
                    else -> listOf("Через 15 мин" to "через 15 мин", "Через час" to "через 1 час",
                        "Завтра в 9:00" to "завтра в 09:00")
                }
                val choices = remember(text, kind) {
                    options.mapNotNull { (label, suffix) ->
                        val candidate = text.trimEnd() + " " + suffix
                        if (candidate.length <= 600 && QuickCapture.parse(candidate, kind).error == null)
                            label to candidate else null
                    }
                }
                if (choices.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    choices.forEach { (label, value) ->
                        Surface(onClick = { change(value, kind) }, color = mint, contentColor = ink,
                            shape = RoundedCornerShape(14.dp)) {
                            Text(label, Modifier.padding(horizontal = 12.dp, vertical = 10.dp), fontSize = 14.sp)
                        }
                    }
                }
            }
            if (text.isNotBlank()) {
                val hint = preview.error ?: preview.dueAt?.let {
                    it.format(hintFormat) + if (kind == CaptureKind.REMINDER) " · неточный сигнал" else " · без сигнала"
                } ?: preview.date?.let { it.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")) }
                hint?.let { Text(it, color = mint, fontSize = 14.sp) }
            }
        }
    }
    if (batch) {
        var edited by remember(source) { mutableStateOf(products.joinToString("\n")) }
        val lines = edited.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val single = lines.joinToString(", ")
        AlertDialog(onDismissRequest = { batch = false },
        title = { Text("Разделить список?") },
        text = {
            Column {
                OutlinedTextField(edited, { edited = it.take(600) }, Modifier.fillMaxWidth(),
                    label = { Text("Каждый товар с новой строки") }, minLines = 3, maxLines = 7)
                Text("Позиций · ${lines.size}", color = MaterialTheme.colorScheme.primary)
            }
        },
        confirmButton = { TextButton({
            batch = false
            save(lines.map { Entry(title = it, kind = "SHOPPING") }, source)
        }, enabled = lines.isNotEmpty() && !busy) { Text("Добавить по отдельности") } },
        dismissButton = { TextButton({
            batch = false
            save(listOf(Entry(title = if (edited == products.joinToString("\n")) text.trim() else single, kind = "SHOPPING")), source)
        }, enabled = lines.isNotEmpty() && single.length <= 600 && !busy) { Text("Одним пунктом") } })
    }
}
