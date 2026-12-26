package dev.lifehub.family

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lifehub.R
import dev.lifehub.storage.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

private val calendar = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("ru"))
private fun stamp(epoch: Long) = Instant.ofEpochMilli(epoch).atZone(ZoneId.systemDefault()).format(calendar)
private enum class Panel(val label: String) { TASKS("Поручения"), REWARDS("Призы"), SHOP("Покупки"), DONE("Готово") }

@Composable
internal fun FamilyScreen(db: LifeDatabase, onBack: () -> Unit, initialChore: String?, products: List<Entry>, toggleProduct: (Entry) -> Unit) {
    val dao = remember(db) { db.household() }
    val people by remember(dao) { dao.members() }.collectAsStateWithLifecycle(emptyList())
    val tasks by remember(dao) { dao.chores() }.collectAsStateWithLifecycle(emptyList())
    val prizes by remember(dao) { dao.redemptions() }.collectAsStateWithLifecycle(emptyList())
    var selected by remember { mutableStateOf<String?>(null) }
    var archived by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf(Panel.TASKS) }
    var memberForm by remember { mutableStateOf<FamilyMember?>(null) }
    var taskForm by remember { mutableStateOf<Chore?>(null) }
    var rewardForm by remember { mutableStateOf<Redemption?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var pendingLink by remember(initialChore) { mutableStateOf(initialChore) }
    LaunchedEffect(pendingLink, tasks, people) {
        val item = tasks.find { it.id == pendingLink } ?: return@LaunchedEffect
        val owner = people.find { it.id == item.memberId } ?: return@LaunchedEffect
        selected = owner.id
        archived = owner.archived
        if (item.finished == null && !owner.archived) taskForm = item else panel = Panel.DONE
        pendingLink = null
    }
    val members = people.filter { it.archived == archived }.sortedBy { it.name.lowercase() }
    val member = members.find { it.id == selected } ?: members.firstOrNull()
    val shopping = remember(member, products) { products.filter { it.buyerId == member?.id && !it.completed } }
    var claim by remember(member) { mutableStateOf(false) }
    val personal = remember(member, tasks) { tasks.filter { it.memberId == member?.id } }
    val pending = remember(personal) {
        personal.filter { it.finished == null }.sortedWith(compareBy<Chore> { it.dueDay ?: Long.MAX_VALUE }.thenByDescending { it.created })
    }
    val finished = remember(personal) { personal.filter { it.finished != null }.sortedByDescending { it.finished } }
    val spent = remember(member, prizes) { prizes.filter { it.memberId == member?.id }.sortedByDescending { it.created } }
    val xp = finished.sumOf { it.points.toLong() }
    val coins = xp - spent.sumOf { it.price.toLong() }
    fun close() { memberForm = null; taskForm = null; rewardForm = null; error = null }
    fun save(success: String, conflict: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
                close()
                scope.launch { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(success) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val message = if (e is IllegalArgumentException) conflict else "Не удалось сохранить. Попробуйте ещё раз."
                if (memberForm != null || taskForm != null || rewardForm != null) error = message
                else scope.launch { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(message) }
            } finally { busy = false }
        }
    }
    val stale = "Поручение изменилось. Откройте его заново."
    if (claim && member != null) AlertDialog({ claim = false }, title = { Text("Выдать приз?") },
        text = { Text(member.goal + " · " + member.goalPrice + " монет. Опыт и уровень сохранятся.") },
        confirmButton = { Button({
            claim = false
            save("Цель достигнута!", "Проверьте баланс и актуальность цели.") {
                dao.claimGoal(member)
                panel = Panel.REWARDS
            }
        }, enabled = !busy) { Text("Выдать") } },
        dismissButton = { TextButton({ claim = false }) { Text("Отмена") } })
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onBack) { Text("Назад") }
                    Text("Семья", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    if (archived || people.any { it.archived }) TextButton({
                        archived = !archived; selected = null; panel = Panel.TASKS
                    }, enabled = !busy) { Text(if (archived) "Активные" else "Архив") }
                }
                Text("Профили и поручения видны на этом телефоне. Приглашения на другие устройства не отправляются.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            if (members.isEmpty()) item {
                Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(if (archived) "Архив пуст" else "Кому поручить дело?", style = MaterialTheme.typography.titleLarge)
                        if (!archived) {
                            Text("Добавьте имя, выберите поручение и назначьте награду. Заработанные монеты можно обменять на семейные призы.")
                            Button({ memberForm = FamilyMember(name = "") }) { Text("Добавить участника") }
                        }
                    }
                }
            }
            if (member != null) {
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!archived) AssistChip({ memberForm = FamilyMember(name = "") }, { Text("+ Участник") }, enabled = !busy)
                        for (person in members) FilterChip(person.id == member.id, {
                            selected = person.id; panel = Panel.TASKS
                        }, { Text(person.name) }, enabled = !busy)
                    }
                    Profile(member, xp, coins, pending.size, finished.size, { memberForm = member }, busy)
                    if (member.goalPrice > 0 && !archived) {
                        Spacer(Modifier.height(8.dp))
                        Surface(onClick = { memberForm = member }, shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.primaryContainer) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(member.goal, fontWeight = FontWeight.Bold)
                                LinearProgressIndicator(progress = { (coins.toFloat() / member.goalPrice).coerceIn(0f,1f) },
                                    modifier = Modifier.fillMaxWidth())
                                if (coins >= member.goalPrice) Button({ claim = true }, enabled = !busy) {
                                    Text("Получить за ${member.goalPrice} мон.")
                                } else Text("До цели · ${member.goalPrice - coins} из ${member.goalPrice} мон.")
                            }
                        }
                    }
                }
                if (!archived) item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ taskForm = Chore(memberId = member.id, title = "", points = 10) },
                            Modifier.weight(1f), enabled = !busy) { Text("+ Поручение") }
                        OutlinedButton({ rewardForm = Redemption(memberId = member.id, title = "", price = 0) },
                            Modifier.weight(1f), enabled = !busy && coins > 0) { Text("Выдать приз") }
                    }
                }
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Panel.entries.forEach { option ->
                            FilterChip(panel == option, { panel = option }, { Text(option.label) })
                        }
                    }
                    val hint = when (panel) {
                        Panel.TASKS -> if (pending.isEmpty()) "Открытых поручений нет." else null
                        Panel.DONE -> if (finished.isEmpty()) "Завершённые поручения появятся здесь." else null
                        Panel.SHOP -> if (shopping.isEmpty()) "Выберите покупателя в карточке товара на главной."
                            else "Нажмите на товар, чтобы отметить покупку. Расход вносится по чеку отдельно."
                        Panel.REWARDS -> "Выдайте согласованный приз, например выбор фильма. Потраченные монеты не снижают уровень."
                    }
                    hint?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                if (panel == Panel.SHOP) {
                    items(shopping, key = { "shop-" + it.id }) { row ->
                        OutlinedCard(onClick = { toggleProduct(row) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(false, null)
                                Text(listOf(row.title, row.quantity, row.shoppingList).filter(String::isNotBlank).joinToString(" · "),
                                    Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                } else if (panel == Panel.REWARDS) {
                    items(spent, key = { it.id }) { row ->
                        Surface(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(row.title, fontWeight = FontWeight.Medium)
                                    Text(stamp(row.created), style = MaterialTheme.typography.bodySmall)
                                }
                                Text("−${row.price} мон.", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    items(if (panel == Panel.TASKS) pending else finished, key = { it.id }) { row ->
                        ChoreCard(row, busy || archived, { taskForm = row }) {
                            if (row.finished == null) save("+${row.points} опыта и монет · ${member.name}", stale) {
                                dao.complete(row)
                            } else save("Поручение возвращено", "Нельзя отменить, если монеты уже потрачены или запись изменилась.") {
                                dao.undo(row)
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(48.dp)) }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
    }
    memberForm?.let { value ->
        MemberDialog(value, people, error, busy, ::close) { result ->
            save(if (result.archived) "Профиль в архиве" else "Профиль сохранён",
                "Сначала завершите или переназначьте открытые поручения. Проверьте имя.") {
                dao.saveMember(result)
                archived = false
                selected = result.id
                panel = Panel.TASKS
            }
        }
    }
    taskForm?.let { value ->
        ChoreDialog(value, members, error, busy, ::close, {
            save("Поручение удалено", stale) { dao.removeChore(value) }
        }) { result ->
            save("Поручение сохранено", stale) {
                dao.saveChore(result)
                selected = result.memberId
                panel = Panel.TASKS
            }
        }
    }
    rewardForm?.let { value ->
        RewardDialog(value, people.find { it.id == value.memberId }?.name.orEmpty(), coins, error, busy, ::close) { result ->
            save("Приз выдан · −${result.price} мон.", "Недостаточно монет или профиль архивирован.") {
                dao.redeem(result)
                panel = Panel.REWARDS
            }
        }
    }
}

@Composable
private fun Profile(member: FamilyMember, xp: Long, coins: Long, pending: Int, done: Int, edit: () -> Unit, busy: Boolean) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = Color(0xff143f37), contentColor = Color.White) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = Color(0xffffdc85), contentColor = Color(0xff533900)) {
                    Icon(painterResource(R.drawable.ic_star), null, Modifier.padding(9.dp).size(22.dp))
                }
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(member.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("Уровень ${xp / 100 + 1} · $xp опыта")
                }
                IconButton(edit, enabled = !busy) { Icon(painterResource(R.drawable.ic_edit), "Настроить профиль") }
            }
            LinearProgressIndicator(progress = { (xp % 100) / 100f }, modifier = Modifier.fillMaxWidth(),
                color = Color(0xffa4efcf), trackColor = Color(0xff43655e))
            Text("До нового уровня · ${100 - xp % 100} опыта", style = MaterialTheme.typography.bodySmall)
            Text("Монеты · $coins", color = Color(0xffffdc85), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold)
            Text("В работе · $pending     Готово · $done", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ChoreCard(row: Chore, disabled: Boolean, edit: () -> Unit, toggle: () -> Unit) {
    val finished = row.finished
    val date = row.dueDay?.let { LocalDate.ofEpochDay(it) }
    val late = finished == null && date != null && date < LocalDate.now()
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                if (finished == null) IconButton(edit, enabled = !disabled) {
                    Icon(painterResource(R.drawable.ic_edit), "Изменить или переназначить")
                }
            }
            Text(when {
                finished != null -> "Выполнено · ${stamp(finished)}"
                date == null -> "Без срока"
                late -> "Просрочено · ${date.format(calendar)}"
                else -> "До ${date.format(calendar)}"
            }, style = MaterialTheme.typography.bodySmall,
                color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("+${row.points} опыта и монет", Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
                if (finished == null) FilledTonalButton(toggle, enabled = !disabled) { Text("Готово") }
                else if (!disabled) TextButton(toggle) { Text("Отменить") }
            }
        }
    }
}
