package dev.lifehub.planner

import java.time.LocalDate

// Federal dates and published transfers only. See WORK_CALENDAR.md for sources.
private val transfers = mapOf(
    2025 to setOf(502, 508, 613, 1103, 1231),
    2026 to setOf(109, 309, 511, 1231),
    2027 to setOf(222, 503, 510, 614, 1105, 1231),
)

internal fun russianWorkday(date: LocalDate): Boolean =
    date == LocalDate.of(2025, 11, 1) || date == LocalDate.of(2027, 2, 20)

internal fun russianHoliday(date: LocalDate): String? =
    when (val md = date.monthValue * 100 + date.dayOfMonth) {
        107 -> "Рождество Христово"
        in 101..108 -> "Новогодние каникулы"
        223 -> "День защитника Отечества"
        308 -> "Международный женский день"
        501 -> "Праздник Весны и Труда"
        509 -> "День Победы"
        612 -> "День России"
        1104 -> "День народного единства"
        else -> if (md in transfers[date.year].orEmpty()) "Перенесённый выходной" else null
    }
