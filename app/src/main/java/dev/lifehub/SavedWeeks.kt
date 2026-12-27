package dev.lifehub

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lifehub.storage.PlannerStateDao
import kotlinx.coroutines.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal fun validateSavedWeek(name:String,fields:Map<String,String>) {
    val date=LocalDate.parse(name.removePrefix("week/"))
    require(name=="week/$date" && date.year in 1900..9998 && fields.size==21)
    for (i in 0..20) require(mealChoices(i).any { it.name==fields.getValue("meal$i") })
}

@Composable
internal fun SavedWeeks(dao:PlannerStateDao,valid:Boolean,apply:(Map<String,String>)->Unit) {
    val weeks by remember(dao) { dao.weeks() }.collectAsStateWithLifecycle(emptyList())
    if(weeks.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val format=DateTimeFormatter.ofPattern("dd.MM.yyyy")
    fun date(key:String)=LocalDate.parse(key.removePrefix("week/")).format(format)
    fun act(block:suspend ()->Unit) {
        if(busy) return
        busy=true
        scope.launch {
            try { block();error="" }
            catch(e:CancellationException) {throw e}
            catch(_:Exception){error="Не удалось открыть или изменить неделю. Повторите ещё раз."}
            finally {busy=false}
        }
    }
    OutlinedButton({open=true},enabled=valid) {Text("Сохранённые недели · ${weeks.size}")}
    if(open) AlertDialog({if(!busy)open=false},title={Text("Взять блюда из недели")},text={
        Column {
            Text("Используем выбранные сейчас даты, магазин, порции и запасы. Изменения вступят в силу после сохранения.",style=MaterialTheme.typography.bodyMedium)
            if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
            LazyColumn(Modifier.heightIn(max=340.dp)) {
                items(weeks,key={it}) { key ->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                        TextButton({act {
                            val meals=requireNotNull(dao.read(key)).values()
                            apply(meals)
                            open=false
                        }},enabled= !busy) {Text("С "+date(key))}
                        TextButton({removing=key},enabled= !busy) {Text("Удалить")}
                    }
                }
            }
        }
    },confirmButton={TextButton({open=false},enabled= !busy){Text("Закрыть")}})
    removing?.let { key ->
        AlertDialog({removing=null},title={Text("Убрать неделю с "+date(key)+"?")},
            text={Text("Удалится только запись из истории. Открытый план и покупки сохранятся.")},
            confirmButton={TextButton({
                removing=null
                act { dao.remove(key);if(weeks.size<=1)open=false }
            }) {Text("Убрать")}},
            dismissButton={TextButton({removing=null}) {Text("Отмена")}})
    }
}
