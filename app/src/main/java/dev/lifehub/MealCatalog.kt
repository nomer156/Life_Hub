package dev.lifehub

import android.content.Context
import dev.lifehub.areas.decimal
import java.net.URI
import java.time.LocalDate

internal val chains = listOf("Пятёрочка", "Чижик", "Перекрёсток")
internal val zones = listOf("Москва", "МО")
private val catalogFiles = listOf("pyat","chizh","perek")
private val catalogHosts = listOf("5ka.ru","chizhik.club","perekrestok.ru")
internal typealias Catalog = Map<Int,List<Offer>>

internal fun Context.mealCatalogs(): List<Catalog> = catalogFiles.mapIndexed { chain,file ->
    assets.open("${file}_official.tsv").bufferedReader().useLines { lines ->
        lines.filter(String::isNotBlank).map { line ->
            val t = line.trimStart('\uFEFF').split('\t')
            require(t.size == 7)
            val index = t[0].toInt()
            val url = URI(t[6])
            require(index in foods.indices && url.scheme == "https" && url.host.removePrefix("www.") == catalogHosts[chain])
            val size = t[1].toInt()
            val price = t[2].toLong()
            require(size in 1..99999 && price in 1..9_999_999L)
            index to Offer(size,price,t[3],t[4],t[5],t[6],
                weighted = size == 1000 && foods[index].unit == "г" && "за кг" in t[3])
        }.groupBy({it.first},{it.second})
    }
}

internal fun Offer.code() = "$size/$title"

internal fun choices(catalog: Catalog, prefix: String, fields: Map<String,String>): List<ProductChoice> =
    foods.mapIndexed { i,f ->
        val key = "$prefix$i."
        val found = catalog[i].orEmpty()
        val manual = fields[key+"price"]
        val selected = fields[key+"pick"]
        val offers = when {
            manual != null -> listOf(Offer(fields[key+"size"]?.toIntOrNull() ?: f.pack,
                decimal(manual,2)?.takeIf { it > 0 },"Своя цена", weighted=fields[key+"weight"]=="1"))
            selected != null -> found.filter { it.code() == selected }
            else -> found
        }
        ProductChoice(offers.ifEmpty { listOf(Offer(f.pack,null,"Нет цены")) }, fields[key+"off"] == "1", fields["ban$i"]=="1")
    }

private val itemField = Regex("""[01]\.[012]\.(\d{1,2})\.(pick|size|price|off|weight)""")
internal fun validateMealPlan(fields: Map<String,String>) {
    require(fields.getValue("people").toInt() in 1..20)
    require((decimal(fields.getValue("budget"),2) ?: 0) in 1..999_999_999L)
    require(fields.getValue("zone") in zones && fields.getValue("shop") in chains)
    require(LocalDate.parse(fields.getValue("start")).year in 1900..9998)
    repeat(21) { i -> require(mealChoices(i).any { it.name == fields["meal$i"] }) }
    fields.forEach { (key,value) ->
        when {
            key in setOf("shop","zone","budget","people","start") -> Unit
            key.startsWith("meal") -> require(key.drop(4).toInt() in 0..20)
            key=="batch" -> require(value in setOf("1","2","3"))
            key.startsWith("ban") -> require(key.drop(3).toInt() in foods.indices && value=="1")
            key.startsWith("stock") -> require(key.drop(5).toInt() in foods.indices && value.toInt() in 0..999999)
            else -> {
                val match = requireNotNull(itemField.matchEntire(key))
                val index = match.groupValues[1].toInt()
                require(index in foods.indices)
                when (match.groupValues[2]) {
                    "pick" -> require(value.isNotBlank())
                    "size" -> require(value.toInt() in 1..99999)
                    "price" -> require(value.isEmpty() || (decimal(value,2) ?: 0) in 1..9_999_999L)
                    "off" -> require(value == "1")
                    "weight" -> require(value == "1" && foods[index].unit == "г" && fields[key.removeSuffix("weight")+"size"]=="1000")
                }
            }
        }
    }
}
