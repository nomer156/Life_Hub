package dev.lifehub.planner

import dev.lifehub.storage.Entry
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

/** Whole Monday-first weeks. Adjacent month cells stay empty. */
internal fun monthGrid(month: YearMonth): List<List<LocalDate?>> {
    val offset = month.atDay(1).dayOfWeek.value - 1
    val cells = ((offset + month.lengthOfMonth() + 6) / 7) * 7
    return List(cells) { index ->
        val day = index - offset + 1
        if (day in 1..month.lengthOfMonth()) month.atDay(day) else null
    }.chunked(7)
}

internal fun Entry.calendarDate(zone: ZoneId): LocalDate? =
    dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        ?: day?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/** Never silently move a time through a DST gap or pick an arbitrary offset in a fold. */
internal fun resolveMoment(day: LocalDate, time: LocalTime, zone: ZoneId): Long? {
    val local = day.atTime(time)
    val offset = zone.rules.getValidOffsets(local).singleOrNull() ?: return null
    return local.toInstant(offset).toEpochMilli()
}
