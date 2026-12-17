package dev.lifehub.domain

import java.time.LocalDate
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class QuickCaptureTest {
    private val now = ZonedDateTime.parse("2026-12-31T23:50:00+03:00[Europe/Moscow]")
    private fun reminder(text: String) = QuickCapture.parse(text, CaptureKind.REMINDER, now)

    @Test fun tomorrowCrossesYear() {
        val preview = reminder("Завтра в 19:00 забрать заказ")
        assertNull(preview.error)
        assertEquals("забрать заказ", preview.title)
        assertEquals(now.plusDays(1).withHour(19).withMinute(0), preview.dueAt)
        assertEquals(preview.dueAt, reminder("забрать заказ 01.01.2027 19:00").dueAt)
        assertEquals(preview.dueAt, reminder("забрать заказ 1 января 2027 в 19:00").dueAt)
    }

    @Test fun relativeDurations() {
        assertEquals(now.plusMinutes(20), reminder("Напомни через 20 минут").dueAt)
        assertEquals(now.plusHours(3), reminder("Через 3 часа чай").dueAt)
    }

    @Test fun missingOrAmbiguousTimeDoesNotSchedule() {
        for (text in listOf("", "Позвонить", "Сегодня в 11:30 тест", "В пятницу в 11:00 чай",
            "Завтра в 24:00 чай", "Завтра вечером чай", "31.02.2027 09:30 чай",
            "Завтра чай 09:00 18:00", "Через 0 минут чай", "Через 1 час завтра чай",
            "12.12:00 чай", "01.01.27 в 23:55 чай", "Завтра в 12:00")) {
            val preview = reminder(text)
            assertNotNull(text, preview.error)
            assertNull(text, preview.dueAt)
        }
    }

    @Test fun timeZoneGapAndOverlapRequireClarification() {
        val paris = ZonedDateTime.parse("2026-02-01T10:00:00+01:00[Europe/Paris]")
        for (day in listOf("29.03.2026", "25.10.2026")) {
            val preview = QuickCapture.parse("Встреча $day 02:30", CaptureKind.EVENT, paris)
            assertNotNull(preview.error)
            assertNull(preview.dueAt)
        }
    }

    @Test fun taskDoesNotCreateAnAlarm() {
        val task = QuickCapture.parse("Послезавтра позвонить", CaptureKind.TASK, now)
        assertNull(task.error)
        assertNull(task.dueAt)
        assertEquals(LocalDate.of(2027, 1, 2), task.date)
        assertNull(QuickCapture.parse("не забыть позвонить", CaptureKind.TASK, now).date)
    }

    @Test fun shoppingIsLiteralUntilExplicitSplit() {
        val text = "Молоко 1,5 л, яйца;\nХлеб"
        assertEquals(text, QuickCapture.parse(text, CaptureKind.SHOPPING, now).title)
        assertEquals(listOf("Молоко 1,5 л", "яйца", "Хлеб"), QuickCapture.shoppingItems(text))
    }
}
