package dev.lifehub

import kotlin.random.Random

internal data class Food(val name: String, val unit: String, val pack: Int)
internal data class Dish(val name: String, val parts: Map<Int, Int>, val steps: String)

// Порядок задаёт индексы продуктов в рецептах, ценах и остатках.
private enum class Product(val food: Food) {
    OATS(Food("Хлопья овсяные", "г", 400)),
    MILK(Food("Молоко", "мл", 900)),
    APPLE(Food("Яблоки", "г", 1000)),
    EGG(Food("Яйца", "шт", 10)),
    CURD(Food("Творог", "г", 200)),
    RICE(Food("Рис", "г", 900)),
    BUCK(Food("Гречка", "г", 800)),
    PASTA(Food("Макароны", "г", 450)),
    CHICKEN(Food("Куриное филе", "г", 500)),
    POTATO(Food("Картофель", "г", 1000)),
    CARROT(Food("Морковь", "г", 500)),
    ONION(Food("Лук", "г", 500)),
    CABBAGE(Food("Капуста", "г", 1000)),
    LENTIL(Food("Чечевица красная", "г", 450)),
    OIL(Food("Масло растительное", "мл", 900)),
    TOMATO(Food("Томаты протёртые", "г", 500)),
    CHEESE(Food("Сыр полутвёрдый", "г", 200)),
    BANANA(Food("Бананы", "г", 1000)),
    CREAM(Food("Сметана", "г", 300)),
    FLOUR(Food("Мука пшеничная", "г", 1000)),
    SUGAR(Food("Сахар", "г", 1000)),
    BUTTER(Food("Масло сливочное", "г", 180)),
    CUCUMBER(Food("Огурцы", "г", 1000)),
    FRESH(Food("Помидоры", "г", 1000)),
    BREAD(Food("Хлеб", "г", 400)),
    MINCE(Food("Фарш мясной", "г", 400)),
    FISH(Food("Филе белой рыбы", "г", 400)),
    SQUASH(Food("Кабачок", "г", 1000)),
    KEFIR(Food("Кефир", "мл", 900)),
    BEANS(Food("Фасоль консервированная", "г", 400)),
    YOGURT(Food("Йогурт натуральный", "г", 150)),
    CORN(Food("Кукуруза консервированная", "г", 340));

