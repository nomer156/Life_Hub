package dev.lifehub.areas

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class FinanceTest {
    private val anchor = LocalDate.of(2028, 1, 31)
    private val plan = MoneyPlan(title = "Plan", amount = 10000, anchor = anchor.toEpochDay(), interval = 1)
    private fun paid(on: LocalDate) = AreaFact(assetId = null, title = "test", preset = "EXPENSE", amount = plan.amount,
        onDay = on.toEpochDay(), planId = plan.id, occurrence = on.toEpochDay(), category = "Дом")

    @Test fun noDriftAfterLeapDay() {
        val jan = paid(anchor)
        val feb = paid(LocalDate.of(2028,2,29))
        assertEquals(LocalDate.of(2028,2,29), plan.due(listOf(jan)))
        assertEquals(LocalDate.of(2028,3,31), plan.due(listOf(jan, feb)))
        assertEquals(anchor, plan.due(listOf(jan.copy(deleted=true), feb)))
    }

    @Test fun budgetIsNotExpense() {
        val budget = plan.copy(interval=0, amount=15000, category="дом")
        val item = paid(anchor)
        val facts = listOf(item, item.copy(preset="INCOME"), item.copy(category="еда"),
            item.copy(deleted=true), paid(anchor.plusDays(1)))
        assertEquals(5000, budget.remaining(facts, YearMonth.of(2028,1)))
    }

    @Test fun meterIsolationAndPartialFuel() {
        val r = paid(anchor).copy(assetId="1", preset="COLD", reading=2500, track="душ")
        val history = listOf(r.copy(id="a", reading=3100), r.copy(id="b", track="кухня", reading=500), r)
        assertEquals(mapOf("a" to 600L), consumption(history))
        val start = r.copy(preset="FUEL", odometer=1000, fullTank=true, reading=5000, created=1)
        val middle = start.copy(id="b", odometer=null, fullTank=false, reading=10000, created=2)
        val last = start.copy(id="c", odometer=1300, reading=20000, created=3)
        assertTrue(fuelUsage(listOf(middle,last)).isEmpty())
        assertEquals("10,0 л/100 км", fuelUsage(listOf(last,start,middle))["c"])
    }

    @Test fun fuelUsesExactPricesAndSkipsInconsistentHistory() {
        val start = paid(anchor).copy(id = "a", assetId = "car", preset = "FUEL", odometer = 1000,
            fullTank = true, amount = 10000, reading = 3000, created = 1)
        assertEquals(3333L, start.pricePerLitre())
        assertEquals(3334L, start.copy(amount = 10001).pricePerLitre())
        assertNull(start.copy(reading = 0).pricePerLitre())
        val movedBack = start.copy(id = "b", fullTank = false, odometer = 990, created = 2)
        val end = start.copy(id = "c", odometer = 1100, created = 3)
        val next = start.copy(id = "d", odometer = 1200, created = 4)
        val usage = fuelUsage(listOf(next, end, movedBack, start))
        assertEquals(mapOf("d" to "3,0 л/100 км"), usage)
    }
}
