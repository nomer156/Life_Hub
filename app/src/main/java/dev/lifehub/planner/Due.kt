package dev.lifehub.planner

import dev.lifehub.archive.period
import dev.lifehub.areas.*
import dev.lifehub.domain.seriesState
import dev.lifehub.storage.ArchiveVersion
import dev.lifehub.storage.DocumentDetails
import java.time.LocalDate

/** Read-only projections. None creates a duplicate task or a notification in the OS. */
data class Due(val id: String, val date: LocalDate, val label: String, val document: String? = null,
    val asset: String? = null)

fun upcomingDates(
    assets: List<Asset>, facts: List<AreaFact>, plans: List<MoneyPlan>,
    details: List<DocumentDetails>, files: List<ArchiveVersion>, today: LocalDate
): List<Due> = buildList {
    val byId = assets.filterNot { it.archived }.associateBy { it.id }
    for (item in deadlines(facts)) {
        val owner = byId[item.assetId] ?: continue
        val day = item.date ?: continue
        add(Due("area-" + size, day, owner.title + " · " + item.label, asset = item.assetId))
    }
    for (plan in plans) if (plan.active && !plan.budget) {
        add(Due("plan-" + plan.id, plan.due(facts), plan.title + " · " + rub(plan.amount), asset = "finance"))
    }
    val versionById = files.associateBy { it.id }
    details.filterNot { it.archived || it.versionId !in versionById }.groupBy { it.seriesId }.forEach { (id, rows) ->
        val state = seriesState(rows.map { it.period() }, today)
        val due = state.due
        if (state.conflict) {
            val file = versionById.getValue(rows.first().versionId)
            add(Due("doc-$id", today, file.title + " · Уточните версию", document = file.id))
        } else if (due?.end != null) {
            val file = versionById.getValue(due.id)
            val note = if (state.gapAfter != null) " · Затем перерыв" else " · Окончание срока"
            add(Due("doc-$id", due.end, file.title + note, document = file.id))
        }
    }
}.sortedBy { it.date }
