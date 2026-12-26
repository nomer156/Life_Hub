package dev.lifehub.backup

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ValidateTest {
    private fun entry(day: String?, dueAt: Long? = null, kind: String = "TASK") =
        validateRow("entries", arrayOf(UUID.randomUUID().toString(), "Запись", kind,
            1L, dueAt, 0L, day, null, null), emptyMap())

    @Test fun localDocumentsAliasDoesNotEnableOtherRoots() {
        assertTrue(localDocumentId("primary:Documents/QA"))
        assertTrue(localDocumentId("home:QA/copy.lhb"))
        listOf("home:", "primary:", "cloud:backup", "homeX:a", "home:../secret",
            "primary:/path", "primary:folder/../../secret", "home").forEach { assertFalse(localDocumentId(it)) }
    }

    @Test fun boundedDatesCanBeSortedAfterRestore() {
        entry("2027-01-20")
        entry(null, 2200000000000L, "REMINDER")
        assertTrue(runCatching { entry("+999999999-12-31") }.isFailure)
        assertTrue(runCatching { entry("2026-02-29") }.isFailure)
        assertTrue(runCatching { entry(null, Long.MAX_VALUE) }.isFailure)
    }

    @Test fun incompatibleScheduleIsRejected() {
        assertTrue(runCatching { entry(null, null, "REMINDER") }.isFailure)
    }

    @Test fun legacyQuickCaptureMayIncludeBothDayAndInstant() {
        entry("2026-12-21", 1797870000000L, "REMINDER")
    }
}
