package dev.lifehub.domain

import java.time.LocalDate

data class VersionPeriod(
    val id: String,
    val start: LocalDate?,
    val end: LocalDate?,
    val preferred: Boolean = false,
)

data class SeriesState(
    val current: String?,
    val conflict: Boolean,
    val gapAfter: LocalDate?,
    val due: VersionPeriod?,
)

/** Dates are inclusive. Import order is never evidence of legal validity. */
fun seriesState(periods: List<VersionPeriod>, today: LocalDate): SeriesState {
    val dated = periods.filter { it.start != null || it.end != null }
    val active = dated.filter { (it.start ?: LocalDate.MIN) <= today && (it.end ?: LocalDate.MAX) >= today }
    val current = active.singleOrNull() ?: active.filter { it.preferred }.singleOrNull()
    if (active.size > 1 && current == null) return SeriesState(null, true, null, null)
    val last = current ?: dated.filter { it.end != null && it.end < today }.maxByOrNull { it.end!! }
    val until = last?.end
    val upcoming = dated.filter { it.start != null && it.start > today }.minByOrNull { it.start!! }
    val gap = until != null && upcoming?.start != null && upcoming.start.toEpochDay() > until.toEpochDay() + 1
    val replaced = until != null && !gap && upcoming?.preferred == true && (upcoming.end ?: LocalDate.MAX) > until
    return SeriesState(current?.id, false, if (gap) until else null,
        (if (replaced) upcoming else last)?.takeIf { it.end != null })
}
