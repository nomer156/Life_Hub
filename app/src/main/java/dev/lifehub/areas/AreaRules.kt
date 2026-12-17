package dev.lifehub.areas

import dev.lifehub.domain.*
import dev.lifehub.areas.Tool.*
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

enum class Section(val label: String) {
    HOME("Дом"), VEHICLE("Транспорт"), MONEY("Финансы"), HEALTH("Здоровье"), PET("Питомцы")
}

enum class Kind(val section: Section, val label: String) {
    FLAT(Section.HOME, "Квартира"), HOUSE(Section.HOME, "Дом"), COTTAGE(Section.HOME, "Дача"),
    GARAGE(Section.HOME, "Гараж"), LAND(Section.HOME, "Участок"),
    CAR(Section.VEHICLE, "Автомобиль"), BIKE(Section.VEHICLE, "Мотоцикл"),
    TRAILER(Section.VEHICLE, "Прицеп"), PERSON(Section.HEALTH, "Человек"),
    PET(Section.PET, "Питомец")
}

enum class Tool(
    val label: String,
    val unit: String? = null,
    val scale: Int = 0,
    val recurring: Boolean = false,
    val requiresMoney: Boolean = false,
) {
    ELECTRIC("Электричество", "кВт·ч", 3), COLD("Холодная вода", "м³", 3),
    HOT("Горячая вода", "м³", 3), GAS("Газ", "м³", 3),
    UTILITY("Коммунальный платёж", requiresMoney = true), REPAIR("Ремонт"),
    FILTER("Замена фильтра", recurring = true), GARDEN("Уход за участком", recurring = true),
    FUEL("Заправка", "л", 3), MILEAGE("Пробег", "км"),
    OIL("Замена масла", "км", recurring = true), SERVICE("Техобслуживание", "км", recurring = true),
    INCOME("Доход", requiresMoney = true), EXPENSE("Расход", requiresMoney = true),
    VISIT("Посещение врача"), TEST("Обследование"), MEDICATION("Назначение врача"),
    VACCINE("Прививка", recurring = true), VET("Ветеринар"), CARE("Уход", recurring = true),
    WEIGHT("Взвешивание", "кг", 3), FOOD("Корм"), NOTE("Заметка");

    val cumulative get() = unit != null && this != FUEL && this != WEIGHT
    val vehicleService get() = this == OIL || this == SERVICE
}

fun tools(kind: Kind?): List<Tool> = run {
    when (kind?.section) {
        Section.HOME -> buildList {
            add(ELECTRIC)
            if (kind != Kind.GARAGE && kind != Kind.LAND) addAll(listOf(COLD, HOT, GAS, FILTER))
            if (kind in listOf(Kind.LAND, Kind.COTTAGE, Kind.HOUSE)) add(GARDEN)
            addAll(listOf(UTILITY, REPAIR, NOTE))
        }
        Section.VEHICLE -> if (kind == Kind.TRAILER) listOf(REPAIR, NOTE)
            else listOf(OIL, SERVICE, FUEL, MILEAGE, REPAIR, NOTE)
        Section.HEALTH -> listOf(VISIT, TEST, MEDICATION, NOTE)
        Section.PET -> listOf(VACCINE, VET, WEIGHT, CARE, FOOD, NOTE)
        else -> listOf(EXPENSE, INCOME)
    }
}

internal fun decimal(value: String, scale: Int): Long? {
    val clean = value.trim().replace(',', '.')
    if (!Regex("""[0-9]{1,10}(\.[0-9]{1,3})?""").matches(clean)) return null
    return runCatching { BigDecimal(clean).movePointRight(scale).longValueExact() }.getOrNull()
}

internal fun formatValue(value: Long, scale: Int) =
    BigDecimal.valueOf(value, scale).stripTrailingZeros().toPlainString().replace('.', ',')

internal fun rub(value: Long) = formatValue(value, 2) + " ₽"

internal fun validate(fact: AreaFact, tool: Tool) {
    require(fact.title.isNotBlank() && fact.title.length <= 200)
    require(LocalDate.ofEpochDay(fact.onDay) in LocalDate.of(1900, 1, 1)..LocalDate.now())
    require(fact.amount?.let { it in 1..999_999_999_999L } ?: !tool.requiresMoney)
    require(fact.reading?.let { tool.unit != null && it >= (if (tool.cumulative) 0L else 1L) } ?: (tool.unit == null))
    require(fact.distance?.let { tool.vehicleService && it in 1..9_999_999L } != false)
    require(fact.months?.let { tool.recurring && it in 1..600 } != false)
}

internal fun validReading(fact: AreaFact, others: List<AreaFact>): Boolean {
    val value = fact.reading ?: return true
    val unit = Tool.valueOf(fact.preset).unit
    return others.filter {
        it.id != fact.id && it.assetId == fact.assetId && !it.deleted && it.reading != null &&
            (it.preset == fact.preset || unit == "км" && Tool.valueOf(it.preset).unit == unit)
    }.all {
        when {
            it.onDay < fact.onDay -> it.reading!! <= value
            it.onDay > fact.onDay -> it.reading!! >= value
            else -> true
        }
    }
}

data class AreaDeadline(val assetId: String, val label: String, val date: LocalDate?, val km: Long?)

fun deadlines(facts: List<AreaFact>): List<AreaDeadline> = facts.asSequence()
    .filter { !it.deleted && it.assetId != null && Tool.valueOf(it.preset).recurring }
    .groupBy { it.assetId!! to Tool.valueOf(it.preset) }.mapNotNull { (key, rows) ->
        val (assetId, tool) = key
        if (tool.vehicleService) {
            val rule = if (tool == Tool.OIL) ServiceRule.OIL_CHANGE else ServiceRule.MAINTENANCE
            val service = ServiceKey(assetId, rule)
            val result = ServiceEffects.project(service, rows.map {
                ServiceFact(it.id, it.revision, service, LocalDate.ofEpochDay(it.onDay),
                    Instant.ofEpochMilli(it.created), it.amount, odometerKm = it.reading,
                    intervalKm = it.distance, intervalMonths = it.months)
            })
            result.deadline?.let { AreaDeadline(assetId, tool.label, it.on, it.atKm) }
        } else {
            val latest = rows.maxWith(compareBy({ it.onDay }, { it.created }, { it.id }))
            latest.months?.let {
                AreaDeadline(assetId, tool.label, LocalDate.ofEpochDay(latest.onDay).plusMonths(it.toLong()), null)
            }
        }
    }.sortedBy { it.date ?: LocalDate.MAX }


/** Deltas between chronological readings for the same meter. Never combine different assets or resources. */
internal fun consumption(rows: List<AreaFact>): Map<String, Long> {
    val result = mutableMapOf<String, Long>()
    val last = mutableMapOf<Pair<String, String>, Long>()
    for (item in rows.asReversed()) {
        val owner = item.assetId ?: continue
        val value = item.reading ?: continue
        if (Tool.valueOf(item.preset) !in setOf(ELECTRIC, GAS, COLD, HOT)) continue
        val previous = last.put(owner to item.preset, value) ?: continue
        if (value >= previous) result[item.id] = value - previous
    }
    return result
}
