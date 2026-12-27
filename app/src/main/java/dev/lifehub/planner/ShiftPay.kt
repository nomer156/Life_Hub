package dev.lifehub.planner

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import kotlin.math.max
import kotlin.math.min

internal enum class RateKind(val label:String) { HOUR("За час"), SHIFT("За смену"), MONTH("Оклад") }

internal data class PayRate(
    val kind:RateKind, val rate:Long, val breakAt:Int, val breakLength:Int, val night:Int,
    val holiday:Int, val travelMinutes:Int, val travelCost:Long,val norm:Int
) {
    fun values()=mapOf(
        "type" to kind.name, "rate" to rate.toString(), "pause" to breakAt.toString(),
        "length" to breakLength.toString(),"night" to night.toString(), "holiday" to holiday.toString(),
        "travel" to travelMinutes.toString(),"cost" to travelCost.toString(),"norm" to norm.toString()
    )
    companion object {
        fun read(data:Map<String,String>):PayRate {
            val value=PayRate(RateKind.valueOf(data.getValue("type")),data.getValue("rate").toLong(),
                data.getValue("pause").toInt(),data.getValue("length").toInt(),data.getValue("night").toInt(),
                data.getValue("holiday").toInt(),data.getValue("travel").toInt(),data.getValue("cost").toLong(),data.getValue("norm").toInt())
            with(value) {
                require(rate in 1..99_999_999L && travelCost in 0..9_999_999L)
                require(breakAt in 0..1439 && breakLength in 0..720 && breakAt+breakLength<=1440)
                require(night in 0..500 && holiday in 0..500 && travelMinutes in 0..1440)
                require(norm in 0..744)
                require(data==values())
            }
            return value
        }
    }
}

internal data class PaySummary(
    val shifts:Int,val paid:Int,val nights:Int,val holidays:Int,val gross:Long,val elapsed:Long,
    val travel:Long,val awayMinutes:Int,val missing:Int,val invalidBreaks:Int,val unknownCarry:Boolean
) {
    val net get()=gross-travel
    val hourly get()=if (awayMinutes>0 && missing==0) net*60/awayMinutes else null
}

// Minute-based local wall clock like the shift editor. Breaks use offsets from the start.
// Fixed pay is assigned to the start date. Hourly pay is split at midnight, including month boundaries.
internal fun ShiftCalendar.forecast(month:YearMonth,now:ZonedDateTime,rate:PayRate):PaySummary {
    val first=month.atDay(1)
    val today=now.toLocalDate()
    var shifts=0
    var completed=0
    var paid=0
    var nights=0
    var holidays=0
    var missing=0
    var invalid=0
    var present=0
    var unknownCarry=false
    var accrued=0L
    fun overlap(left:Int,right:Int,start:Int,end:Int)=max(0,min(right,end)-max(left,start))
    for (offset in -1 until month.lengthOfMonth()) {
        val date=first.plusDays(offset.toLong())
        val state=day(date)
        if (!state.working) continue
        val slot=state.window
        if(offset>=0) shifts++
        if(slot==null) {
            if(offset<0) unknownCarry=true
            if(offset>=0) {
                missing++
                if(date<today) completed++
            }
            continue
        }
        val start=slot.start.toSecondOfDay()/60
        val length=slot.beforeMidnight+slot.afterMidnight
        val end=start+length
        if(rate.kind==RateKind.SHIFT && offset>=0) present+=length
        val breakStart=start+rate.breakAt
        val breakEnd=breakStart+rate.breakLength
        val invalidPause=rate.breakLength>0 && (breakEnd>end || rate.breakLength>=length)
        if(offset>=0 && date.atStartOfDay().plusMinutes(end.toLong())<=now.toLocalDateTime()) completed++
        for(part in 0..1) {
            val local=date.plusDays(part.toLong())
            if(YearMonth.from(local)!=month) continue
            val base=part*1440
            val left=max(start,base)
            val right=min(end,base+1440)
            if(left>=right) continue
            if(invalidPause && (part==0 || offset<0)) invalid++
            val festive=russianHoliday(local)?.let { it!="Перенесённый выходной" }==true
            fun minutes(to:Int,from:Int=left,limit:Int=right):Int {
                val lo=max(left,from)
                val hi=minOf(right,to,limit)
                return max(0,hi-lo)-if(invalidPause) 0 else overlap(lo,hi,breakStart,breakEnd)
            }
            fun night(to:Int)=minutes(to,base,base+360)+minutes(to,base+1320,base+1440)
            val cut=when {
                local<today -> right
                local>today -> left
                else -> base+now.toLocalTime().toSecondOfDay()/60
            }
            if(rate.kind!=RateKind.SHIFT) present+=right-left
            paid+=minutes(right)
            nights+=night(right)
            if(festive) holidays+=minutes(right)
            accrued+=minutes(cut)*(100L+if(festive) rate.holiday else 0)+night(cut)*rate.night
        }
    }
    fun hourly(units:Long)=(rate.rate*units+3000L)/6000L
    val total=when(rate.kind) {
        RateKind.HOUR -> hourly(paid*100L+nights*rate.night+holidays*rate.holiday)
        RateKind.SHIFT -> rate.rate*shifts
        RateKind.MONTH -> rate.rate
    }
    val elapsed=when(rate.kind) {
        RateKind.HOUR -> hourly(accrued)
        RateKind.SHIFT -> rate.rate*completed
        RateKind.MONTH -> 0L
    }
    return PaySummary(shifts,paid,nights,holidays,total,elapsed,rate.travelCost*shifts,present+shifts*rate.travelMinutes,missing,invalid,unknownCarry)
}
