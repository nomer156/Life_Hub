package dev.lifehub.areas

import java.time.LocalDate
import java.time.YearMonth

/** Navigation from a pin, calendar or a particular search result. */
internal data class AreaStart(
    val section: Section?,
    val asset: Asset?,
    val fact: AreaFact?,
    val month: YearMonth,
)

internal fun areaStart(
    route: String?,
    factId: String?,
    assets: List<Asset>,
    facts: List<AreaFact>,
): AreaStart {
    val match = factId?.let { id -> facts.find { it.id == id && !it.deleted } }
    val ownerId = if (match != null) match.assetId else route
    val owner = ownerId?.let { id -> assets.find { it.id == id } }
    val section = when {
        owner != null -> Kind.valueOf(owner.kind).section
        match != null && match.assetId == null || route == "finance" -> Section.MONEY
        route?.startsWith("section:") == true -> Section.entries.find { it.name == route.substringAfter(':') }
        else -> null
    }
    // Never edit an orphan as if it were a standalone financial record.
    val fact = match?.takeIf { it.assetId == null || owner != null }
    val month = fact?.let { YearMonth.from(LocalDate.ofEpochDay(it.onDay)) } ?: YearMonth.now()
    return AreaStart(section, owner, fact, month)
}
