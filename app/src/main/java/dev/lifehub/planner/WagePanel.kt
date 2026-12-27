package dev.lifehub.planner

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lifehub.areas.*
import dev.lifehub.storage.LifeDatabase
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.*

private val wageMonth=DateTimeFormatter.ofPattern("LLLL yyyy",Locale.forLanguageTag("ru"))

@Composable
internal fun WagePanel(db:LifeDatabase,calendar:ShiftCalendar,month:YearMonth,now:ZonedDateTime) {
    val dao=db.planning()
    val saved by remember(dao) {dao.observe("rate")}.collectAsStateWithLifecycle(null)
    val rate=remember(saved) { saved?.let { PayRate.read(it.values()) } }
    val summary=remember(rate,calendar,month,now.toLocalDate(),now.hour,now.minute) { rate?.let { calendar.forecast(month,now,it) } }
    val title=month.format(wageMonth)
    val advance="wage:$month:advance"
    val salary="wage:$month:salary"
    fun paymentTitle(id:String) = if(id==advance) "Аванс" else "Зарплата"
    val loaded=key(db,month) {
        remember(db,month) {db.areas().wages(advance,salary)}.collectAsStateWithLifecycle(null).value
    }
    val facts=loaded.orEmpty()
    var editing by remember { mutableStateOf(false) }
    var payment by remember(month) { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope=rememberCoroutineScope()
    fun persist(block:suspend ()->Unit) {
        if(busy) return
        busy=true
        error=""
        scope.launch {
            try { block(); editing=false;payment=null;expanded=true }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) { error="Не удалось сохранить. Проверьте сумму и повторите." }
            finally { busy=false }
        }
    }
    fun setup() {error="";editing=true}
    if(editing) RateDialog(rate,busy,error,{ editing=false }) { next ->
        persist { if(next==null) dao.remove("rate") else dao.save("rate",next.values()) }
    }
    payment?.let { label ->
        var amount by remember(label) { mutableStateOf("") }
        val value=decimal(amount,2)
        AlertDialog({ if(!busy) payment=null },title={Text(paymentTitle(label)+" · "+title)},text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Введите полученную сумму. Доход будет записан за сегодня в финансах один раз.")
                PayInput("Зачислено, ₽",amount,true){amount=it}
                if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
            }
        },confirmButton={TextButton({
            persist {
                val income=AreaFact(assetId=null,preset=Tool.INCOME.name,title=paymentTitle(label)+" · "+title,
                    onDay=LocalDate.now().toEpochDay(),amount=requireNotNull(value),track=label,category="Зарплата")
                check(db.areas().postWage(income))
            }
        },enabled= !busy && (value ?: 0L)>0L) {Text("Записать доход")}},
            dismissButton={TextButton({payment=null},enabled= !busy) {Text("Отмена")}})
    }
    if(rate==null || summary==null) {
        TextButton(::setup) { Text("Рассчитать заработок →") }
        return
    }
    val reliable=summary.missing==0 && summary.invalidBreaks==0
    val hasSum=rate.kind!=RateKind.HOUR || reliable
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text("Прогноз · $title",style=MaterialTheme.typography.titleSmall)
            if(hasSum) Text(rub(summary.gross),style=MaterialTheme.typography.headlineSmall)
            if(summary.unknownCarry && rate.kind!=RateKind.SHIFT) Text("У последней смены прошлого месяца нет времени. Возможное продолжение после полуночи не учтено.",style=MaterialTheme.typography.bodySmall)
            if(summary.missing>0) Text("Нет интервала у ${summary.missing} смен. Откройте «График → Время смен».",
                style=MaterialTheme.typography.bodySmall)
            if(summary.invalidBreaks>0) Text("Перерыв не помещается в ${summary.invalidBreaks} смен. Исправьте время в ставке.")
            if(expanded) {
                Text(rate.kind.label+" · "+rub(rate.rate))
                if(hasSum && rate.kind!=RateKind.MONTH && month==YearMonth.from(now)) {
                    Text("По графику к этому моменту · ${rub(summary.elapsed)}")
                }
                if(reliable) {
                    Text("Рабочее время · ${minutesLabel(summary.paid)}")
                    if(rate.norm>0) {
                        val delta=summary.paid-rate.norm*60
                        Text(when {
                            delta==0 -> "Ровно по заданной норме"
                            delta>0 -> "Выше нормы на "+minutesLabel(delta)
                            else -> "Ниже нормы на "+minutesLabel(-delta)
                        })
                    }
                    if(rate.kind==RateKind.HOUR) {
                        Text("Из них ночью · ${minutesLabel(summary.nights)} · +${rate.night}%")
                        Text("В праздники · ${minutesLabel(summary.holidays)} · +${rate.holiday}%")
                    }
                }
                if(hasSum && summary.travel>0) Text("После дороги · "+rub(summary.net))
                if(hasSum) summary.hourly?.let { Text("За час с дорогой и перерывами · ${rub(it)}") }
                Text("По текущему графику и ставке, без налогов. Деньги в бюджет попадут только при записи выплаты.",
                    style=MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                if(loaded!=null) {
                val paid=facts.sumOf { it.amount ?: 0L }
                Text("Получено за этот месяц · ${rub(paid)}")
                if(hasSum && facts.isNotEmpty()) {
                    val difference=summary.gross-paid
                    Text(if (difference>=0) "До прогноза · "+rub(difference) else "Выше прогноза на "+rub(abs(difference)))
                }
                for(label in listOf(advance,salary)) {
                    val fact=facts.find {it.track==label}
                    if(fact!=null) Text(paymentTitle(label)+" · "+rub(fact.amount ?: 0L)+" · "+
                            LocalDate.ofEpochDay(fact.onDay).format(dayFormat))
                    else if(month<=YearMonth.from(now)) TextButton({ error="";payment=label }) {
                        Text(if(label==advance)"Внести аванс" else "Внести зарплату")
                    }
                }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton({expanded= !expanded}) { Text(if(expanded)"Свернуть" else "Расчёт и выплаты") }
                TextButton(::setup) { Text("Ставка") }
            }
        }
    }
}

