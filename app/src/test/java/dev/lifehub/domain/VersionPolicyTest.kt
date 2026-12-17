package dev.lifehub.domain

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class VersionPolicyTest {
    private val today = LocalDate.of(2026, 12, 17)
    private val old = VersionPeriod("old", today.minusMonths(1), today)
    private val next = VersionPeriod("new", today.plusDays(1), today.plusYears(1))

    @Test fun futureDoesNotReplaceCurrentWithoutConfirmation() {
        val state = seriesState(listOf(next, old), today)
        assertEquals(old.id, state.current)
        assertEquals(old, state.due)
        assertEquals(next.id, seriesState(listOf(next.copy(preferred = true), old), today).due?.id)
        assertEquals(next.id, seriesState(listOf(next, old), today.plusDays(1)).current)
    }

    @Test fun overlapRequiresChoiceAndGapRetainsWarning() {
        val overlapping = next.copy(start = today)
        assertTrue(seriesState(listOf(old, overlapping), today).conflict)
        assertEquals("new", seriesState(listOf(old, overlapping.copy(preferred = true)), today).current)
        val state = seriesState(listOf(old, next.copy(start = today.plusDays(2), preferred = true)), today)
        assertEquals(today, state.gapAfter)
        assertEquals(old, state.due)
    }

    @Test fun expiredAndUndatedAreNotEffective() {
        assertNull(seriesState(listOf(old), today.plusDays(2)).current)
        assertNull(seriesState(listOf(VersionPeriod("x", null, null)), today).current)
    }
}
