package dev.lifehub.domain

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ServiceEffectsTest {
    private val key = ServiceKey("a", ServiceRule.OIL_CHANGE)
    private val first = ServiceFact(
        "f1", 1, key, LocalDate.of(2024, 1, 31), Instant.EPOCH,
        amountMinor = 99_00L, odometerKm = 50_000L, intervalKm = 10_000L, intervalMonths = 1,
    )

    @Test fun repeatedConfirmationIsIdempotent() {
        val effects = ServiceEffects.project(key, listOf(first, first))
        assertEquals(ServiceEffects.project(key, listOf(first)), effects)
        assertEquals(9900L, effects.expenses.single().amountMinor)
        val deadline = requireNotNull(effects.deadline)
        assertEquals(LocalDate.of(2024, 2, 29), deadline.on)
        assertFalse(deadline.isDue(first.performedOn, 59_999L))
        assertTrue(deadline.isDue(first.performedOn, 60_000L))
        assertTrue(deadline.isDue(LocalDate.of(2024, 3, 1), null))
    }

    @Test fun correctionReplacesExpenseAndDeletionRestoresPreviousDeadline() {
        val next = first.copy(id = "f2", performedOn = first.performedOn.plusDays(31))
        val edit = next.copy(revision = 2, amountMinor = 100L)
        val other = first.copy(id = "f3", key = key.copy(assetId = "b"))
        val history = listOf(other, edit, next, first)
        val effects = ServiceEffects.project(key, history)
        assertEquals(listOf(9900L, 100L), effects.expenses.map { it.amountMinor })
        assertEquals(next.performedOn.plusMonths(1), effects.deadline?.on)
        val deleted = next.copy(revision = 3, deleted = true)
        assertEquals(ServiceEffects.project(key, listOf(first)), ServiceEffects.project(key, listOf(deleted) + history))
    }

    @Test(expected = IllegalArgumentException::class)
    fun conflictingRevisionRejected() {
        ServiceEffects.project(key, listOf(first, first.copy(amountMinor = 200L)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectOdometerOverflow() {
        first.copy(odometerKm = Long.MAX_VALUE)
    }
}
