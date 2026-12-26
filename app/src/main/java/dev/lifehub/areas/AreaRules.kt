package dev.lifehub.areas

import dev.lifehub.domain.*
import dev.lifehub.areas.Tool.*
import java.math.BigDecimal
import java.math.RoundingMode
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
    APPLIANCE("Техника", recurring = true), POLICY("Страховка", recurring = true),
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
            addAll(listOf(UTILITY, REPAIR, APPLIANCE, NOTE))
        }
        Section.VEHICLE -> if (kind == Kind.TRAILER) listOf(REPAIR, POLICY, NOTE)
            else listOf(OIL, SERVICE, FUEL, MILEAGE, REPAIR, POLICY, NOTE)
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

/** Stored currency is kopecks, volume is millilitres. Only round the displayed unit price. */
internal fun AreaFact.pricePerLitre(): Long? {
    val cost = amount ?: return null
    val volume = reading?.takeIf { it > 0 } ?: return null
    if (preset != FUEL.name) return null
    return BigDecimal.valueOf(cost).movePointRight(3)
        .divide(BigDecimal.valueOf(volume), 0, RoundingMode.HALF_UP).longValueExact()
}

internal fun validate(fact: AreaFact, tool: Tool) {
    require(fact.title.isNotBlank() && fact.title.length <= 200)
    require(LocalDate.ofEpochDay(fact.onDay) in LocalDate.of(1900, 1, 1)..LocalDate.now())
    require(fact.amount?.let { it in 1..999_999_999_999L } ?: !tool.requiresMoney)
    require(fact.reading?.let { tool.unit != null && it >= (if (tool.cumulative) 0L else 1L) } ?: (tool.unit == null))
    require(fact.category.length <= 60 && fact.track.length <= 80)
    require(fact.odometer == null || tool == FUEL && fact.odometer in 0..999_999_999L)
    require(!fact.fullTank || fact.odometer != null)
    require(fact.expiry == null || tool in setOf(POLICY, APPLIANCE) && fact.expiry in fact.onDay..LocalDate.of(9999,12,31).toEpochDay())
    require(tool != POLICY || fact.expiry != null)
    require(fact.distance?.let { tool.vehicleService && it in 1..9_999_999L } != false)
    require(fact.months?.let { tool.recurring && it in 1..600 } != false)
}

internal fun validReading(fact: AreaFact, others: List<AreaFact>): Boolean {
    val unit = Tool.valueOf(fact.preset).unit
    val km = unit == "км" || fact.odometer != null
    val value = if (km) fact.kmReading() else fact.reading
    if (value == null) return true
    return others.all { other ->
        if (other.id == fact.id || other.assetId != fact.assetId || other.deleted) return@all true
        val before = if (km) other.kmReading() else other.reading?.takeIf {
            other.preset == fact.preset && other.track.equals(fact.track, true)
        }
        val order = compareValuesBy(other, fact, { it.onDay }, { it.created })
        before == null || when {
            order < 0 -> before <= value
            order > 0 -> before >= value
            else -> true
        }
    }
}

internal fun AreaFact.kmReading() = if (Tool.valueOf(preset).unit == "км") reading else odometer

/** Litres since the previous full tank, including partial fills. */
internal fun fuelUsage(rows: List<AreaFact>): Map<String, String> {
    val result = mutableMapOf<String, String>()
    rows.filter { !it.deleted && it.preset == FUEL.name && it.assetId != null }
        .groupBy { it.assetId }.values.forEach { fills ->
            var last: Long? = null
            var previous: Long? = null
            var consistent = true
            var litres = 0.0
            for (record in fills.sortedWith(compareBy({ it.onDay }, { it.created }, { it.id }))) {
                litres += (record.reading ?: 0L) / 1000.0
                record.odometer?.let { km ->
                    if (previous?.let { it > km } == true) consistent = false
                    previous = km
                }
                if (!record.fullTank) continue
                val distance = record.odometer?.let { current -> last?.let { current - it } }
                if (consistent && distance != null && distance > 0) {
                    result[record.id] = String.format(java.util.Locale.forLanguageTag("ru"), "%.1f л/100 км", litres * 100 / distance)
                }
                litres = 0.0
                last = record.odometer
                consistent = true
            }
        }
    return result
}

data class AreaDeadline(val assetId: String, val label: String, val date: LocalDate?, val km: Long?)

fun deadlines(facts: List<AreaFact>): List<AreaDeadline> = facts.asSequence()
    .filter { !it.deleted && it.assetId != null && Tool.valueOf(it.preset).recurring }
    .groupBy { Triple(it.assetId!!, Tool.valueOf(it.preset), it.track.lowercase()) }.mapNotNull { (key, rows) ->
        val (assetId, tool) = key
        if (tool.vehicleService) {
            val rule = if (tool == Tool.OIL) ServiceRule.OIL_CHANGE else ServiceRule.MAINTENANCE
            val service = ServiceKey(assetId, rule)
            val result = ServiceEffects.project(service, rows.map {
                ServiceFact(it.id, it.revision, service, LocalDate.ofEpochDay(it.onDay),
                    Instant.ofEpochMilli(it.created), it.amount, odometerKm = it.reading,
                    intervalKm = it.distance, intervalMonths = it.months)
            })
            result.deadline?.let {
                val latest = rows.maxWith(compareBy({ it.onDay }, { it.created }, { it.id }))
                val label = listOf(tool.label, latest.track).filter(String::isNotEmpty).joinToString(" · ")
                AreaDeadline(assetId, label, it.on, it.atKm)
            }
        } else {
            val latest = rows.maxWith(compareBy({ it.onDay }, { it.created }, { it.id }))
            val end = latest.expiry ?: latest.months?.let { LocalDate.ofEpochDay(latest.onDay).plusMonths(it.toLong()).toEpochDay() }
            end?.let {
                val label = listOf(tool.label, latest.track).filter(String::isNotEmpty).joinToString(" · ")
                AreaDeadline(assetId, label, LocalDate.ofEpochDay(it), null)
            }
        }
    }.sortedBy { it.date ?: LocalDate.MAX }


/** Deltas between chronological readings for the same meter. Never combine different assets or resources. */
internal fun consumption(rows: List<AreaFact>): Map<String, Long> {
    val result = mutableMapOf<String, Long>()
    val last = mutableMapOf<Pair<String, String>, Long>()
    val meters = setOf(ELECTRIC, GAS, COLD, HOT)
    for (item in rows.asReversed()) {
        if (item.deleted) continue
        val owner = item.assetId ?: continue
        val value = item.reading ?: continue
        if (Tool.valueOf(item.preset) !in meters) continue
        val previous = last.put(owner to (item.preset + ":" + item.track.lowercase()), value) ?: continue
        if (value >= previous) result[item.id] = value - previous
    }
    return result
}
