package dev.lifehub

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.lifehub.areas.dayFormat
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal class PantrySession {
    var original by mutableStateOf<Map<String,String>?>(null)
    val fields=mutableStateMapOf<String,String>()
    var ideas by mutableStateOf(false)
    var editing by mutableStateOf<Int?>(null)
    var quantity by mutableStateOf("")
    var date by mutableStateOf("")
    fun edit(i:Int) {
        editing=i
        quantity=fields["stock$i"].orEmpty()
        date=fields["expiry$i"]?.let { LocalDate.parse(it).format(dayFormat) }.orEmpty()
    }
    fun set(i:Int,count:Int,expires:LocalDate?) {
        if(count>0) fields["stock$i"]=count.toString() else fields.remove("stock$i")
        if(count>0 && expires!=null) fields["expiry$i"]=expires.toString() else fields.remove("expiry$i")
        editing=null
    }
}

@Composable
internal fun PantryButton(model:HubModel,busy:Boolean,choose:(String?)->Unit) {
    var session by model.pantrySession
    AssistChip({session=PantrySession()}, {Text("Запасы")})
    val s=session ?: return
    LaunchedEffect(s) {
        if(s.original==null) try {
            val original=requireNotNull(model.db).planning().readPantry()
            s.fields.putAll(original)
            s.original=original
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) {session=null;model.say("Не удалось открыть запасы")}
    }
    val original=s.original ?: return
    val today by produceState(LocalDate.now()) { while(true) { delay(30000); value=LocalDate.now() } }
    val expiring = foods.indices.count { i ->
        val expiry = s.fields["expiry$i"]?.let(LocalDate::parse)
        expiry != null && expiry >= today && expiry <= today.plusDays(3)
    }
    if (s.ideas) {
        RecipeWindow(model, s, today, busy, { s.ideas=false }) { list ->
            session = null
            if (list != null) choose(list)
        }
        return
    }
    var confirm by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    fun exit() { if(!busy) { if(s.fields.toMap()==original) session=null else confirm=true } }
    Dialog(::exit,DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize()) {
            var search by remember {mutableStateOf("")}
            var only by remember {mutableStateOf(original.isNotEmpty())}
            val list=foods.indices.filter {
                (!only || s.fields.containsKey("stock$it")) && foods[it].name.contains(search.trim(),true)
            }.sortedWith(compareBy({s.fields["expiry$it"] ?: "z"},{foods[it].name}))
            Column(Modifier.safeDrawingPadding().imePadding().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    Text("Запасы дома",style=MaterialTheme.typography.headlineSmall)
                    TextButton(::exit,enabled= !busy){ Text("Закрыть") }
                }
                FilledTonalButton({ s.ideas = true }, Modifier.fillMaxWidth(), enabled = !busy) {
                    Text("Что приготовить")
                }
                Text(if (expiring > 0) "Срок истекает в ближайшие 3 дня · $expiring" else "Один остаток и ближайший срок для каждого продукта.", style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(search,{search=it.take(60)},Modifier.fillMaxWidth(),singleLine=true,label={Text("Найти продукт")})
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    FilterChip(only,{only=true},{Text("Есть дома")})
                    FilterChip(!only,{only=false},{Text("Все продукты")})
                }
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    if(list.isEmpty()) item { Text("Нет продуктов по этому фильтру. Откройте «Все продукты» или измените поиск.") }
                    items(list,key={it}) { i ->
                        val f=foods[i]
                        val date=s.fields["expiry$i"]?.let(LocalDate::parse)
                        OutlinedCard(onClick={s.edit(i)},modifier=Modifier.fillMaxWidth(),enabled= !busy) {
                            Column(Modifier.padding(12.dp)) {
                                Row(horizontalArrangement=Arrangement.SpaceBetween,modifier=Modifier.fillMaxWidth()) {
                                    Text(f.name,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                                    Text(s.fields["stock$i"]?.let { "$it ${f.unit}" } ?: "+")
                                }
                                if(date!=null) Text(when {
                                    date<today -> "Срок прошёл · ${date.format(dayFormat)}"
                                    date==today -> "Срок сегодня"
                                    date==today.plusDays(1) -> "Срок завтра"
                                    else -> "До ${date.format(dayFormat)}"
                                },color=if(date<=today.plusDays(1)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
                if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
                Button({model.saveStock(original,s.fields.toMap(),{ error=it }){session=null}},
                    Modifier.fillMaxWidth(),enabled= !busy && s.fields.toMap()!=original) { Text("Сохранить запасы") }
            }
        }
        if(confirm) AlertDialog({confirm=false},title={Text("Выйти без сохранения?")},
            confirmButton={TextButton({session=null}){Text("Выйти")}},dismissButton={TextButton({confirm=false}){Text("Вернуться")}})
        s.editing?.let { i ->
            val count=s.quantity.toIntOrNull() ?: 0
            val date=runCatching { LocalDate.parse(s.date,dayFormat) }.getOrNull()
            val valid=s.date.isBlank() || date!=null && date.year in 1900..9999
            AlertDialog({s.editing=null},title={Text(foods[i].name)},text={
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    MealNumber("Количество, ${foods[i].unit}",s.quantity,Modifier.fillMaxWidth(),6){s.quantity=it}
                    OutlinedTextField(s.date,{s.date=it.take(10)},label={Text("Срок · дд.мм.гггг")},singleLine=true,isError= !valid)
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        for(n in listOf(0L,1L,3L,7L)) TextButton({s.date=today.plusDays(n).format(dayFormat)}) {
                            Text(if(n==0L)"Сегодня" else "+$n дн.")
                        }
                    }
                    if(s.fields.containsKey("stock$i")) TextButton({s.set(i,0,null)}){Text("Убрать из запасов")}
                }
            },confirmButton={TextButton({s.set(i,count,date)},enabled=valid && count>0){Text("Применить")}},
                dismissButton={TextButton({s.editing=null}){Text("Отмена")}})
        }
    }
}