    companion object {
        private fun dish(name: String, steps: String, vararg parts: Pair<Product, Int>) =
            Dish(name, parts.associate { it.first.ordinal to it.second }, steps)

        val breakfasts = listOf(
            dish("Тёплый тост с бананом и творогом", "Подсушите хлеб. Разомните половину банана с творогом, намажьте тост и добавьте оставшиеся ломтики.",
                BANANA to 140, CURD to 120, BREAD to 65),
            dish("Яблоко с йогуртом и бананом", "Нарежьте фрукты, перемешайте с йогуртом. Подавайте с поджаренным хлебом.",
                APPLE to 120, BANANA to 130, YOGURT to 140, BREAD to 55),
            dish("Рис с печёным яблоком", "Сварите рис на воде. Запеките нарезанное яблоко и подайте с рисом и йогуртом.",
                RICE to 70, APPLE to 150, YOGURT to 100),
            dish("Блинчики со сметаной", "Венчиком смешайте яйцо, молоко, сахар и муку. Выпекайте тонкие блины на смазанной сковороде с двух сторон. Добавьте сметану.",
                FLOUR to 80, MILK to 170, EGG to 1, SUGAR to 10, OIL to 6, CREAM to 35),
            dish("Тост с сыром и огурцом", "Запеките сыр на ломтиках хлеба. Сверху разложите свежий огурец, подайте с кефиром.",
                CHEESE to 55, BREAD to 90, CUCUMBER to 90, KEFIR to 200),
            dish("Творог с банановым кремом", "Разомните банан со сметаной и добавьте к творогу.",
                CURD to 160, BANANA to 150, CREAM to 30),
            dish("Тёплая гречка с сыром", "Сварите крупу, добавьте масло и тёртый сыр. Закройте крышку на минуту.",
                BUCK to 80, BUTTER to 10, CHEESE to 40),
            dish("Овсянка с яблоком", "Сварите хлопья в молоке по инструкции. Добавьте тёртое яблоко.",
                OATS to 65, MILK to 220, APPLE to 100),
            dish("Творог с печёным яблоком", "Нарежьте яблоко и запеките до мягкости. Подайте с творогом.",
                APPLE to 150, CURD to 180),
            dish("Молочная рисовая каша", "Отварите рис до полуготовности. Добавьте молоко и томите до мягкости.",
                RICE to 65, MILK to 250),
            dish("Омлет с томатами", "Прогрейте томаты в масле. Добавьте взбитые яйца с молоком и готовьте под крышкой до полного схватывания.",
                EGG to 2, TOMATO to 100, OIL to 5, MILK to 50),
            dish("Гречка с яйцом", "Отварите гречку. Смешайте с нарезанным яйцом вкрутую и маслом.",
                BUCK to 80, EGG to 1, OIL to 5),
            dish("Творожная запеканка", "Смешайте всё, дайте хлопьям набухнуть. Запекайте при 180 °C до плотной середины.",
                CURD to 150, OATS to 35, EGG to 1),
            dish("Овсяные оладьи", "Измельчите хлопья, смешайте с яйцом и тёртым яблоком. Обжарьте тонкие оладьи с двух сторон до готовности.",
                OATS to 60, APPLE to 120, EGG to 1, OIL to 8),
            dish("Рисовая каша с бананом", "Промойте рис, отварите на воде почти до мягкости. Влейте молоко, потомите до загустения. Разомните банан в готовой каше.",
                RICE to 65, MILK to 180, BANANA to 110),
            dish("Тёплые бутерброды с яблоком", "Смешайте творог со сметаной. Нанесите на хлеб, разложите тонкие ломтики яблока и подрумяньте под грилем.",
                BREAD to 85, APPLE to 100, CURD to 95, CREAM to 15),
            dish("Овсянка с бананом и йогуртом", "Сварите хлопья на воде. Дайте каше немного остыть, вмешайте натуральный йогурт. Добавьте кружки банана.",
                OATS to 65, BANANA to 90, YOGURT to 90),
            dish("Сырные гренки", "Взбейте яйцо с молоком. Обмакните хлеб, подрумяньте на сливочном масле с обеих сторон до полной готовности яйца. Добавьте сыр и накройте крышкой на минуту.",
                BREAD to 100, EGG to 1, MILK to 45, BUTTER to 10, CHEESE to 25)
        )

        val mains = listOf(
            dish("Тёплый рис с фасолью и кукурузой", "Сварите рис. Прогрейте консервы с небольшим количеством заливки, смешайте с рисом.",
                RICE to 85, BEANS to 150, CORN to 75),
            dish("Паста с творогом", "Сварите макароны, добавьте творог и сметану. Размешайте с ложкой горячего отвара.",
                PASTA to 100, CURD to 110, CREAM to 35),
            dish("Крем-суп из красной чечевицы", "Разварите чечевицу, разомните и добавьте сметану. Подайте с сухими гренками.",
                LENTIL to 95, CREAM to 35, BREAD to 65),
            dish("Рисовая запеканка с яблоками", "Сварите густую рисовую кашу на молоке с водой. Выложите слоями с творогом и яблоком. Запеките до мягкости яблока.",
                RICE to 85, MILK to 180, CURD to 100, APPLE to 130),
            dish("Суп с макаронами и фасолью", "Сварите макароны в небольшом количестве воды, добавьте фасоль с заливкой и прогрейте. Подавайте с хлебом.",
                PASTA to 75, BEANS to 170, BREAD to 50),
            dish("Чечевица с рисом и йогуртом", "Сварите рис и чечевицу отдельно, смешайте. Добавьте ложку йогурта при подаче.",
                RICE to 70, LENTIL to 65, YOGURT to 65),
            dish("Тефтели с гречкой", "Сформируйте небольшие шарики из фарша, потушите в томатах до полной готовности мяса. Отдельно сварите гречку.",
                MINCE to 150, TOMATO to 120, BUCK to 85),
            dish("Рыба с кабачками", "Нарежьте кабачки, уложите на них рыбное филе, смажьте сметаной. Запеките до полной готовности. Подайте с отварным рисом.",
                FISH to 170, SQUASH to 180, CREAM to 35, RICE to 70),
            dish("Салат с курицей и сухариками", "Отварите курицу до готовности, нарежьте вместе с овощами. Заправьте йогуртом и добавьте подсушенные кубики хлеба.",
                CHICKEN to 140, FRESH to 100, CUCUMBER to 100, YOGURT to 45, BREAD to 75),
            dish("Паста с мясным соусом", "Обжарьте фарш до полной готовности, добавьте томаты и тушите до загустения. Соедините с отварной пастой и сыром.",
                PASTA to 90, MINCE to 120, TOMATO to 110, CHEESE to 25),
            dish("Рыба с картофельным пюре", "Запеките филе до полной готовности. Разомните отварной картофель с маслом и горячим молоком.",
                FISH to 160, POTATO to 260, BUTTER to 10, MILK to 50),
            dish("Курица с рисом и огурцом", "Отварите филе до готовности и разберите на волокна. Выложите на рис вместе с огурцом. Добавьте йогурт.",
                CHICKEN to 140, RICE to 95, CUCUMBER to 110, YOGURT to 50),
            dish("Куриный суп с рисом", "Сварите филе в воде до готовности. Нарежьте, верните в бульон с рисом и овощами. Варите до мягкости.",
                CHICKEN to 120, RICE to 45, POTATO to 100, CARROT to 50, ONION to 30),
            dish("Гречка с курицей", "Обжарьте кусочки филе с луком на масле. Добавьте крупу и воду. Тушите до готовности курицы и гречки.",
                BUCK to 85, CHICKEN to 140, ONION to 40, OIL to 10),
            dish("Чечевичный суп-пюре", "Залейте всё водой, сварите до мягкости и измельчите блендером.",
                LENTIL to 85, CARROT to 80, POTATO to 120, ONION to 30),
            dish("Паста с чечевичным соусом", "Сварите чечевицу, прогрейте с томатами и добавьте к отварным макаронам.",
                PASTA to 90, LENTIL to 50, TOMATO to 120),
            dish("Тушёная капуста с курицей", "Обжарьте филе на масле. Добавьте нашинкованные овощи и немного воды. Тушите до готовности мяса.",
                CHICKEN to 140, CABBAGE to 250, CARROT to 60, OIL to 12),
            dish("Картофельное пюре с яйцами", "Разомните варёный картофель с горячим молоком. Подайте с яйцами вкрутую.",
                POTATO to 280, MILK to 70, EGG to 2),
            dish("Рис с овощами и яйцом", "Потушите лук и морковь на масле, добавьте отварной рис. Вмешайте яйца и обжарьте до полного схватывания.",
                RICE to 85, EGG to 2, CARROT to 70, ONION to 35, OIL to 10),
            dish("Щи с чечевицей", "Нашинкуйте овощи, залейте водой, добавьте чечевицу. Варите до мягкости, добавьте томаты и доведите до кипения.",
                CABBAGE to 150, LENTIL to 70, POTATO to 150, TOMATO to 70),
            dish("Паста с курицей", "Потушите кусочки филе с томатами и луком до полной готовности. Смешайте с отварными макаронами.",
                PASTA to 90, CHICKEN to 130, TOMATO to 120, ONION to 30),
            dish("Гречка с овощами", "Потушите нарезанные овощи на масле с небольшим количеством воды. Смешайте с готовой гречкой.",
                BUCK to 95, CARROT to 70, CABBAGE to 150, ONION to 35, OIL to 15),
            dish("Курица с картофелем", "Перемешайте кусочки филе и овощей с маслом. Запеките при 190 °C до полной готовности курицы и картофеля.",
                POTATO to 250, CHICKEN to 140, CARROT to 70, OIL to 10),
            dish("Рис с чечевицей", "Отварите рис и чечевицу по отдельности. Соедините с обжаренным на масле луком.",
                RICE to 65, LENTIL to 60, ONION to 60, OIL to 10),
            dish("Овощное рагу", "Нарежьте овощи, добавьте масло и немного воды. Тушите под крышкой до мягкости.",
                POTATO to 250, CABBAGE to 160, TOMATO to 90, CARROT to 60, OIL to 15),
            dish("Лапша в курином бульоне", "Сварите курицу до готовности. Разберите филе, добавьте в бульон с морковью и макаронами, доварите.",
                PASTA to 75, CHICKEN to 130, CARROT to 60),
            dish("Макароны с сыром", "Отварите макароны. Оставьте ложку отвара и слейте воду. Добавьте сливочное масло и мелко натёртый сыр, перемешайте с отваром до однородности.",
                PASTA to 100, CHEESE to 45, BUTTER to 10),
            dish("Картофель с творожным соусом", "Запеките картофель в кожуре до мягкости. Перемешайте творог и сметану. Разрежьте горячий картофель, разрыхлите середину вилкой и выложите сверху соус.",
                POTATO to 270, CURD to 100, CREAM to 35),
            dish("Густой суп с фасолью и кукурузой", "Проварите красную чечевицу до мягкости. Разомните половину зёрен, добавьте фасоль и кукурузу с заливкой, прогрейте.",
                LENTIL to 65, BEANS to 150, CORN to 100),
            dish("Рис с чечевицей и кукурузой", "Отварите рис. Отдельно разварите чечевицу с небольшим количеством воды. Смешайте обе крупы с кукурузой и прогрейте.",
                RICE to 70, LENTIL to 65, CORN to 95),
            dish("Макароны с фасолевым соусом", "Отварите макароны. Разомните фасоль вместе с частью заливки, прогрейте с ложкой отвара. Снимите с огня и смешайте с макаронами и сметаной.",
                PASTA to 95, BEANS to 170, CREAM to 30),
            dish("Тосты с фасолью и томатами", "Прогрейте фасоль с протёртыми томатами, разомните вилкой. Подсушите хлеб. Выложите начинку на тосты и посыпьте сыром.",
                BREAD to 100, BEANS to 150, TOMATO to 65, CHEESE to 30),
            dish("Гречка с яйцом и овощами", "Сварите гречку. Потушите морковь с луком на масле. Добавьте гречку, залейте взбитым яйцом и прогрейте, помешивая, до полной готовности яйца.",
                BUCK to 90, EGG to 2, CARROT to 60, ONION to 35, BUTTER to 12),
            dish("Запечённый кабачок с сыром", "Нарежьте кабачок тонкими кружками. Полейте сметаной, посыпьте сыром и запеките до мягкости. Отдельно сварите гречку для гарнира.",
                SQUASH to 200, CREAM to 35, CHEESE to 45, BUCK to 70)
        )
    }
}

