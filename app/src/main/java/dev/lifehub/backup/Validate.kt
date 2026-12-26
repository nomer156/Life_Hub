package dev.lifehub.backup

import dev.lifehub.areas.*
import java.time.LocalDate
import java.util.UUID

/** An authenticated but malformed import must not poison future reads. */
internal fun validateRow(table: String, data: Array<Any?>, files: Map<String, String>) {
    fun text(i: Int) = data[i] as String
    fun id(i: Int) = require(UUID.fromString(text(i)).toString() == text(i))
    fun number(i: Int) = data[i] as Long
    fun flag(i: Int) = require(number(i) in 0..1)
    fun date(i: Int) = data[i]?.let { LocalDate.parse(text(i)).also { require(it.year in 1..9999) } }
    if (table != "home_options") id(0)
    when (table) {
        "home_options" -> {
            Section.valueOf(text(0))
            require(number(1) in 0L..Section.entries.size.toLong())
        }
        "money_plans" -> {
            require(number(4) in 0..120L)
            flag(6)
            MoneyPlan(text(0),text(1),number(2),number(3),number(4).toInt(),text(5),number(6) == 1L).checkValues()
        }
        "entries" -> {
            if (data.size == 9 && data[8] != null) id(8)
            require(text(1).isNotBlank() && text(1).length <= 600)
            require(text(2) in setOf("TASK", "REMINDER", "SHOPPING", "EVENT", "EVENT_ALERT"))
            number(3)
            flag(5)
            date(6)
            for (i in listOf(4, 7)) if (data[i] != null) {
                val instant = java.time.Instant.ofEpochMilli(number(i))
                require(instant.atZone(java.time.ZoneOffset.UTC).year in 1..9999)
            }
            // Alpha quick capture stored both the instant and its local day. The instant wins.
            if (text(2) in setOf("REMINDER", "EVENT_ALERT")) require(data[4] != null)
            if (data[7] != null) require(text(2) in setOf("REMINDER", "EVENT_ALERT"))
        }
        "area_assets" -> {
            require(text(1).length in 1..80)
            Kind.valueOf(text(2))
            flag(3)
        }
        "area_facts" -> {
            if (data[1] != null) id(1)
            val tool = Tool.valueOf(text(2))
            require(text(3).length in 1..200)
            require(LocalDate.ofEpochDay(number(4)).year in 1900..9999)
            if (data[5] != null) require(number(5) in 1..999_999_999_999L)
            if (data[6] != null) require(number(6) in 0..99_999_999_999_999_999L)
            if (data[7] != null) require(tool.recurring && number(7) in 1..600L)
            if (data[8] != null) require(tool.vehicleService && number(8) in 1..9_999_999L)
            number(9)
            require(number(10) in 1 until Long.MAX_VALUE)
            flag(11)
            if (data[8] != null) require(data[6] != null)
            if (data.size == 19) {
                require(text(12).length <= 60 && text(13).length <= 80)
                if (data[14] != null) require(LocalDate.ofEpochDay(number(14)).year in 1900..9999)
                if (data[15] != null) require(number(15) in 0L..999_999_999L)
                flag(16)
                if (data[17] != null) { id(17); LocalDate.ofEpochDay(number(18)) }
            }
        }
        "document_details" -> {
            require(files[text(0)] == text(1))
            require((date(2) ?: LocalDate.MIN) <= (date(3) ?: LocalDate.MAX))
            text(4).split(',').filter { it.isNotBlank() }.forEach { require(UUID.fromString(it).toString() == it) }
            if (data.size == 7) { flag(5); flag(6) }
        }
        else -> error("Unknown record type")
    }
}
