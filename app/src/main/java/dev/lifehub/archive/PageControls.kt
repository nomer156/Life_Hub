package dev.lifehub.archive

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
internal fun PageControls(page: Int, count: Int?, move: (Int) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        TextButton({ move(page - 1) }, enabled = page > 0) { Text("Раньше", Modifier.semantics { contentDescription = "Предыдущая страница" }) }
        FilledTonalButton({ choosing = true }, enabled = count != null && count > 1,
            modifier = Modifier.semantics { contentDescription = "Перейти к странице" },
            contentPadding = PaddingValues(horizontal = 10.dp)) {
            Text(if (page < 0) "…" else "${page + 1} / ${count ?: "…"}")
        }
        TextButton({ move(page + 1) }, enabled = count != null && page + 1 < count) { Text("Далее") }
    }
    if (choosing && count != null) {
        var input by remember { mutableStateOf("") }
        val destination = input.toIntOrNull()?.takeIf { it in 1..count }
        fun go(to: Int) { choosing = false; move(to - 1) }
        AlertDialog(onDismissRequest = { choosing = false },
            title = { Text("Перейти к странице") },
            text = {
                Column {
                    OutlinedTextField(input, { input = it.filter(Char::isDigit).take(count.toString().length + 1) },
                        label = { Text("Номер от 1 до $count") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { destination?.let { go(it) } }),
                        isError = input.isNotEmpty() && destination == null)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton({ go(1) }) { Text("В начало") }
                        TextButton({ go(count) }) { Text("В конец") }
                    }
                }
            },
            confirmButton = { TextButton({ destination?.let { go(it) } }, enabled = destination != null) { Text("Перейти") } },
            dismissButton = { TextButton({ choosing = false }) { Text("Отмена") } })
    }
}
