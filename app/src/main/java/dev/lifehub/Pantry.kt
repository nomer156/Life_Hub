package dev.lifehub

import dev.lifehub.storage.Entry
import dev.lifehub.storage.PlannerStateDao
import java.time.LocalDate

internal fun validatePantry(fields:Map<String,String>) {
    fields.forEach { (key,value) ->
        when {
            key.startsWith("stock") -> require(key.drop(5).toInt() in foods.indices && value.toInt() in 1..999999)
            key.startsWith("expiry") -> {
                val i=key.drop(6).toInt()
                require(i in foods.indices && fields.containsKey("stock$i") && LocalDate.parse(value).year in 1900..9999)
            }
            else -> error("Unknown stock field")
        }
    }
}

internal fun Map<String,String>.pantryValues():Map<String,String> = buildMap {
    for(i in foods.indices) {
        val n=this@pantryValues["stock$i"]?.toIntOrNull() ?: 0
        if(n>0) {
            put("stock$i",n.toString())
            this@pantryValues["expiry$i"]?.let { put("expiry$i",it) }
        }
    }
}

internal fun Map<String,String>.stockFor(i:Int,today:LocalDate):Int {
    val expires=this["expiry$i"]?.let(LocalDate::parse)
    return if(expires!=null && expires<today) 0 else this["stock$i"]?.toIntOrNull() ?: 0
}

// Before beta.7, quantities were part of the one active meal plan.
internal suspend fun PlannerStateDao.readPantry():Map<String,String> =
    read("pantry")?.values() ?: read("menu")?.values()?.pantryValues().orEmpty()

// Called inside a database transaction. Avoid resurrecting quantities from an older menu.
internal suspend fun PlannerStateDao.writePantry(values:Map<String,String>) {
    val before=read("menu")?.values()
    if(before!=null && before.keys.any { it.startsWith("stock") }) {
        save("menu",before.filterKeys { !it.startsWith("stock") })
    }
    val cleaned=values.pantryValues()
    if(cleaned.isEmpty()) remove("pantry") else save("pantry",cleaned)
}

internal fun Entry.canStock() = kind=="SHOPPING" && !stocked && foodIndex!=null && foodUnits!=null

internal fun addGroceries(fields:Map<String,String>,items:List<Entry>,today:LocalDate):Map<String,String> {
    val updated=fields.toMutableMap()
    for(item in items.filter { it.canStock() }) {
        val i=requireNotNull(item.foodIndex)
        val count=requireNotNull(item.foodUnits)
        require(i in foods.indices && count in 1..999999)
        val current=updated["stock$i"]?.toIntOrNull() ?: 0
        // Do not merge a fresh purchase with an expired batch.
        require(updated.stockFor(i,today)==current && current+count<=999999) { "stock-conflict" }
        updated["stock$i"]=(current+count).toString()
    }
    return updated
}

internal fun consumeDish(fields:Map<String,String>,index:Int,today:LocalDate): Map<String,String> {
    val dish=allDishes.getValue(fields.getValue("meal$index"))
    val people=fields.getValue("people").toInt()
    val updated=fields.toMutableMap()
    for((i,amount) in dish.parts) {
        val left=fields.stockFor(i,today)-amount*people
        require(left>=0 && fields["ban$i"]!="1")
        if(left==0) {
            updated.remove("stock$i")
            updated.remove("expiry$i")
        } else updated["stock$i"]=left.toString()
    }
    updated["done$index"]="1"
    return updated
}

internal fun validateCooked(name:String,values:Map<String,String>) {
    val parts=name.split('/')
    require(parts.size==3 && parts[0]=="cooked")
    val date=LocalDate.parse(parts[1])
    val slot=parts[2].toInt()
    require(slot in 0..2 && date.year in 1900..9999 && name=="cooked/$date/$slot")
    require(values.size==2 && values.getValue("people").toInt() in 1..20)
    require(mealChoices(slot).any { it.name==values["dish"] })
}

// An early expiry can cover only portions planned on or before that date.
internal fun stockForWeek(meals:List<Dish>,people:Int,stock:List<Int>,until:List<Int>,cooked:Set<Int>):List<Int> {
    if(until.all { it>=7 }) return stock
    return foods.indices.map { i ->
        if(stock[i]==0 || until[i]>=7) stock[i] else minOf(stock[i],meals.indices.sumOf { slot ->
            if(slot in cooked || slot/3>=until[i]) 0 else (meals[slot].parts[i] ?: 0)*people
        })
    }
}
