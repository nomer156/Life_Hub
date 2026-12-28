package dev.lifehub.areas

import dev.lifehub.storage.Entry
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** The user supplies an actual balance. Facts already included at setup must not be subtracted again. */
internal data class PaydayPlan(
    val since: LocalDate, val payday: LocalDate, val balance: Long, val recordedAt: Long,
    val reserve: Long, val shopping: String?,
) {
    fun values() = buildMap {
        put("since",since.toString())
        put("payday",payday.toString())
        put("balance",balance.toString())
        put("recordedAt",recordedAt.toString())
        put("reserve",reserve.toString())
        shopping?.let { put("shopping",it) }
    }
    companion object {
        fun read(data: Map<String,String>): PaydayPlan {
            val result=PaydayPlan(
                LocalDate.parse(data.getValue("since")),LocalDate.parse(data.getValue("payday")),
                data.getValue("balance").toLong(), data.getValue("recordedAt").toLong(),
                data.getValue("reserve").toLong(), data["shopping"]
            )
            with(result) {
                require(since.year in 1900..9998 && ChronoUnit.DAYS.between(since,payday) in 1..366)
                require(balance in 0..999_999_999_999 && reserve in 0..999_999_999_999)
                require(recordedAt > 0)
                require(shopping == null || shopping.length<=40)
                require(data == values())
            }
            return result
        }
    }
}

internal fun ledgerTotal(facts:List<AreaFact>, from:LocalDate, until:LocalDate, recordedAt:Long):Long {
    val days=from.toEpochDay()..until.toEpochDay()
    return facts.asSequence().filter { !it.deleted && it.created > recordedAt && it.onDay in days }.sumOf {
        val value=it.amount ?: 0L
        if(it.preset==Tool.INCOME.name) value else -value
    }
}

internal data class Obligation(val title:String,val first:LocalDate,val count:Long,val amount:Long)

internal data class PaydaySummary(
    val cash:Long,val obligations:List<Obligation>,val cart:Long,val unknown:Int,val reserve:Long,val days:Long
) {
    val bills=obligations.fold(0L) { total,item -> (total+item.amount).coerceAtMost(Long.MAX_VALUE/2) }
    val free=cash-bills-cart-reserve
    val perDay=if (days>0) free.coerceAtLeast(0L)/days else 0L
}

/** Include unpaid arrears and all instalments strictly before payday, anchored to the original day. */
internal fun MoneyPlan.obligation(until:LocalDate,paid:Set<Long>):Obligation? {
    val first=LocalDate.ofEpochDay(anchor)
    if(!active || budget || first>=until) return null
    val span=ChronoUnit.MONTHS.between(first.withDayOfMonth(1),until.withDayOfMonth(1))
    var last=span/interval
    if(first.plusMonths(last*interval)>=until) last--
    if(last<0) return null
    val settled=paid.mapNotNull { day ->
        val date=LocalDate.ofEpochDay(day)
        val n=ChronoUnit.MONTHS.between(first.withDayOfMonth(1),date.withDayOfMonth(1))/interval
        n.takeIf { it in 0..last && first.plusMonths(it*interval)==date }
    }.toSet()
    val count=last+1-settled.size
    if(count==0L) return null
    var next=0L
    while(next in settled) next++
    return Obligation(title,first.plusMonths(next*interval),count,Math.multiplyExact(amount,count))
}

internal fun PaydayPlan.summary(today:LocalDate, plans:List<MoneyPlan>, facts:List<AreaFact>, items:List<Entry>):PaydaySummary {
    val cash=balance+ledgerTotal(facts,since,today,recordedAt)
    val payments=facts.filter { !it.deleted && it.planId!=null }.groupBy { it.planId }
    val obligations=plans.mapNotNull { plan ->
        plan.obligation(payday,payments[plan.id].orEmpty().mapNotNull { it.occurrence }.toSet())
    }.sortedBy { it.first }
    val receipts=facts.asSequence().filter { !it.deleted && it.preset==Tool.EXPENSE.name }.map { it.id }.toSet()
    val remaining=if (shopping==null) emptyList() else items.filter {
        it.kind=="SHOPPING" && it.shoppingList==shopping && it.expenseId !in receipts
    }
    return PaydaySummary(cash,obligations,remaining.sumOf { it.estimate ?: 0L },remaining.count { it.estimate==null },
        reserve,ChronoUnit.DAYS.between(today,payday))
}
