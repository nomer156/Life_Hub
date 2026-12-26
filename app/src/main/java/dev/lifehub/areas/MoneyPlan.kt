package dev.lifehub.areas

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** A zero interval is a monthly cap. A positive interval represents payment dates. */
@Entity(tableName = "money_plans")
data class MoneyPlan(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String, val amount: Long, val anchor: Long, val interval: Int,
    val category: String = "", val active: Boolean = true,
) {
    val budget get() = interval == 0
    fun checkValues() {
        require(title.isNotBlank() && title.length <= 100 && category.length <= 60)
        require(amount in 1..999_999_999_999L && interval in 0..120)
        require(LocalDate.ofEpochDay(anchor).year in 1900..9999)
    }

    /** Anchor every occurrence to the original day, including after a short February. */
    fun due(facts: List<AreaFact>): LocalDate {
        require(!budget)
        val paid = facts.asSequence().filter { it.planId == id && !it.deleted }
            .mapNotNull { it.occurrence }.toHashSet()
        val date = LocalDate.ofEpochDay(anchor)
        var offset = 0L
        while (date.plusMonths(offset).toEpochDay() in paid) offset += interval
        return date.plusMonths(offset)
    }

    fun remaining(facts: List<AreaFact>, month: YearMonth): Long {
        require(budget)
        return amount - facts.filter {
            !it.deleted && it.preset != Tool.INCOME.name &&
                (category.isBlank() || it.category.equals(category, true)) &&
                YearMonth.from(LocalDate.ofEpochDay(it.onDay)) == month
        }.sumOf { it.amount ?: 0L }
    }
}

@Entity(tableName = "home_options")
data class HomeOption(@PrimaryKey val section: String, val position: Int)