internal val foods = Product.values().map { it.food }

// Append recipes to the end of their group. Names identify saved meals across releases.
internal val breakfastChoices get() = Product.breakfasts
internal val lunchChoices get() = Product.mains
internal fun mealChoices(position: Int) = if (position % 3 == 0) breakfastChoices else lunchChoices
internal val allDishes by lazy { (breakfastChoices + lunchChoices).associateBy { it.name } }

internal data class Offer(
    val size: Int, val price: Long?, val title: String, val region: String = "",
    val date: String = "", val url: String = "", val weighted: Boolean = false,
) {
    fun packs(need: Int) = if (weighted) 1 else (need + size - 1) / size
    fun cost(need: Int): Long? = price?.let {
        if (weighted && need > 0) ((it * need + size / 2) / size).coerceAtLeast(1L) else if (need == 0) 0L else it * packs(need)
    }
}

internal data class ProductChoice(val options: List<Offer>, val excluded: Boolean,val banned:Boolean) {
    fun best(amount: Int) = options.minBy { it.cost(amount) ?: Long.MAX_VALUE }
}

internal data class IngredientLine(
    val index: Int, val required: Int, val stock: Int, val offer: Offer, val excluded: Boolean
) {
    val need = (required - stock).coerceAtLeast(0)
    val cost = if (excluded) null else offer.cost(need)
    val unit = foods[index].unit
    val quantity = if (offer.weighted) "$need $unit" else "${offer.packs(need)} × ${offer.size} $unit"
    val surplus = if (offer.weighted || need == 0) 0 else offer.packs(need) * offer.size - need
}

