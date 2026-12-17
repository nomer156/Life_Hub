package dev.lifehub.domain

import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

enum class CaptureKind { TASK, SHOPPING, REMINDER, EVENT }

/** A date alone never implies an alarm at midnight. */
data class CapturePreview(
    val title: String,
    val kind: CaptureKind,
    val dueAt: ZonedDateTime? = null,
    val error: String? = null,
    val date: LocalDate? = dueAt?.toLocalDate(),
)

object QuickCapture {
    private val separators = Regex("""[;\r\n]+|,(?!\d)""")
    private val relative = Regex("""(?<![\p{L}\d])через\s+(\d+)\s*(?:минут[уы]?|мин|час(?:а|ов)?|ч)(?![\p{L}\d])""", RegexOption.IGNORE_CASE)
    private const val MONTHS = "января|февраля|марта|апреля|мая|июня|июля|августа|сентября|октября|ноября|декабря"
    private val monthNames = MONTHS.split('|')
    private val day = Regex(
        """(?<![\p{L}\d:.])(?:сегодня|завтра|послезавтра|(\d{1,2})\.(\d{2})(?:\.(\d{4}))?|(\d{1,2})\s+($MONTHS)(?:\s+(\d{4}))?)(?![\p{L}\d:]|\.\d)""",
        RegexOption.IGNORE_CASE,
    )
    private val time = Regex("""(?<![\p{L}\d:.])(?:в\s+)?(\d{1,2}):(\d{2})(?![\d:])""", RegexOption.IGNORE_CASE)
    private val malformed = Regex("""\d+[./-]\d+[./-]\d+|\d+:\d+""")
    private val ambiguous = Regex("""(?<!\p{L})(?:вечером|утром|дн[её]м|ночью|понедельник|вторник|сред[ау]|четверг|пятниц[ау]|суббот[ау]|воскресенье|через|$MONTHS)(?!\p{L})""", RegexOption.IGNORE_CASE)
    private val spaces = Regex("""\s+""")

    /** Explicit batch mode only. Keep repeated products and decimal commas. */
    fun shoppingItems(text: String): List<String> =
        separators.split(text).map { it.trim() }.filter(String::isNotEmpty)

    fun parse(
        text: String,
        kind: CaptureKind,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): CapturePreview {
        val raw = text.trim()
        fun invalid(message: String) = CapturePreview(raw, kind, error = message)
        if (raw.isBlank()) return invalid("Введите название")
        if (kind == CaptureKind.SHOPPING) return CapturePreview(raw, kind)

        val duration = relative.find(raw)
        val dateMatch = day.find(raw)
        val clock = time.find(raw)
        val title = listOfNotNull(duration, dateMatch, clock)
            .sortedByDescending { it.range.first }
            .fold(raw) { value, match -> value.removeRange(match.range) }
            .trim(' ', '\n', '\t', ',').replace(spaces, " ")

        if (duration != null && (dateMatch != null || clock != null) ||
            day.containsMatchIn(title) || time.containsMatchIn(title) ||
            (malformed.containsMatchIn(title) || ambiguous.containsMatchIn(title)) && (kind != CaptureKind.TASK || clock != null || duration != null)
        ) return invalid("Уточните одну дату и время, например 25.12.2027 в 19:00")

        if (title.isBlank()) return invalid("Добавьте название")
        try {
            val due = if (duration != null) {
                val amount = duration.groupValues[1].toIntOrNull()?.toLong()
                    ?: return invalid("Слишком большой интервал")
                if (duration.value.contains("м", ignoreCase = true)) now.plusMinutes(amount)
                else now.plusHours(amount)
            } else {
                val date = dateMatch?.let { resolveDate(it, now.toLocalDate()) }
                if (clock == null) {
                    if (kind != CaptureKind.TASK) return invalid("Укажите время в формате 19:00")
                    if (date != null && date < now.toLocalDate()) return invalid("Эта дата уже прошла")
                    return CapturePreview(title, kind, date = date)
                }
                val local = (date ?: now.toLocalDate()).atTime(
                    LocalTime.of(clock.groupValues[1].toInt(), clock.groupValues[2].toInt()),
                )
                // No automatic correction at DST gaps or selection of an arbitrary overlap offset.
                val offset = now.zone.rules.getValidOffsets(local).singleOrNull()
                    ?: return invalid("Перевод часов. Уточните местное время")
                ZonedDateTime.ofStrict(local, offset, now.zone)
            }
            if (!due.isAfter(now)) return invalid("Это время уже прошло")
            return CapturePreview(title, kind, due)
        } catch (_: DateTimeException) {
            return invalid("Проверьте дату и время")
        }
    }

    private fun resolveDate(match: MatchResult, today: LocalDate): LocalDate =
        when (match.value.lowercase()) {
            "сегодня" -> today
            "завтра" -> today.plusDays(1)
            "послезавтра" -> today.plusDays(2)
            else -> if (match.groupValues[4].isNotEmpty()) LocalDate.of(
                match.groupValues[6].toIntOrNull() ?: today.year,
                monthNames.indexOf(match.groupValues[5].lowercase()) + 1,
                match.groupValues[4].toInt(),
            ) else LocalDate.of(
                match.groupValues[3].toIntOrNull() ?: today.year,
                match.groupValues[2].toInt(),
                match.groupValues[1].toInt(),
            )
        }
}
