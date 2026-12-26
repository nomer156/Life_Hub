package dev.lifehub.areas

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class AreaRulesTest {
    private val jan = LocalDate.of(2024, 1, 31)
    private val oil = AreaFact("oil", "car", Tool.OIL.name, "Oil", jan.toEpochDay(),
        amount = 15000L, reading = 8500L, months = 1, distance = 5000L)

    @Test fun noOdometerForTrailerOrHouse() {
        assertFalse(tools(Kind.TRAILER).any { it.unit == "км" })
        assertFalse(tools(Kind.GARAGE).contains(Tool.OIL))
        assertTrue(tools(Kind.COTTAGE).contains(Tool.GARDEN))
        assertTrue(Kind.COTTAGE.section == Kind.FLAT.section)
    }

    @Test fun moneyIsExact() {
        assertEquals(1234L, decimal("12,34", 2))
        assertNull(decimal("12.345", 2))
        assertNull(decimal("1e4", 2))
        assertNull(decimal("-1", 2))
        assertEquals(1L, decimal("0.001", 3))
    }

    @Test fun deadlineClampsAndReverts() {
        val later = oil.copy(id = "two", onDay = jan.plusDays(1).toEpochDay(), months = 2)
        assertEquals(LocalDate.of(2024, 4, 1), deadlines(listOf(later, oil)).single().date)
        val active = deadlines(listOf(later.copy(deleted = true), oil)).single()
        assertEquals(LocalDate.of(2024, 2, 29), active.date)
        assertEquals(13500L, active.km)
        assertTrue(deadlines(listOf(oil, later.copy(months = null, distance = null))).isEmpty())
    }

    @Test fun consumptionNeverMixesResources() {
        val cold = AreaFact("old", "flat", "COLD", "test", jan.toEpochDay(), reading = 1100L)
        val rows = listOf(
            cold.copy(id = "new", reading = 1250L, onDay = cold.onDay + 1),
            cold.copy(id = "dacha", assetId = "dacha", reading = 50L),
            cold.copy(id = "hot", preset = "HOT", reading = 555L),
            cold,
        )
        assertEquals(mapOf("new" to 150L), consumption(rows))
    }

    @Test fun readingsRespectAssetsAndUnits() {
        val newer = oil.copy(id = "mileage", preset = "MILEAGE", onDay = oil.onDay + 1, reading = 8000L)
        assertFalse(validReading(newer, listOf(oil)))
        assertTrue(validReading(newer.copy(assetId = "other"), listOf(oil)))
        assertTrue(validReading(newer, listOf(oil.copy(preset = "GAS"))))
    }

    @Test fun sameDayMileageMustRespectTheOrderOfConfirmation() {
        val fill = oil.copy(id = "fuel", preset = "FUEL", reading = 20000, odometer = 8450, created = oil.created + 1)
        assertFalse(validReading(fill, listOf(oil)))
        assertFalse(validReading(oil, listOf(fill)))
        assertTrue(validReading(fill.copy(odometer = 8500), listOf(oil)))
    }

    @Test fun separateMaintenanceSchedulesAreNamedAndReplacedIndependently() {
        val brakes = oil.copy(id = "brakes", preset = "SERVICE", track = "Тормоза")
        val belt = brakes.copy(id = "belt", track = "Ремень")
        val replacement = brakes.copy(id = "updated", track = "тормоза",
            onDay = brakes.onDay + 1, reading = 9200)
        val due = deadlines(listOf(brakes, belt, replacement))
        assertEquals(2, due.size)
        assertEquals(14200L, due.single { it.label.endsWith("тормоза") }.km)
        assertEquals(13500L, due.single { it.label.endsWith("Ремень") }.km)
    }

    @Test fun searchResultRetainsParentSectionAndHistoricalMonth() {
        val car = Asset(id = "car", title = "A", kind = "CAR", archived = true)
        val assets = listOf(car, car.copy(id = "another", archived = false))
        val expense = oil.copy(id = "expense", assetId = null, preset = "EXPENSE", reading = null)
        val facts = listOf(oil, expense)
        val fromPin = areaStart("car", null, assets, facts)
        assertEquals(Section.VEHICLE, fromPin.section)
        assertEquals(car, fromPin.asset)
        val fromSearch = areaStart("another", oil.id, assets, facts)
        assertEquals(car, fromSearch.asset)
        assertEquals(oil, fromSearch.fact)
        val money = areaStart(null, expense.id, assets, facts)
        assertEquals(Section.MONEY, money.section)
        assertEquals(java.time.YearMonth.from(jan), money.month)
        assertEquals(expense, money.fact)
        assertNull(areaStart("car", "gone", assets, facts).fact)
        assertNull(areaStart(null, oil.id, emptyList(), facts).fact)
        assertNull(areaStart("car", oil.id, assets, listOf(oil.copy(deleted = true))).fact)
    }
}
