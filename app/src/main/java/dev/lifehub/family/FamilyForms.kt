package dev.lifehub.family

import android.app.DatePickerDialog
import android.view.WindowManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.lifehub.storage.Chore
import dev.lifehub.storage.FamilyMember
import dev.lifehub.storage.Redemption
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
private fun Form(
    heading: String, confirm: String, error: String?, busy: Boolean, valid: Boolean, close: () -> Unit,
    save: () -> Unit, content: @Composable ColumnScope.() -> Unit
) {
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = {
        Column {
            Text(heading)
            if (error != null) Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
    }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }, confirmButton = { Button(save, enabled = !busy && valid) { Text(confirm) } },
        dismissButton = { TextButton(close, enabled = !busy) { Text("Отмена") } })
}

@Composable
internal fun MemberDialog(value: FamilyMember, people: List<FamilyMember>, error: String?, busy: Boolean,
    close: () -> Unit, save: (FamilyMember) -> Unit) {
    val existing = people.any { it.id == value.id }
    var name by remember(value.id) { mutableStateOf(value.name) }
    val duplicate = people.any { it.id != value.id && it.name.equals(name.trim(), true) }
    var goal by remember(value.id) { mutableStateOf(value.goal) }
    var price by remember(value.id) { mutableStateOf(if (value.goalPrice > 0) value.goalPrice.toString() else "") }
    val valid = name.isNotBlank() && !duplicate && (goal.isBlank() || (price.toIntOrNull() ?: 0) in 1..100000)
    Form(if (existing) "Профиль" else "Новый участник", if (value.archived) "Вернуть в семью" else "Сохранить",
        error, busy, valid, close, { save(value.copy(name = name.trim(), archived = false, goal = goal.trim(),
            goalPrice = if (goal.isBlank()) 0 else price.toInt())) }) {
        OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true,
            isError = duplicate, label = { Text("Имя или псевдоним") })
        if (duplicate) Text("Такое имя уже есть. Уточните имя.", color = MaterialTheme.colorScheme.error)
        Text("За каждый балл задания участник получает единицу опыта и монету. Каждые 100 опыта открывают новый уровень.")
        OutlinedTextField(goal, { goal = it.take(150) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("На что копим?") }, placeholder = { Text("Например, поход в кино") })
        if (goal.isNotBlank()) OutlinedTextField(price, { price = it.filter(Char::isDigit).take(6) }, Modifier.fillMaxWidth(),
            label = { Text("Цена цели в монетах") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true, isError = price.isNotBlank() && (price.toIntOrNull() ?: 0) !in 1..100000)
        if (existing && !value.archived) {
            HorizontalDivider()
            Text("Профиль можно вернуть из архива. История и монеты сохранятся.")
            OutlinedButton({ save(value.copy(archived = true)) }, enabled = !busy) { Text("В архив") }
        }
    }
}

@Composable
internal fun ChoreDialog(value: Chore, members: List<FamilyMember>, error: String?, busy: Boolean,
    close: () -> Unit, remove: () -> Unit, save: (Chore) -> Unit) {
    val editing = value.title.isNotEmpty()
    var title by remember(value.id) { mutableStateOf(value.title) }
    var assignee by remember(value.id) { mutableStateOf(value.memberId) }
    var points by remember(value.id) { mutableStateOf(value.points.toString()) }
    var day by remember(value.id) { mutableStateOf(value.dueDay?.let { LocalDate.ofEpochDay(it) }) }
    var deleting by remember { mutableStateOf(false) }
    if (deleting) {
        Form("Удалить поручение?", "Удалить", error, busy, true, { deleting = false }, remove) { Text(value.title) }
        return
    }
    val number = points.toIntOrNull() ?: 0
    val valid = title.isNotBlank() && number in 1..100 && members.any { it.id == assignee }
    Form(if (editing) "Изменить поручение" else "Новое поручение", if (editing) "Сохранить" else "Назначить",
        error, busy, valid, close, {
            save(value.copy(title = title.trim(), memberId = assignee, points = number, dueDay = day?.toEpochDay()))
        }) {
        OutlinedTextField(title, { title = it.take(150) }, Modifier.fillMaxWidth(), maxLines = 3, label = { Text("Что сделать?") })
        Text("Исполнитель", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            members.sortedByDescending { it.id == value.memberId }.forEach { person ->
                FilterChip(person.id == assignee, { assignee = person.id }, { Text(person.name) })
            }
        }
        Text("Награда", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(5, 10, 20).forEach { preset ->
                FilterChip(number == preset, { points = preset.toString() }, { Text("+$preset") })
            }
        }
        OutlinedTextField(points, { points = it.filter(Char::isDigit).take(3) }, singleLine = true,
            label = { Text("Опыт и монеты от 1 до 100") }, isError = points.isNotBlank() && number !in 1..100,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        DateField(day) { day = it }
        if (editing) TextButton({ deleting = true }, enabled = !busy) {
            Text("Удалить поручение", color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun DateField(day: LocalDate?, change: (LocalDate?) -> Unit) {
    val context = LocalContext.current
    val today = LocalDate.now()
    val picker = remember { mutableStateOf<DatePickerDialog?>(null) }
    DisposableEffect(Unit) { onDispose { picker.value?.dismiss() } }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(day == null, { change(null) }, { Text("Без срока") })
        FilterChip(day == today, { change(today) }, { Text("Сегодня") })
        FilterChip(day == today.plusDays(1), { change(today.plusDays(1)) }, { Text("Завтра") })
    }
    OutlinedButton({
        val base = day ?: today
        val dialog = DatePickerDialog(context, { _, year, month, date -> change(LocalDate.of(year, month + 1, date)) },
            base.year, base.monthValue - 1, base.dayOfMonth)
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnDismissListener { picker.value = null }
        picker.value = dialog
        dialog.show()
    }, Modifier.fillMaxWidth()) { Text(day?.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")) ?: "Выбрать дату") }
}

@Composable
internal fun RewardDialog(value: Redemption, name: String, coins: Long, error: String?, busy: Boolean,
    close: () -> Unit, save: (Redemption) -> Unit) {
    var title by remember(value.id) { mutableStateOf("") }
    var price by remember(value.id) { mutableStateOf("") }
    val cost = price.toIntOrNull() ?: 0
    val valid = cost in 1..100_000 && cost.toLong() <= coins
    Form("Выдать приз", "Списать монеты", error, busy, valid && title.isNotBlank(), close, {
        save(value.copy(title = title.trim(), price = cost))
    }) {
        Text("$name · доступно монет $coins")
        OutlinedTextField(title, { title = it.take(150) }, Modifier.fillMaxWidth(), maxLines = 3,
            label = { Text("Какой приз?") }, placeholder = { Text("Например, выбрать фильм") })
        OutlinedTextField(price, { price = it.filter(Char::isDigit).take(6) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Стоимость в монетах") }, isError = price.isNotBlank() && !valid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        Text(when {
            valid -> "После выдачи останется ${coins - cost} мон. Списание нельзя отменить."
            cost.toLong() > coins -> "Пока не хватает монет."
            else -> "Укажите стоимость от 1 до 100 000 монет."
        })
    }
}
