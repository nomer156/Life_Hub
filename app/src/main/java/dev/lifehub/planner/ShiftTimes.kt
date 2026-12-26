package dev.lifehub.planner

import dev.lifehub.storage.WorkSchedule
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val intervalFormat = Regex("""(?:[01][0-9]|2[0-3]):[0-5][0-9]-(?:[01][0-9]|2[0-3]):[0-5][0-9]""")
private val shortDate = DateTimeFormatter.ofPattern("d MMMM", Locale.forLanguageTag("ru"))

internal data class ShiftWindow(val start: LocalTime, val end: LocalTime) {
    val overnight get() = end <= start
    val beforeMidnight get() = ((if (overnight) 86400 else end.toSecondOfDay()) - start.toSecondOfDay()) / 60
    val afterMidnight get() = if (overnight) end.toSecondOfDay() / 60 else 0
    val label get() = "${start.format(clockLabel)}–${end.format(clockLabel)}" + if (overnight) " (+1 день)" else ""
    fun encode() = "${start.format(clockLabel)}-${end.format(clockLabel)}"
}

internal fun validShiftTimes(pattern: String, times: String): Boolean {
    if (pattern.length !in 1..366 || pattern.any { it != '0' && it != '1' }) return false
    if (times.isEmpty()) return true
    if (times.length > pattern.length * 12 - 1) return false
    val slots = times.split(',')
    if (slots.size != pattern.length) return false
    return slots.indices.all { i ->
        val slot = slots[i]
        slot == "-" || (pattern[i] == '1' && intervalFormat.matches(slot) && run {
            val next = slots[(i + 1) % slots.size]
            val end = slot.takeLast(5)
            end > slot.take(5) || next == "-" || end <= next.take(5)
        })
    }
}

internal fun WorkSchedule.windows(): List<ShiftWindow?> {
    if (times.isEmpty()) return List(pattern.length) { null }
    return times.split(',').map { slot ->
        if (slot == "-") null else ShiftWindow(LocalTime.parse(slot.take(5)), LocalTime.parse(slot.takeLast(5)))
    }
}

internal fun List<ShiftWindow?>.encodeWindows(): String =
    if (all { it == null }) "" else joinToString(",") { it?.encode() ?: "-" }

internal fun WorkSchedule.repattern(next: String): WorkSchedule {
    val slots = windows()
    return copy(pattern = next, times = next.indices.map { i ->
        slots.getOrNull(i).takeIf { next[i] == '1' }
    }.encodeWindows())
}

internal fun minutesLabel(minutes: Int) =
    "${minutes / 60} ч" + if (minutes % 60 != 0) " ${minutes % 60} мин" else ""

// Count scheduled wall-clock time, splitting a night at month boundaries.
internal fun plannedTime(days: Map<LocalDate, ShiftDay>, carry: ShiftWindow?): String? {
    val missing = days.values.count { it.working && it.window == null }
    val first = days.keys.minOrNull() ?: return null
    val last = YearMonth.from(first).atEndOfMonth()
    val minutes = (carry?.afterMidnight ?: 0) + days.entries.sumOf { (day, shift) ->
        val slot = shift.window ?: return@sumOf 0
        slot.beforeMidnight + if (day == last) 0 else slot.afterMidnight
    }
    if (minutes == 0) return null
    return "По графику · " + minutesLabel(minutes) + if (missing > 0) " · без времени: $missing" else ""
}

internal data class NearbyShift(val day: LocalDate, val text: String)

internal fun ShiftCalendar.nearby(now: ZonedDateTime): NearbyShift? {
    val today = now.toLocalDate()
    val time = now.toLocalTime()
    val previous = day(today.minusDays(1)).window
    if (previous != null && previous.overnight && time < previous.end) {
        return NearbyShift(today.minusDays(1), "Идёт ночная смена до ${previous.end.format(clockLabel)}")
    }
    for (offset in 0L..732L) {
        val date = today.plusDays(offset)
        val state = day(date)
        if (!state.working) continue
        val slot = state.window
        if (offset == 0L && slot != null) {
            if (!slot.overnight && time >= slot.end) continue
            if (time >= slot.start) return NearbyShift(date, "Смена идёт · ${slot.label}")
        }
        val whenText = when (offset) {
            0L -> "сегодня"
            1L -> "завтра"
            else -> date.format(shortDate)
        }
        return NearbyShift(date, "Смена $whenText" + (slot?.let { " · ${it.label}" } ?: " · время не задано"))
    }
    return null
}