@Composable
private fun PayInput(label:String,value:String,money:Boolean=false,change:(String)->Unit) {
    OutlinedTextField(value,{ s ->
        if(if(money) s.matches(Regex("[0-9]{0,10}([.,][0-9]{0,2})?")) else s.length<=4 && s.all { it in '0'..'9' }) change(s)
    },Modifier.fillMaxWidth(),singleLine=true,label={Text(label)},
        keyboardOptions=KeyboardOptions(keyboardType=if(money) KeyboardType.Decimal else KeyboardType.Number))
}

@Composable
private fun RateDialog(rate:PayRate?,busy:Boolean,error:String,close:()->Unit,save:(PayRate?)->Unit) {
    fun Int?.field()=this?.takeIf { it>0 }?.toString().orEmpty()
    fun String.amount()=toIntOrNull() ?: 0
    var kind by remember { mutableStateOf(rate?.kind ?: RateKind.HOUR) }
    var value by remember { mutableStateOf(rate?.let { formatValue(it.rate,2) }.orEmpty()) }
    var night by remember { mutableStateOf(rate?.night.field()) }
    var holiday by remember { mutableStateOf(rate?.holiday.field()) }
    var norm by remember { mutableStateOf(rate?.norm.field()) }
    var rest by remember { mutableStateOf(rate?.breakLength.field()) }
    var after by remember { mutableStateOf(rate?.breakAt.field()) }
    var travel by remember { mutableStateOf(rate?.travelMinutes.field()) }
    var cost by remember { mutableStateOf(rate?.travelCost?.takeIf { it>0 }?.let { formatValue(it,2) }.orEmpty()) }
    var deleting by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(rate!=null) }
    val raw=decimal(value,2) ?: 0
    val fee=decimal(cost.ifBlank { "0" },2) ?: -1
    val validation=when {
        raw !in 1..99_999_999L -> "Укажите ставку до 999 999,99 ₽"
        norm.amount()>744 -> "Норма до 744 часов"
        kind==RateKind.HOUR && maxOf(night.amount(),holiday.amount())>500 -> "Укажите доплаты до 500%"
        rest.amount()>720 || (rest.amount()>0 && (after.isBlank() || after.amount()+rest.amount()>1440)) ->
            "Уточните начало и длительность перерыва в пределах суток"
        travel.amount()>1440 || fee !in 0..9_999_999L -> "Проверьте время и расходы на дорогу"
        else -> null
    }
    AlertDialog({ if(!busy)close() },title={Text(if(deleting)"Убрать прогноз?" else "Условия работы")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
            if(deleting) Text("Записанные выплаты останутся в финансах.")
            else {
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    RateKind.entries.forEach { option ->
                        FilterChip(kind==option,{if(kind!=option){kind=option;value=""}},{Text(option.label)})
                    }
                }
                PayInput(kind.label+", ₽",value,true){value=it}
                Text("Ставка общая для расчётов всех месяцев. Подтверждённые доходы не меняются.",style=MaterialTheme.typography.bodySmall)
                TextButton({more= !more}) { Text(if(more)"Скрыть детали" else "Доплаты, перерыв и дорога") }
                if(more) {
                    PayInput("Норма часов за месяц",norm){norm=it}
                    if(kind==RateKind.HOUR) {
                        PayInput("Ночью, 22–06, +%",night){night=it}
                        PayInput("В праздник, +%",holiday){holiday=it}
                        Text("Доплаты складываются. Праздники по федеральному календарю без перенесённых выходных. Сверхурочные отдельно не начисляются.",style=MaterialTheme.typography.bodySmall)
                    }
                    PayInput("Перерыв без оплаты, мин",rest){rest=it}
                    if(rest.amount()>0) PayInput("Через сколько минут от начала",after){after=it}
                    PayInput("Дорога туда и обратно, мин",travel){travel=it}
                    PayInput("Проезд за смену, ₽",cost,true){cost=it}
                }
                if(validation!=null && value.isNotEmpty()) Text(validation,color=MaterialTheme.colorScheme.error)
                if(rate!=null) TextButton({deleting=true}) { Text("Убрать прогноз…") }
            }
        }
    },confirmButton={TextButton({
        if(deleting) save(null)
        else save(PayRate(kind,raw,if(rest.amount()>0)after.amount() else 0,rest.amount(),
            if(kind==RateKind.HOUR)night.amount() else 0,if(kind==RateKind.HOUR)holiday.amount() else 0,
            travel.amount(),fee,norm.amount()))
    },enabled= !busy && (deleting || validation==null)) {Text(if(deleting)"Убрать" else "Сохранить")}},
        dismissButton={TextButton({if(deleting) deleting=false else close()},enabled= !busy) {Text("Отмена")}})
}