internal data class MealBill(val lines: List<IngredientLine>) {
    val buying = lines.filter { it.need > 0 }
    val missing = buying.count { it.cost == null }
    val total = buying.sumOf { it.cost ?: 0L }
    val unavailable = buying.any { it.excluded }
}

internal fun quantities(meals: List<Dish>, people: Int): IntArray {
    val result = IntArray(foods.size)
    for (meal in meals) for ((index, amount) in meal.parts) result[index] += amount * people
    return result
}

internal fun bill(meals: List<Dish>, people: Int, prices: List<ProductChoice>, stock: List<Int>): MealBill {
    val amounts = quantities(meals,people)
    return MealBill(foods.indices.filter { amounts[it] > 0 }.map { i ->
        val choice = prices[i]
        IngredientLine(i,amounts[i],stock[i],choice.best((amounts[i]-stock[i]).coerceAtLeast(0)),choice.excluded)
    })
}

private data class Week(val dishes: List<Dish>, val unknown: Int, val cost: Long, val variety: Int)

// Compare complete baskets first. Price the whole week together so an opened pack is reused.
internal fun menu(people: Int, budget: Long, prices: List<ProductChoice>, stock: List<Int>, seed: Int, previous: List<Dish> = emptyList(), batch:Int=1, fixed:Map<Int,Dish> = emptyMap(), until:List<Int> = List(foods.size){7}): List<Dish> {
    val cooked = fixed.keys
    val random = Random(seed)
    val options = mutableListOf<Week>()
    fun candidate(morning: List<Dish>, main: List<Dish>, b: Int, m: Int) {
        val nb = minOf(b,morning.size)
        val nm = minOf(m,main.size)
        val dishes = List(21) { i ->
            fixed[i]?.let { return@List it }
            val day=i/3
            val lunch=day/batch
            val lunchCount=(7+batch-1)/batch
            val dinner=(lunchCount+day)%nm
            when (i%3) {
                0 -> morning[day%nb]
                1 -> main[lunch%nm]
                else -> main[if (dinner == lunch%nm) (dinner+1)%nm else dinner]
            }
        }
        var unknown = 0
        var cost = 0L
        val usable=stockForWeek(dishes,people,stock,until,cooked)
        quantities(dishes.filterIndexed { i,_ -> i !in cooked },people).forEachIndexed { i, amount ->
            val need = amount - usable[i]
            if (need > 0) {
                if (prices[i].excluded) return
                val value = prices[i].best(need).cost(need)
                if (value == null) unknown++ else cost += value
            }
        }
        options.add(Week(dishes, unknown, cost, dishes.distinctBy { it.name }.size))
    }
    fun ranked(pool: List<Dish>) = pool.filter { dish ->
        dish.parts.none { (i,n) -> prices[i].banned || prices[i].excluded && stock[i] < n * people }
    }.shuffled(random).sortedBy { dish ->
        dish.parts.entries.sumOf { (i, amount) ->
            val need = (amount * people * 2 - stock[i]).coerceAtLeast(0)
            if (need == 0) 0.0 else prices[i].options.minOf { (it.price?.toDouble() ?: 1e17) * need / it.size }
        }
    }
    val breakfasts = ranked(breakfastChoices)
    val mains = ranked(lunchChoices)
    if (breakfasts.isEmpty() || mains.isEmpty()) return emptyList()
    fun known(dish: Dish) = dish.parts.keys.all { i -> prices[i].options.any { it.price != null } }
    val pricedBreakfasts = breakfasts.filter(::known)
    val pricedMains = mains.filter(::known)
    repeat(36) { round ->
        val complete = round % 2 == 0 && pricedBreakfasts.isNotEmpty() && pricedMains.isNotEmpty()
        val a = if (complete) pricedBreakfasts else breakfasts
        val b = if (complete) pricedMains else mains
        // Some ingredients may be unavailable in the shop but already in the pantry.
        fun pool(source: List<Dish>): List<Dish> {
            val available = if (round % 4 >= 2) source.filter { dish -> dish.parts.keys.none { prices[it].excluded } } else source
            return if (round < 4) available else available.shuffled(random)
        }
        val morning = pool(a)
        val main = pool(b)
        if (morning.isEmpty() || main.isEmpty()) return@repeat
        candidate(morning,main,7,14)
        candidate(morning,main,5,10)
        candidate(morning,main,4,6)
    }
    val knownPrices = prices.any { choice -> choice.options.any { it.price != null } }
    if (options.isEmpty()) return emptyList()
    return options.minWith(compareBy<Week>(
        { if (knownPrices) it.unknown else 0 },
        { (it.cost - budget).coerceAtLeast(0) },
        { if (it.dishes == previous) 1 else 0 },
        { -it.variety },
        { it.cost }
    )).dishes
}
