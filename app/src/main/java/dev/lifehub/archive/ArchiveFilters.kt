package dev.lifehub.archive

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.lifehub.areas.Asset
import dev.lifehub.areas.Kind
import dev.lifehub.domain.seriesState
import dev.lifehub.storage.ArchiveVersion
import dev.lifehub.storage.DocumentDetails
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal enum class Deadline(val label: String) {
    ANY("Все сроки"), EXPIRED("Срок истёк"), SOON("До 30 дней"), DATED("По сроку")
}

private val dateText = DateTimeFormatter.ofPattern("dd.MM.yyyy")

/** Determine the relevant version before filtering by format, asset or search text.
 * A past policy remains available in history without becoming an overdue alert. */
internal fun relevantDeadlines(
    files: List<ArchiveVersion>, details: List<DocumentDetails>, today: LocalDate
): Map<String, LocalDate> {
    val live = files.mapTo(hashSetOf()) { it.id }
    val series = details.filter { !it.archived && it.versionId in live }.groupBy { it.seriesId }
    return buildMap {
        for (group in series.values) {
            val due = seriesState(group.map { it.period() }, today).due ?: continue
            due.end?.let { put(due.id, it) }
        }
    }
}

internal fun LocalDate.bucket(today: LocalDate): Deadline = when {
    this < today -> Deadline.EXPIRED
    this <= today.plusDays(30) -> Deadline.SOON
    else -> Deadline.DATED
}

@Composable
internal fun DeadlineLabel(end: LocalDate, today: LocalDate) {
    val days = end.toEpochDay() - today.toEpochDay()
    val note = when {
        days < 0 -> "Срок истёк · ${end.format(dateText)}"
        days == 0L -> "Последний день сегодня"
        days == 1L -> "Срок истекает завтра"
        days <= 30 -> "Осталось дней · $days"
        else -> "До ${end.format(dateText)}"
    }
    val scheme = MaterialTheme.colorScheme
    val urgent = days <= 1
    Surface(
        color = if (urgent) scheme.errorContainer else scheme.primaryContainer,
        contentColor = if (urgent) scheme.onErrorContainer else scheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.small,
    ) {
        Text(note, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun ArchiveFilters(
    format: ArchiveFormat, deadline: Deadline, assetId: String?,
    assets: List<Asset>, counts: Map<Deadline, Int>, showCounts: Boolean,
    onFormat: (ArchiveFormat) -> Unit, onDeadline: (Deadline) -> Unit,
    onAsset: (String?) -> Unit,
) {
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
        ArchiveFormat.entries.forEach { option ->
            FilterChip(format == option, { onFormat(option) }, { Text(option.label) })
        }
    }
    if (assets.isNotEmpty() || assetId != null) {
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            FilterChip(assetId == null, { onAsset(null) }, { Text("Все объекты") })
            for (asset in assets) {
                val label = Kind.valueOf(asset.kind).label + " · " + asset.title + if (asset.archived) " · Архив" else ""
                FilterChip(asset.id == assetId, { onAsset(asset.id.takeUnless { it == assetId }) },
                    { Text(label, Modifier.widthIn(max = 210.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
        }
    }
    if (counts.isNotEmpty() || deadline != Deadline.ANY) {
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            for (option in listOf(Deadline.DATED, Deadline.EXPIRED, Deadline.SOON)) {
                val count = if (option == Deadline.DATED) counts.values.sum() else counts[option] ?: 0
                FilterChip(deadline == option, { onDeadline(if (option == deadline) Deadline.ANY else option) },
                    { Text(if (showCounts) "${option.label} · $count" else option.label) })
            }
        }
    }
}
