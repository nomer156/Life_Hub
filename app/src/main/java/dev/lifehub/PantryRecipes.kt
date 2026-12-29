package dev.lifehub

import dev.lifehub.areas.dayFormat
import dev.lifehub.areas.rub
import dev.lifehub.storage.Entry
import java.time.LocalDate

internal fun MealBill.shoppingEntries(list: String): List<Entry> = buying.map { line ->
    val food = foods[line.index]
    val title = when {
        line.offer.url.isBlank() -> food.name
        line.offer.title.startsWith(food.name, true) -> line.offer.title
        else -> food.name + " · " + line.offer.title
    }
    Entry(title = title, kind = "SHOPPING", shoppingList = list, quantity = line.quantity, estimate = line.cost,
        foodIndex = line.index, foodUnits = line.need + line.surplus)
}

internal val mealLabels = listOf("Завтрак", "Обед", "Ужин")

internal data class RecipeIdea(
    val dish: Dish, val bill: MealBill, val useSoon: List<Int>, val firstExpiry: LocalDate?
) {
    val ready get() = bill.buying.isEmpty()
    val slots get() = if (dish in breakfastChoices) listOf(0) else listOf(1, 2)
    fun listName(today: LocalDate) = (today.format(dayFormat) + " · " + dish.name).take(40)
}

/** A suggestion must use at least one product actually on hand. No unknown price is treated as zero. */
internal fun recipeIdeas(
    pantry: Map<String, String>, prices: List<ProductChoice>, today: LocalDate, people: Int
): List<RecipeIdea> {
    require(people in 1..20)
    val stock = foods.indices.map { pantry.stockFor(it, today) }
    val dates = foods.indices.map { i ->
        if (stock[i] == 0) null else pantry["expiry$i"]?.let(LocalDate::parse)
    }
    return allDishes.values.mapNotNull { dish ->
        val inputs = dish.parts.keys
        if (inputs.any { prices[it].banned } || inputs.none { stock[it] > 0 }) return@mapNotNull null
        val cart = bill(listOf(dish), people, prices, stock)
        if (cart.unavailable || cart.buying.size > 2) return@mapNotNull null
        val soon = inputs.filter { (dates[it] ?: LocalDate.MAX) <= today.plusDays(3) }.sortedBy { dates[it] }
        val first = soon.firstOrNull()?.let { dates[it] }
        RecipeIdea(dish, cart, soon.filter { dates[it] == first }, first)
    }.sortedWith(compareBy<RecipeIdea>({ it.firstExpiry ?: LocalDate.MAX }, { -it.useSoon.size },
        { it.bill.buying.size }, { it.bill.missing }, { it.bill.total }, { it.dish.name }))
}

internal data class PantryAction(
    val date: LocalDate, val idea: RecipeIdea, val portions: Int, val slot: Int?
) {
    val list get() = idea.listName(date)
    fun checkValues() {
        require(portions in 1..20 && date == LocalDate.now())
        if (slot != null) require(idea.ready && slot in idea.slots)
        else require(!idea.ready && !idea.bill.unavailable && list.length in 1..40)
    }
}

/** Substitution changes package counts across the week, including products shared with other days. */
internal fun alternatives(
    index: Int, meals: List<Dish>, prices: List<ProductChoice>, people: Int, stock: List<Int>,
    until: List<Int>, done: Set<Int>,
): List<Pair<Dish, MealBill>> {
    if (index in done) return emptyList()
    return mealChoices(index).mapNotNull { dish ->
        if (dish == meals[index] || dish.parts.keys.any { prices[it].banned }) return@mapNotNull null
        val week = meals.toMutableList().apply { set(index, dish) }
        val remaining = week.filterIndexed { i, _ -> i !in done }
        val use = stockForWeek(week, people, stock, until, done)
        val next = bill(remaining, people, prices, use)
        if (next.buying.any { it.excluded && it.index in dish.parts }) return@mapNotNull null
        dish to next
    }.sortedWith(compareBy({ it.second.missing }, { it.second.total }, { it.first.name }))
}

internal fun MealBill.comparison(before: MealBill): String {
    if (unavailable) return "В других блюдах есть недоступные продукты"
    if (missing > 0) return "Учтено ${rub(total)} · без цены $missing"
    val amount = "≈ " + rub(total)
    return when {
        before.missing != 0 -> amount + " · все цены известны"
        before.total == total -> amount + " · без изменений"
        before.total > total -> amount + " · дешевле на " + rub(before.total - total)
        else -> amount + " · дороже на " + rub(total - before.total)
    }
}
