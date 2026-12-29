package dev.lifehub

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.lifehub.areas.*
import dev.lifehub.storage.Entry
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.*

// Keep uncommitted inputs in the activity model through configuration changes, never in a Bundle.
internal class MealSession {
    val fields = mutableStateMapOf<String,String>()
    var page by mutableIntStateOf(-1)
    var seed by mutableIntStateOf(0)
    var initialStock:Map<String,String>?=null
}

@Composable
internal fun MealButton(model: HubModel, busy: Boolean, choose: (String?) -> Unit) {
    var session by model.mealSession
    AssistChip({ session = MealSession() }, { Text("Меню на неделю") })
    val working = session ?: return
    val context = LocalContext.current
    var data by remember { mutableStateOf<Map<String,String>?>(null) }
    var catalogs by remember { mutableStateOf<List<Catalog>>(emptyList()) }
    LaunchedEffect(model) {
        try {
            val dao = requireNotNull(model.db).planning()
            catalogs = withContext(Dispatchers.IO) { context.mealCatalogs() }
            val stock=working.initialStock ?: dao.readPantry().also { working.initialStock=it }
            data = dao.read("menu")?.values().orEmpty().filterKeys { !it.startsWith("stock") }+stock
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { session = null; model.say("Не удалось открыть меню и цены") }
    }
    data?.let { saved ->
        PlanWindow(working,requireNotNull(model.db).planning(),saved,catalogs,busy,{ session=null },model::forgetMenu) { values,list,items,cooking,fail ->
            model.saveMenu(values,list,items,cooking,fail) {
                if (items.isNotEmpty()) choose(list)
                session = null
                model.say(if(cooking!=null) "Приготовлено · запасы обновлены" else if (items.isEmpty()) "Меню сохранено" else "Добавлено товаров · ${items.size}")
            }
        }
    }
}

private val dateFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy")
private val dayLabel = DateTimeFormatter.ofPattern("EEEE, dd.MM",java.util.Locale.forLanguageTag("ru"))

@Composable
private fun PlanWindow(session:MealSession, dao:dev.lifehub.storage.PlannerStateDao, saved: Map<String,String>, catalogs: List<Catalog>, busy: Boolean, close: () -> Unit,
                    forget: ((String)->Unit)->Unit,
                    save: (Map<String,String>, String, List<Entry>, Int?, (String) -> Unit) -> Unit) {
    val today by produceState(LocalDate.now()) { while(true) { delay(30000); value=LocalDate.now() } }
    val initial = remember { mapOf(
        "people" to "2", "budget" to "5000", "zone" to zones.first(), "shop" to chains.first(),
        "start" to today.toString()
    )+saved }
    val fields = remember(session) { session.fields.apply { if(isEmpty()) putAll(initial) } }
    var removing by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    fun exit() { if (!busy) { if (fields.toMap()==initial) close() else confirm=true } }
    var page by session::page
    if(page<0) page=if(saved["meal0"]==null) 0 else 2
    var error by remember { mutableStateOf("") }
    var cooking by remember { mutableStateOf<Int?>(null) }
    var focus by remember { mutableStateOf<Int?>(null) }
    var seed by session::seed
    val city = fields.getValue("zone")
    val shop = fields.getValue("shop")
    val shopIndex = chains.indexOf(shop)
    val people = fields.getValue("people").toIntOrNull() ?: 0
    val budget = decimal(fields.getValue("budget"),2) ?: 0
    val start = LocalDate.parse(fields.getValue("start"))
    val list = "$shop · ${start.format(dateFormat)} · $city"
    val valid = people in 1..20 && budget>0
    val recorded=key(start) {
        remember(dao,start) { dao.cooked("cooked/$start/","cooked/${start.plusDays(7)}/") }.collectAsStateWithLifecycle(null).value
    } ?: return
    val cooked=remember(start,recorded) {recorded.associate { row ->
        val parts=row.name.split('/')
        val day=(LocalDate.parse(parts[1]).toEpochDay()-start.toEpochDay()).toInt()
        day*3+parts[2].toInt() to row.values()
    }}
    val rawStock = foods.indices.map { fields.stockFor(it,today) }
    val until = foods.indices.map { i ->
        fields["expiry$i"]?.let { (LocalDate.parse(it).toEpochDay()-start.toEpochDay()+1).coerceIn(0L,7L).toInt() } ?: 7
    }
    fun prefix(index:Int) = "${zones.indexOf(city)}.$index."
    val prices = catalogs.mapIndexed { index,catalog -> choices(catalog,prefix(index),fields) }
    val selected = prices[shopIndex]
    val fixed = cooked.mapValues { allDishes.getValue(it.value.getValue("dish")) }
    val meals = (0..20).mapNotNull { fixed[it] ?: allDishes[fields["meal$it"]] }
        .takeIf { it.size == 21 }.orEmpty()
    val hasMenu = meals.isNotEmpty()
    val done=cooked.keys
    val stock=stockForWeek(meals,people,rawStock,until,done)
    val pending=meals.filterIndexed { i,_ -> i !in done }
    val amounts = quantities(pending,people)
    val bills = prices.map { bill(pending,people,it,stock) }
    val result = bills[shopIndex]
    val excluded = result.unavailable || pending.any { d -> d.parts.keys.any { selected[it].banned } }
    fun go(n:Int,item:Int?=null) { error=""; page=n; focus=item }
    fun generate() {
        val next = menu(people,budget,selected,rawStock,seed++,meals,fields["batch"]?.toInt() ?: 1,fixed,until)
        if (next.isEmpty()) {
            error="Недостаточно блюд. Разрешите часть продуктов на вкладке «Цены»."
        } else {
            next.forEachIndexed { index,d -> fields["meal$index"]=d.name }
            go(2)
        }
    }
    fun snapshot()=fields.toMap()+cooked.mapKeys { "meal${it.key}" }.mapValues { it.value.getValue("dish") }
    fun persist(buy:Boolean) {
        val entries = if (!buy) emptyList() else result.shoppingEntries(list)
        save(snapshot(),list,entries,null) { error=it }
    }
    Dialog(::exit,DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
                    Text("Меню на неделю",style=MaterialTheme.typography.titleLarge,modifier=Modifier.weight(1f))
                    TextButton(::exit,enabled= !busy) { Text("Закрыть") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    listOf("План","Цены","Меню","Корзина").forEachIndexed { index,label ->
                        FilterChip(page==index,{go(index)},{Text(label)},enabled=index<2 || valid && hasMenu)
                    }
                }
                if (page>=2) {
                    Text("$shop · $city · $people чел. · ${start.format(dateFormat)}")
                    Text(when {
                        excluded -> "В меню есть исключённые продукты"
                        result.missing>0 -> "Учтено ${rub(result.total)} · без цены ${result.missing} из ${result.buying.size}"
                        result.total>budget -> "≈ ${rub(result.total)} · сверх бюджета на ${rub(result.total-budget)}"
                        else -> "≈ ${rub(result.total)} · останется ${rub(budget-result.total)}"
                    },style=MaterialTheme.typography.titleMedium)
                }
                if (page!=0) Text(if (city=="МО") "Для области ориентир по каталогу Москвы и ценам без региона. Наличие уточняйте в магазине."
                    else "Цены справочные, часть без региона. Наличие уточняйте в магазине.",style=MaterialTheme.typography.bodySmall)
                key(page) {
                    when(page) {
                        0 -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                            Text("Где покупаем",style=MaterialTheme.typography.titleMedium)
                            listOf("zone" to zones,"shop" to chains).forEach { (key,values) ->
                                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                    values.forEach { v ->
                                        FilterChip(fields[key]==v,{fields[key]=v; error=""},{Text(v)})
                                    }
                                }
                            }
                            Text("В каталоге ${catalogs[shopIndex].values.sumOf { it.size }} предложений · ${catalogs[shopIndex].size} из ${foods.size} продуктов меню.")
                            Text("Снимок от 27.12.2026. Дату цены магазины указали не везде. Для области используем московские ориентиры. Свои цены сохраняются отдельно для каждой сети и региона.",style=MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                MealNumber("Человек",fields.getValue("people"),Modifier.weight(1f),2){fields["people"]=it}
                                MealNumber("Бюджет, ₽",fields.getValue("budget"),Modifier.weight(1.3f),10,true){fields["budget"]=it}
                            }
                            if (!valid) Text("Укажите 1–20 человек и положительный бюджет.")
                            Text("С ${start.format(dateFormat)} по ${start.plusDays(6).format(dateFormat)}",style=MaterialTheme.typography.titleMedium)
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                listOf("Сегодня" to today,"Завтра" to today.plusDays(1),
                                    "С понедельника" to today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))).forEach { (label,d) ->
                                    TextButton({
                                        if(start!=d) {
                                            fields["start"]=d.toString()
                                        }
                                    }) { Text(label) }
                                }
                            }
                            Text("Один обед готовим на",style=MaterialTheme.typography.titleMedium)
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                listOf("1 день","2 дня","3 дня").forEachIndexed { index,label ->
                                    val count=(index+1).toString()
                                    FilterChip((fields["batch"] ?: "1")==count,{fields["batch"]=count},{Text(label)})
                                }
                            }
                            SavedWeeks(dao,valid) { previous ->
                                previous.forEach { (k,v) -> if(k.drop(4).toInt() !in done) fields[k]=v }
                                go(2)
                            }
                            if(saved.isNotEmpty()) TextButton({removing=true}) { Text("Удалить все планы и запасы") }
                            Text("На каждый день — завтрак, обед и ужин. Вода и соль не включены. В ценах можно указать остатки и исключить продукты. Сохраняется одна версия на каждую дату начала. Уже созданные списки остаются.")
                        }
                        1 -> MealPrices(catalogs[shopIndex],prefix(shopIndex),fields,selected,amounts,focus,Modifier.weight(1f))
                        2 -> MealDays(meals,people,start,selected,stock,rawStock,until,result,amounts,cooked,{ cooking=it },Modifier.weight(1f)) { i,dish ->
                            fields["meal$i"]=dish.name
                        }
                        3 -> MealCart(bills,shopIndex,Modifier.weight(1f),{ fields["shop"]=chains[it];error="" }) { go(1,it) }
                    }
                }
                if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    when(page) {
                        0,1 -> {
                            Button(::generate,enabled=valid && !busy) { Text(if(hasMenu)"Подобрать заново" else "Составить меню") }
                            if(page==0) OutlinedButton({go(1)}) { Text("Цены и запасы") }
                            else if (hasMenu) TextButton({go(2)},enabled=valid) { Text("К неделе") }
                        }
                        2 -> {
                            Button({go(3)},enabled= !excluded) { Text("К корзине") }
                            TextButton({persist(false)},enabled= !busy && !excluded) {Text("Сохранить")}
                            TextButton(::generate) { Text("Другой вариант") }
                        }
                        3 -> {
                            if(result.buying.isNotEmpty()) Button({persist(true)},enabled= !busy && !excluded) {
                                Text("В покупки · ${result.buying.size}")
                            }
                            TextButton({persist(false)},enabled= !busy && !excluded) { Text("Сохранить") }
                            if(excluded) TextButton(::generate) {Text("Пересобрать")}
                        }
                    }
                }
            }
        }
        cooking?.let { i ->
            val meal=meals[i]
            val mealDate=maxOf(today,start.plusDays(i/3L))
            val enough=meal.parts.all { (id,n) -> fields.stockFor(id,mealDate)>=people*n }
            AlertDialog({cooking=null},title={Text(meal.name)},text={
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text("Списать из запасов для ${people} чел. и сохранить меню?")
                    for((id,n) in meal.parts) {
                        val missing=n*people-fields.stockFor(id,mealDate)
                        Text(foods[id].name+" · "+n*people+" "+foods[id].unit+
                            if(missing>0) " · не хватает $missing" else "")
                    }
                    if(!enough) Text("Заполните запасы или скорректируйте остатки в ценах. Прошедшие сроки исключены.")
                }
            },confirmButton={TextButton({
                cooking=null
                save(snapshot(),list,emptyList(),i) {error=it}
            },enabled=enough && !busy && i !in done) {Text("Списать и сохранить")}},
                dismissButton={TextButton({cooking=null}) {Text("Отмена")}})
        }
        if(removing) AlertDialog({removing=false},title={Text("Удалить все планы и запасы?")},
            text={Text("Все недели и свои цены для всех сетей будут удалены вместе с остатками. Покупки и расходы сохранятся.")},
            confirmButton={TextButton({removing=false;forget {error=it}},enabled= !busy) {Text("Удалить")}},
            dismissButton={TextButton({removing=false}) {Text("Отмена")}})
        if(confirm) AlertDialog({confirm=false},title={Text("Закрыть без сохранения?")},
            text={Text("Изменения меню, цен и запасов будут потеряны.")},
            confirmButton={ TextButton(close) {Text("Закрыть")} },
            dismissButton={TextButton({confirm=false}) {Text("Вернуться")}})
    }
}

