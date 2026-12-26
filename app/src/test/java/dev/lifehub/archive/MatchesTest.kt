package dev.lifehub.archive

import dev.lifehub.storage.ArchiveVersion
import dev.lifehub.storage.cleanExcerpt
import dev.lifehub.storage.matchRanges
import dev.lifehub.storage.queryTerms
import org.junit.Assert.*
import org.junit.Test

class MatchesTest {
    @Test fun filterUsesEachVersionMimeRatherThanNameOrLatestType() {
        val v1 = ArchiveVersion("1", "group", 1, "wrong.png", "application/pdf", 100, 1)
        val v2 = v1.copy(id = "2", version = 2, title = "wrong.pdf", mime = "image/webp")
        val catalog = listOf(v2, v1)
        assertEquals(catalog, catalog.filter(ArchiveFormat.ALL::accepts))
        assertEquals(listOf(v1), catalog.filter(ArchiveFormat.PDF::accepts))
        assertEquals(listOf(v2), catalog.filter(ArchiveFormat.PHOTO::accepts))
    }

    @Test fun contextualHighlightsMatchPrefixesNumbersAndDatesWithoutTreatingSyntaxAsCommands() {
        val excerpt = "тест расчет счет 12345 от 12.06.2026"
        val ranges = matchRanges(excerpt, "\"СЧЁ\"* 123 12.06.2026")
        assertEquals(listOf("сче", "123", "12", "06", "2026"), ranges.map { excerpt.substring(it) })
        assertEquals(12, queryTerms("test ".repeat(100)).size)
        assertTrue(queryTerms("\"** -- ? !").isEmpty())
    }

    @Test fun snippetsCannotInsertLinesOrOverrideBidiAndAreBounded() {
        assertEquals("тест полис 123", cleanExcerpt("тест\t\nполис\u202E\u2028  123"))
        assertNull(cleanExcerpt("\r\n\u0000"))
        assertEquals(200, cleanExcerpt("а".repeat(8192))?.length)
    }
}
