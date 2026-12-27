package dev.lifehub

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.lifehub.areas.*

@Composable
internal fun MealNumber(label:String,value:String,modifier:Modifier,length:Int,money:Boolean=false,change:(String)->Unit) {
    OutlinedTextField(value,{ s ->
        if (s.length <= length && (if(money) s.matches(Regex("[0-9]{0,7}([.,][0-9]{0,2})?")) else s.all { it in '0'..'9' })) change(s)
    },modifier,label={Text(label)},singleLine=true,
        keyboardOptions=KeyboardOptions(keyboardType=if(money) KeyboardType.Decimal else KeyboardType.Number))
}

@Composable
internal fun MealPrices(
    catalog:Catalog, prefix:String, fields:MutableMap<String,String>, choices:List<ProductChoice>,
    amounts:IntArray, focus:Int?, modifier:Modifier
) {
    var search by remember { mutableStateOf("") }
    var usedOnly by remember { mutableStateOf(amounts.any { it > 0 }) }
    var expanded by remember { mutableStateOf(focus) }
    val visible = foods.indices.filter { i ->
        (!usedOnly || amounts[i] > 0 || i == focus) && (foods[i].name.contains(search.trim(),true) ||
            catalog[i].orEmpty().any { it.title.contains(search.trim(),true) })
    }.sortedBy { i -> when { i==focus -> 0; choices[i].options.first().price == null -> 1; else -> 2 } }
    Column(modifier) {
        OutlinedTextField(search,{ search = it.take(80) },Modifier.fillMaxWidth(),singleLine=true,
            label={ Text("Продукт или марка · ${visible.size}") },
            trailingIcon={ if (search.isNotEmpty()) TextButton({ search="" }) { Text("Сброс") } })
        if (amounts.any { it>0 }) Row(verticalAlignment=Alignment.CenterVertically) {
            Checkbox(usedOnly,{usedOnly=it})
            Text("Только продукты меню")
        }
        LazyColumn(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            item {
                Text("Цена за упаковку или килограмм. Остатки дома общие для всех сетей. «Не едим» убирает ингредиент из всех блюд. «Нет в магазине» разрешает только запас дома.",
                    style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(vertical=6.dp))
            }
            if (visible.isEmpty()) item { Text("В этой выборке ничего нет. Попробуйте другое название.") }
            items(visible,key={it}) { i ->
                val key = "$prefix$i."
                val home = fields["stock$i"]?.toIntOrNull() ?: 0
                val q = choices[i].best((amounts[i]-home).coerceAtLeast(1))
                val f = foods[i]
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Row(Modifier.fillMaxWidth().clickable { expanded=if(expanded==i) null else i },
                            verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(f.name,style=MaterialTheme.typography.titleMedium)
                                Text(when {
                                    choices[i].banned -> "Не едим"
                                    choices[i].excluded -> "Нет в магазине"
                                    q.price == null -> "Цена неизвестна"
                                    else -> rub(q.price)+" / ${q.size} ${f.unit} · "+q.title
                                },style=MaterialTheme.typography.bodyMedium)
                                if (home>0) Text("Дома $home ${f.unit}",style=MaterialTheme.typography.bodySmall)
                            }
                            Text(if(expanded==i) "−" else "+",style=MaterialTheme.typography.titleLarge)
                        }
                        if (expanded==i) {
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Checkbox(choices[i].banned,{
                                    if(it) fields["ban$i"]="1" else fields.remove("ban$i")
                                })
                                Text("Не едим")
                            }
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Checkbox(choices[i].excluded,{
                                    if(it) fields[key+"off"]="1" else fields.remove(key+"off")
                                })
                                Text("Нет в магазине")
                            }
                            expiryNote(fields,i)
                            MealNumber("Есть дома, ${f.unit}",fields["stock$i"].orEmpty(),Modifier.fillMaxWidth(),6) {
                                if (it.isEmpty() || it.toIntOrNull()==0) {fields.remove("stock$i");fields.remove("expiry$i")} else fields["stock$i"]=it
                            }
                            if (!choices[i].excluded && !choices[i].banned) OfferEditor(f,key,fields,catalog[i].orEmpty(),q)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun expiryNote(fields:Map<String,String>,index:Int) {
    fields["expiry$index"]?.let {
        val date=java.time.LocalDate.parse(it)
        Text(if(date<java.time.LocalDate.now()) "Срок прошёл. Измените в запасах." else "Срок до "+date.format(dayFormat))
    }
}

@Composable
private fun OfferEditor(f:Food,key:String,fields:MutableMap<String,String>,offers:List<Offer>,q:Offer) {
    var show by remember { mutableStateOf<String?>(null) }
    fun reset() { listOf("pick","size","price","weight").forEach { fields.remove(key+it) } }
    if (offers.size>1) FilterChip(fields[key+"pick"]==null && fields[key+"price"]==null,{ reset() },
        { Text("Выгоднее одной фасовкой") })
    offers.forEach { option ->
        val selected = fields[key+"pick"] == option.code()
        Column(Modifier.fillMaxWidth().clickable {
            reset()
            fields[key+"pick"]=option.code()
        }.padding(vertical=8.dp)) {
            Text(option.title,style=MaterialTheme.typography.titleSmall,
                color=if(selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            Text(rub(requireNotNull(option.price))+" / ${option.size} ${f.unit}"+ if(selected) " · выбрано" else "")
            Text(option.region+" · "+option.date,style=MaterialTheme.typography.bodySmall)
            TextButton({ show=if(show==option.url) null else option.url }) { Text("Источник · "+android.net.Uri.parse(option.url).host) }
            if(show==option.url) SelectionContainer { Text(option.url,style=MaterialTheme.typography.bodySmall) }
            HorizontalDivider()
        }
    }
    var manual by remember { mutableStateOf(false) }
    TextButton({ manual=true }) { Text(if (fields[key+"price"]!=null) "Изменить свою цену" else "Указать свою цену") }
    if (fields[key+"price"]!=null) TextButton({ reset() }) { Text("Вернуть каталог") }
    if (manual) {
        var size by remember { mutableStateOf(q.size.toString()) }
        var price by remember { mutableStateOf(q.price?.let { formatValue(it,2) }.orEmpty()) }
        var weight by remember { mutableStateOf(q.weighted) }
        val value = decimal(price,2)
        AlertDialog({manual=false},title={Text(f.name)},text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if(f.unit=="г") Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(weight,{ weight=it }); Text("На вес, цена за кг")
                }
                if (!weight) MealNumber("Упаковка, ${f.unit}",size,Modifier.fillMaxWidth(),5){size=it}
                MealNumber("Цена, ₽",price,Modifier.fillMaxWidth(),8,true){price=it}
                Text("Пустая цена будет отмечена как неизвестная.",style=MaterialTheme.typography.bodySmall)
            }
        },confirmButton={TextButton({
            reset()
            if(weight) fields[key+"weight"]="1"
            fields[key+"size"]=if(weight) "1000" else size
            fields[key+"price"]=price
            manual=false
        },enabled=(weight || (size.toIntOrNull() ?: 0)>0) && (price.isEmpty() || (value ?: 0) in 1..9_999_999L)) { Text("Применить") }},
            dismissButton={TextButton({manual=false}) { Text("Отмена") }})
    }
}
