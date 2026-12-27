package dev.lifehub.areas

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lifehub.storage.Entry
import dev.lifehub.storage.LifeDatabase
import kotlinx.coroutines.*
import java.time.LocalDate

@Composable
internal fun PaydayPanel(database:LifeDatabase,plans:List<MoneyPlan>,facts:List<AreaFact>) {
    val dao=database.planning()
    val row by remember(dao) { dao.observe("payday") }.collectAsStateWithLifecycle(null)
    val products by remember(database) { database.entries().observeAll() }.collectAsStateWithLifecycle(null)
    val items=products ?: return
    val plan=remember(row) { row?.let { PaydayPlan.read(it.values()) } }
    val today by produceState(LocalDate.now()) {
        while(true) { delay(30000); value=LocalDate.now() }
    }
    val result=remember(plan,today,plans,facts,items) { plan?.summary(today,plans,facts,items) }
    var editing by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope=rememberCoroutineScope()
    fun update(next:PaydayPlan?) {
        if(busy) return
        busy=true
        scope.launch {
            try {
                if(next==null) dao.remove("payday") else dao.save("payday",next.values())
                editing=false
                expanded=true
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { error="Не удалось записать план. Повторите ещё раз." }
            finally { busy=false }
        }
    }
    if(editing) PaydayForm(plan,result,items,facts,today,error,busy,{editing=false},::update)
    fun configure() { error="";editing=true }
    if(plan==null || result==null) {
        OutlinedCard(onClick=::configure,modifier=Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text("До зарплаты",style=MaterialTheme.typography.titleMedium)
                Text("Рассчитать сумму на день с учётом платежей, резерва и покупок →")
            }
        }
        return
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text("До зарплаты · ${plan.payday.format(dayFormat)}",style=MaterialTheme.typography.titleMedium)
            if(result.days<=0) Text("Срок плана прошёл. Сверьте остаток и укажите следующую дату.")
            else {
                val partial=result.unknown>0
                Text(when {
                    result.free<0 -> "Не хватает "+(if(partial)"минимум " else "")+rub(-result.free)
                    else -> (if(partial)"До " else "")+rub(result.perDay)+" в день"
                },style=MaterialTheme.typography.headlineSmall,color=if(result.free<0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                Text("Дней с сегодняшнего · ${result.days}   Остаток · ${rub(result.cash)}")
                if(partial) Text("Без цены в списке: ${result.unknown}. Это неполный расчёт.")
                if(expanded) {
                    HorizontalDivider()
                    Text("После сверки ${plan.since.format(dayFormat)} · ${rub(result.cash-plan.balance)}")
                    Text("Регулярные платежи · ${rub(result.bills)}")
                    result.obligations.forEach { due ->
                        Text(due.first.format(dayFormat)+" · "+due.title+(if(due.count>1)" × ${due.count}" else "")+" · "+rub(due.amount),
                            style=MaterialTheme.typography.bodySmall)
                    }
                    if(plan.shopping!=null) Text("Покупки «${plan.shopping.ifBlank { "Основной" }}» · ${rub(result.cart)}")
                    Text("Неприкосновенный остаток · ${rub(plan.reserve)}")
                    Text("Свободно · ${rub(result.free)}")
                    var price by remember(plan) { mutableStateOf("") }
                    CashField("Если купить ещё на, ₽",price) { price=it }
                    val amount=decimal(price,2)
                    if(amount!=null && amount>0) {
                        val left=result.free-amount
                        Text(if(left<0) "Не хватит ${rub(-left)}" else "Останется ${rub(left)} · ${rub(left/result.days)} в день")
                        Text("Только расчёт. Расход не добавлен.",style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                if(result.days>0) TextButton({expanded= !expanded}) { Text(if(expanded)"Свернуть" else "Как посчитано") }
                TextButton(::configure) { Text("Сверить остаток") }
            }
        }
    }
}

@Composable
private fun CashField(title:String,value:String,change:(String)->Unit) {
    OutlinedTextField(value,{if(it.matches(Regex("[0-9]{0,10}([.,][0-9]{0,2})?"))) change(it)},
        Modifier.fillMaxWidth(),singleLine=true,label={Text(title)},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
}

@Composable
private fun PaydayForm(plan:PaydayPlan?,result:PaydaySummary?,items:List<Entry>,facts:List<AreaFact>,
                       today:LocalDate,error:String,busy:Boolean,close:()->Unit,save:(PaydayPlan?)->Unit) {
    val pending=remember(items,facts) {
        val receipts=facts.filter { !it.deleted && it.preset==Tool.EXPENSE.name }.mapTo(hashSetOf()) { it.id }
        items.filter { it.kind=="SHOPPING" && it.expenseId !in receipts }
    }
    val options=(listOfNotNull(plan?.shopping)+pending.map { it.shoppingList }).distinct()
    var date by remember { mutableStateOf(plan?.payday?.takeIf { it>today }?.format(dayFormat).orEmpty()) }
    var amount by remember { mutableStateOf(result?.cash?.takeIf { it>=0 }?.let { formatValue(it,2) }.orEmpty()) }
    var reserve by remember { mutableStateOf(plan?.reserve?.let { formatValue(it,2) }.orEmpty()) }
    var chosen by remember { mutableStateOf(plan?.shopping) }
    var removing by remember { mutableStateOf(false) }
    val pay=runCatching { LocalDate.parse(date,dayFormat) }.getOrNull()
    val cash=decimal(amount,2)
    val hold=decimal(reserve.ifBlank { "0" },2)
    val unchecked=pending.any { it.completed && it.shoppingList == chosen }
    val valid= !unchecked && pay!=null && pay>today && pay<=today.plusDays(366) && cash!=null && hold!=null
    AlertDialog({if(!busy)close()},title={Text(if(removing)"Удалить план?" else "До зарплаты")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if(error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
            if(removing) Text("Расходы, платежи и списки покупок сохранятся.")
            else {
                CashField("Денег сейчас, ₽",amount) { amount=it }
                CashField("Не тратить, ₽",reserve) { reserve=it }
                OutlinedTextField(date,{date=it.take(10)},label={Text("Зарплата · дд.мм.гггг")},singleLine=true,
                    isError=date.isNotBlank() && (pay==null || pay<=today || pay>today.plusDays(366)))
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    listOf(7L,14L,15L,30L).forEach { n ->
                        AssistChip({date=today.plusDays(n).format(dayFormat)},{Text("+$n дн.")})
                    }
                }
                if(options.isNotEmpty()) {
                    Text("Отложить на список")
                    Column {
                        FilterChip(chosen==null,{chosen=null},{Text("Без списка")})
                        options.forEach { name ->
                            FilterChip(chosen==name,{chosen=name},{Text(name.ifBlank { "Основной" })})
                        }
                    }
                }
                if(unchecked) Text("В выбранном списке есть купленные товары без чека. Сначала внесите чек или выберите «Без списка», чтобы не вычесть покупку дважды.",color=MaterialTheme.colorScheme.error)
                Text("Укажите фактический остаток на сегодня. Учтём новые операции с сегодняшней даты, просроченные и ближайшие регулярные платежи до дня зарплаты. Подтверждённый чек заменит оценку купленных товаров. День выплаты не включён.",
                    style=MaterialTheme.typography.bodySmall)
                if(plan!=null) TextButton({removing=true}) { Text("Удалить план…") }
            }
        }
    },confirmButton={TextButton({
        if(removing) save(null) else save(PaydayPlan(today,requireNotNull(pay),requireNotNull(cash),
            System.currentTimeMillis(),requireNotNull(hold),chosen))
    },enabled=(removing || valid) && !busy) { Text(if(removing)"Удалить" else "Сохранить") }},
      dismissButton={TextButton({if(removing) removing=false else close()},enabled= !busy) {Text("Отмена")}})
}