@Composable
private fun MealDays(meals:List<Dish>,people:Int,start:LocalDate,prices:List<ProductChoice>,stock:List<Int>,
                     rawStock:List<Int>,until:List<Int>,current:MealBill,amounts:IntArray,
                     cooked:Map<Int,Map<String,String>>,cook:(Int)->Unit,modifier:Modifier,
                     replace:(Int,Dish)->Unit) {
    var swap by remember { mutableStateOf<Int?>(null) }
    LazyColumn(modifier,verticalArrangement=Arrangement.spacedBy(10.dp)) {
        item { Text("Нажмите на блюдо, чтобы посмотреть рецепт или заменить его.",style=MaterialTheme.typography.bodySmall) }
        items(7) { day ->
            val d=start.plusDays(day.toLong())
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(d.format(dayLabel),style=MaterialTheme.typography.titleMedium)
                    repeat(3) { j ->
                        val index=day*3+j
                        val meal=meals[index]
                        var details by remember(meal) { mutableStateOf(false) }
                        val already=index in cooked
                        val portions=cooked[index]?.get("people")?.toInt() ?: people
                        val excluded= !already && meal.parts.keys.any { prices[it].banned || prices[it].excluded && amounts[it] > stock[it] }
                        Text((if(already)"Готово ✓  " else "")+mealLabels[j]+" · "+meal.name,
                            Modifier.fillMaxWidth().clickable { details= !details }.padding(vertical=11.dp),
                            color=if(excluded) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        if(details) Text(meal.parts.entries.joinToString(", ") { (i,n) ->
                            foods[i].name+" "+n*portions+" "+foods[i].unit
                        }+"\n"+meal.steps)
                        if(!already && (details || excluded)) {
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                TextButton({swap=index}) { Text("Заменить блюдо") }
                                if(meal.parts.keys.none { prices[it].banned }) TextButton({cook(index)}) { Text("Приготовлено") }
                            }
                        }
                    }
                }
            }
        }
    }
    swap?.let { i ->
        val variants = remember(i, meals, prices, people, rawStock, until, cooked) {
            alternatives(i, meals, prices, people, rawStock, until, cooked.keys)
        }
        AlertDialog({swap=null},title={Text("Вместо «${meals[i].name}»")},text={
            LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                item {
                    Text("Сумма за всю неделю с учётом запасов и упаковок.", style=MaterialTheme.typography.bodySmall)
                    if(variants.isEmpty()) Text("Нет других блюд с доступными продуктами")
                }
                items(variants, key={it.first.name}) { (dish, after) ->
                    OutlinedCard(onClick={ replace(i,dish);swap=null }, modifier=Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(dish.name,style=MaterialTheme.typography.titleSmall)
                            Text(after.comparison(current), style=MaterialTheme.typography.bodyMedium,
                                color=MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        },confirmButton={TextButton({swap=null}) {Text("Отмена")}})
    }
}

@Composable
private fun MealCart(bills:List<MealBill>,shop:Int,modifier:Modifier,select:(Int)->Unit,edit:(Int)->Unit) {
    val result=bills[shop]
    LazyColumn(modifier,verticalArrangement=Arrangement.spacedBy(8.dp)) {
        item {
            Text("Одна неделя в трёх сетях",style=MaterialTheme.typography.titleMedium)
            Text("Сравните суммы для тех же блюд и запасов. Весовые товары считаем по нужному весу, фасованные — целыми пачками.",
                style=MaterialTheme.typography.bodySmall)
            bills.forEachIndexed { index,b ->
                Row(Modifier.fillMaxWidth().clickable { select(index) },verticalAlignment=Alignment.CenterVertically) {
                    RadioButton(shop==index,{select(index)})
                    Text(chains[index],Modifier.weight(1f))
                    Text(when {
                        b.unavailable -> "Есть исключения"
                        b.missing>0 -> "от ${rub(b.total)} · нет цен: ${b.missing}"
                        else -> "≈ ${rub(b.total)}"
                    },style=MaterialTheme.typography.bodyMedium)
                }
            }
            Text(if(result.buying.isEmpty()) "Все продукты есть дома" else "Купить · ${result.buying.size}",
                style=MaterialTheme.typography.titleMedium)
        }
        items(result.buying.sortedBy { it.cost!=null }) { line ->
            val f=foods[line.index]
            Card(onClick={edit(line.index)},modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(f.name+" · "+(line.cost?.let(::rub) ?: if(line.excluded)"Исключено" else "Уточнить цену"),
                        style=MaterialTheme.typography.titleMedium)
                    Text(line.offer.title+" · "+line.quantity)
                    Text("Нужно ${line.required} ${line.unit} · дома ${line.stock}"+
                        (if(line.surplus>0) " · останется ${line.surplus} ${line.unit}" else ""),style=MaterialTheme.typography.bodySmall)
                }
            }
        }
        val pantry=result.lines.filter { it.need==0 }
        if (pantry.isNotEmpty()) item { Text("Уже есть дома",style=MaterialTheme.typography.titleMedium) }
        items(pantry) { line ->
            TextButton({ edit(line.index) }) { Text(foods[line.index].name+" · ${line.required} ${line.unit}") }
        }
    }
}
