package dev.lifehub

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lifehub.areas.dayFormat
import dev.lifehub.areas.rub
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
internal fun RecipeWindow(
    model: HubModel, session: PantrySession, today: LocalDate, busy: Boolean, back: () -> Unit,
    done: (String?) -> Unit,
) {
    val context = LocalContext.current
    val dao = requireNotNull(model.db).planning()
    var menu by remember { mutableStateOf<Map<String,String>?>(null) }
    var catalogs by remember { mutableStateOf<List<Catalog>>(emptyList()) }
    LaunchedEffect(dao) {
        try {
            catalogs = withContext(Dispatchers.IO) { context.mealCatalogs() }
            menu = dao.read("menu")?.values().orEmpty()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { back(); model.say("Не удалось открыть рецепты и цены") }
    }
    val fields = menu ?: return
    val cooked = key(today) {
        remember(dao, today) {
            dao.cooked("cooked/$today/", "cooked/${today.plusDays(1)}/")
        }.collectAsStateWithLifecycle(null).value
    } ?: return
    val taken = cooked.map { it.name.substringAfterLast('/').toInt() }.toSet()
    val entries by model.rows.collectAsStateWithLifecycle()
    val pantry = session.fields.toMap()
    val zone = fields["zone"] ?: zones.first()
    var shop by remember { mutableIntStateOf(chains.indexOf(fields["shop"]).coerceAtLeast(0)) }
    var people by remember { mutableIntStateOf(fields["people"]?.toInt() ?: 2) }
    val prices = remember(fields, shop, catalogs) {
        choices(catalogs[shop], "${zones.indexOf(zone)}.$shop.", fields)
    }
    val ideas = remember(pantry, prices, today, people) { recipeIdeas(pantry, prices, today, people) }
    val ready = ideas.count { it.ready }
    var needShop by remember { mutableStateOf(ready == 0) }
    val subset = ideas.filter { it.ready != needShop }
    var request by remember(today) { mutableStateOf<PantryAction?>(null) }
    var error by remember(today) { mutableStateOf<String?>(null) }
    Dialog({ if (!busy) back() }, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Что приготовить", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(back, enabled = !busy) { Text("К запасам") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Порций", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    OutlinedButton({ people-- }, enabled = people > 1) { Text("−") }
                    Text("$people", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
                    OutlinedButton({ people++ }, enabled = people < 20) { Text("+") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(!needShop, { needShop = false }, { Text("Всё есть · $ready") })
                    FilterChip(needShop, { needShop = true }, { Text("Докупить 1–2 · ${ideas.size - ready}") })
                }
                if (needShop) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        chains.forEachIndexed { index, name ->
                            FilterChip(shop == index, { shop = index }, { Text(name) })
                        }
                    }
                    Text("$zone · цены справочные, наличие уточняйте в магазине.", style = MaterialTheme.typography.bodySmall)
                }
                key(people, needShop, shop) {
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            Text("Сначала блюда с продуктами, срок которых истекает в ближайшие три дня. Просроченные остатки не учитываем.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (subset.isEmpty()) item {
                            val hasStock = foods.indices.any { pantry.stockFor(it, today) > 0 }
                            Text(when {
                                !hasStock -> "Укажите в запасах продукты и их количество. Можно начать с крупы или макарон."
                                !needShop && ideas.isNotEmpty() -> "На столько порций запасов не хватает. Уменьшите число порций или выберите «Докупить 1–2»."
                                needShop && ready > 0 -> "Есть блюда без дополнительных покупок. Откройте «Всё есть»."
                                else -> "Нет подходящих рецептов. Проверьте количество продуктов и исключения в недельном меню."
                            })
                        }
                        items(subset, key = { it.dish.name }) { idea ->
                            RecipeCard(idea, taken, today) { slot ->
                                error = null
                                request = PantryAction(today, idea, people, slot)
                            }
                        }
                    }
                }
            }
        }
        request?.let { action ->
            fun close() { if (!busy) { request = null; error = null } }
            val slot = action.slot
            val cart = action.idea.bill
            val pending = entries.orEmpty().filter {
                it.kind == "SHOPPING" && !it.completed && !it.stocked && it.foodIndex != null
            }
            val existing = if (slot != null) null else pending.groupBy { it.shoppingList }.entries.firstOrNull { (_, rows) ->
                cart.buying.all { line ->
                    rows.filter { it.foodIndex == line.index }.sumOf { it.foodUnits?.toLong() ?: 0L } >= line.need
                }
            }?.key
            AlertDialog(onDismissRequest = ::close, title = {
                Text(when {
                    slot != null -> "Подтвердить приготовление?"
                    existing != null -> "Уже в покупках"
                    else -> "Создать список?"
                })
            }, text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(action.idea.dish.name, style = MaterialTheme.typography.titleMedium)
                    if (pantry != session.original) Text("Изменения запасов будут сохранены.")
                    if (slot == null) {
                        Text(chains[shop] + " · " + zone + " · " + cart.priceLabel())
                        cart.buying.forEach { line -> Text(foods[line.index].name + " · " + line.quantity) }
                        val overlaps = cart.buying.filter { line -> pending.any { it.foodIndex == line.index } }
                        if (existing != null) {
                            Text("В списке «${existing.ifBlank { "Основной" }}» уже достаточно продуктов для этого блюда. Оценка в списке может отличаться.")
                            if (existing != action.list) TextButton({
                                error = null
                                model.finishRecipe(requireNotNull(session.original), pantry, action, { error = it }, done)
                            }, enabled = !busy) { Text("Всё равно создать отдельный список") }
                        } else if (overlaps.isNotEmpty()) Text("В других списках уже есть " +
                            overlaps.joinToString { foods[it.index].name } + ". Будет создан отдельный список.",
                            color = MaterialTheme.colorScheme.error)
                    } else {
                        Text("${mealLabels[slot]} · ${today.format(dayFormat)} · порций ${action.portions}")
                        val day = fields["start"]?.let { today.toEpochDay() - LocalDate.parse(it).toEpochDay() }
                        val planned = if (day != null && day in 0L..6L) fields["meal${day * 3 + slot}"] else null
                        if (planned != null && planned != action.idea.dish.name) Text("Заменит в меню на сегодня «$planned».")
                        Text("Списать из запасов")
                        cart.lines.forEach { line ->
                            Text(foods[line.index].name + " · ${line.required} ${line.unit}")
                        }
                    }
                    if (error != null) Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                }
            }, confirmButton = {
                Button({
                    error = null
                    when {
                        existing == null -> model.finishRecipe(requireNotNull(session.original), pantry, action, { error = it }, done)
                        pantry == session.original -> done(existing)
                        else -> model.saveStock(requireNotNull(session.original), pantry, { error = it }) { done(existing) }
                    }
                }, enabled = !busy) {
                    Text(when {
                        existing != null -> "Открыть список"
                        slot == null -> "Создать список"
                        else -> "Списать"
                    })
                }
            }, dismissButton = { TextButton(::close, enabled = !busy) { Text("Отмена") } })
        }
    }
}

