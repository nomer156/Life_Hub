package dev.lifehub.archive

import dev.lifehub.domain.VersionPeriod
import dev.lifehub.domain.seriesState
import dev.lifehub.storage.ArchiveVersion
import dev.lifehub.storage.DocumentDetails
import java.time.LocalDate

internal fun DocumentDetails.period() = VersionPeriod(versionId, startDay?.let(LocalDate::parse),
    endDay?.let(LocalDate::parse), preferred)

internal fun versionLabels(files: List<ArchiveVersion>, details: List<DocumentDetails>, today: LocalDate): Map<String, String> {
    val byId = details.associateBy { it.versionId }
    return buildMap {
        for (group in files.groupBy { it.seriesId }.values) {
            val periods = group.mapNotNull { byId[it.id] }.filterNot { it.archived }.map { it.period() }
            val state = seriesState(periods, today)
            group.forEach { file ->
                val row = byId[file.id] ?: return@forEach
                val label = when {
                    row.archived -> "В истории"
                    state.current == file.id -> "Текущая · " + row.status(today)
                    state.conflict -> "Проверьте пересечение сроков"
                    else -> row.status(today)
                }
                put(file.id, if (state.gapAfter != null && state.due?.id == file.id)
                    "$label · Разрыв после ${state.gapAfter}" else label)
            }
        }
    }
}
