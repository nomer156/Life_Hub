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
    fun date(i: Int) = data[i]?.let { LocalDate.parse(text(i)) }
    id(0)
    when (table) {
        "entries" -> {
            require(text(1).length in 1..600)
            require(text(2) in setOf("TASK", "REMINDER", "SHOPPING", "EVENT", "EVENT_ALERT"))
            number(3)
            flag(5)
            date(6)
            for (i in listOf(4, 7)) if (data[i] != null) number(i)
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
