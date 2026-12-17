package dev.lifehub.planner

import dev.lifehub.storage.Entry
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class CalendarDatesTest {
    @Test fun leapFebruaryHasAllDaysAndMondayFirst() {
        val weeks = monthGrid(YearMonth.of(2024, 2))
        assertTrue(weeks.all { it.size == 7 })
        assertEquals(1, weeks.first()[3]?.dayOfMonth)
        assertEquals((1..29).toList(), weeks.flatten().mapNotNull { it?.dayOfMonth })
    }

    @Test fun sundayStartUsesSixWeeks() {
        val weeks = monthGrid(YearMonth.of(2024, 12))
        assertEquals(6, weeks.size)
        assertEquals(1, weeks.first()[6]?.dayOfMonth)
        assertEquals(31, weeks.last()[1]?.dayOfMonth)
    }

    @Test fun dstTransitionsRejectMissingAndAmbiguousHours() {
        val zone = ZoneId.of("Europe/Berlin")
        assertNull(resolveMoment(LocalDate.of(2025, 3, 30), LocalTime.of(2, 15), zone))
        assertNull(resolveMoment(LocalDate.of(2025, 10, 26), LocalTime.of(2, 15), zone))
        assertNotNull(resolveMoment(LocalDate.of(2025, 10, 26), LocalTime.of(4, 15), zone))
    }

    @Test fun allDayDateIsStableAndSnoozeDoesNotMoveAnEvent() {
        val date = LocalDate.of(2026, 12, 17)
        val task = Entry(title = "Fixture", day = date.toString())
        val west = ZoneId.of("America/Los_Angeles")
        assertEquals(date, task.calendarDate(west))
        assertEquals(date, task.calendarDate(ZoneOffset.UTC))
        val instant = date.atTime(0, 30).toInstant(ZoneOffset.UTC)
        val timed = task.copy(day = null, dueAt = instant.toEpochMilli(), snoozeAt = instant.plusSeconds(86400).toEpochMilli())
        assertEquals(date.minusDays(1), timed.calendarDate(west))
        assertEquals(date, timed.calendarDate(ZoneOffset.UTC))
        assertNull(task.copy(day = "invalid").calendarDate(west))
    }
}