private fun MealBill.priceLabel() = when {
    missing == buying.size -> "Цены не указаны"
    missing > 0 -> "От ${rub(total)} · без цены $missing"
    else -> "≈ ${rub(total)} за покупку"
}

@Composable
private fun RecipeCard(idea: RecipeIdea, taken: Set<Int>, today: LocalDate, select: (Int?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedCard(onClick = { open = !open }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(idea.dish.name, style = MaterialTheme.typography.titleMedium)
            if (idea.firstExpiry != null) Text(
                (if (idea.firstExpiry == today) "Срок сегодня" else "До " + idea.firstExpiry.format(dayFormat)) +
                    " · " + idea.useSoon.joinToString { foods[it].name },
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
            if (!idea.ready) {
                Text("Докупить · " + idea.bill.buying.joinToString { foods[it.index].name + " ${it.need} ${it.unit}" })
                Text(idea.bill.priceLabel(), style = MaterialTheme.typography.labelLarge)
            }
            if (open) {
                HorizontalDivider()
                idea.bill.lines.forEach { line ->
                    Text(foods[line.index].name + " · ${line.required} ${line.unit}" +
                        if (line.need == 0) "" else " · дома ${line.stock} ${line.unit}")
                }
                Text(idea.dish.steps)
                if (idea.ready) {
                    val free = idea.slots.filterNot { it in taken }
                    if (free.isEmpty()) Text("На сегодня эти приёмы пищи уже отмечены.")
                    else {
                        Text("Приготовлено сегодня", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            free.forEach { slot -> FilledTonalButton({ select(slot) }) { Text(mealLabels[slot]) } }
                        }
                    }
                } else {
                    idea.bill.buying.forEach { line ->
                        Text(line.quantity + " · " + line.offer.title + " · " + (line.cost?.let(::rub) ?: "Уточнить цену"),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    FilledTonalButton({ select(null) }) { Text("В покупки") }
                }
            }
            Text(if (open) "Свернуть" else "Показать рецепт", style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary)
        }
    }
}
