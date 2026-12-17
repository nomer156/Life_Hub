package dev.lifehub.domain

import java.time.Instant
import java.time.LocalDate

enum class ServiceRule { OIL_CHANGE, MAINTENANCE }

data class ServiceKey(val assetId: String, val rule: ServiceRule) {
    init { require(assetId.isNotBlank()) }
}

/** Only confirmed facts enter this projection. IDs and confirmation instants survive edits. */
data class ServiceFact(
    val id: String,
    val revision: Long,
    val key: ServiceKey,
    val performedOn: LocalDate,
    val confirmedAt: Instant,
    val amountMinor: Long? = null,
    val currency: String = "RUB",
    val odometerKm: Long? = null,
    val intervalKm: Long? = null,
    val intervalMonths: Int? = null,
    val deleted: Boolean = false,
) {
    init {
        require(id.isNotBlank() && revision > 0)
        require(amountMinor == null || amountMinor > 0)
        require(currency.length == 3 && currency.all { it in 'A'..'Z' })
        require(odometerKm == null || odometerKm >= 0)
        require(intervalKm == null || (intervalKm > 0 && odometerKm != null && odometerKm <= Long.MAX_VALUE - intervalKm))
        require(intervalMonths == null || intervalMonths > 0)
    }
}

data class ServiceExpense(
    val id: String,
    val revision: Long,
    val on: LocalDate,
    val amountMinor: Long,
    val currency: String,
)

data class ServiceDeadline(
    val id: String,
    val revision: Long,
    val on: LocalDate?,
    val atKm: Long?,
) {
    fun isDue(today: LocalDate, readingKm: Long?): Boolean =
        (on != null && today >= on) || (atKm != null && readingKm != null && readingKm >= atKm)
}

/**
 * Complete replacement for the selected asset/rule scope. Apply atomically with the facts.
 * Tombstones suppress stale retries. Different payloads at the same revision need resolution.
 */
data class ServiceEffects(
    val expenses: List<ServiceExpense>,
    val deadline: ServiceDeadline?,
    val ruleVersion: Int = 1,
) {
    companion object {
        private val order = compareBy<ServiceFact>({ it.performedOn }, { it.confirmedAt }, { it.id })

        fun project(key: ServiceKey, history: Iterable<ServiceFact>): ServiceEffects {
            val latest = mutableMapOf<String, ServiceFact>()
            for (fact in history) {
                val previous = latest[fact.id]
                if (previous == null || previous.revision < fact.revision) latest[fact.id] = fact
                else require(previous.revision != fact.revision || previous == fact) { "Conflicting revision" }
            }
            val active = latest.values.filter { it.key == key && !it.deleted }.sortedWith(order)
            val expenses = active.mapNotNull { fact ->
                fact.amountMinor?.let { amount ->
                    ServiceExpense(
                        "${fact.id}:${key.rule}:expense", fact.revision, fact.performedOn, amount, fact.currency,
                    )
                }
            }
            val deadline = active.lastOrNull()?.takeIf { it.intervalMonths != null || it.intervalKm != null }?.let { fact ->
                ServiceDeadline(
                    "${fact.id}:${key.rule}:deadline",
                    fact.revision,
                    // Calendar arithmetic clamps Jan 31 + 1 month to the last day of February.
                    fact.intervalMonths?.let { fact.performedOn.plusMonths(it.toLong()) },
                    fact.intervalKm?.let { requireNotNull(fact.odometerKm) + it },
                )
            }
            return ServiceEffects(expenses, deadline)
        }
    }
}
