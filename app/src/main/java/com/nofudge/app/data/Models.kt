package com.nofudge.app.data

import kotlin.math.roundToInt

enum class FoodSource(val badge: String, val label: String) {
    IFCT("IFCT", "ICMR-NIN IFCT 2017"),
    STD("Std", "Standard Lab Ref"),
    CUSTOM("Custom", "My Saved Food"),
    AI_EST("AI Est.", "AI Estimate (Unverified)")
}

enum class MealSlot(val label: String, val shortLabel: String) {
    BREAKFAST("Breakfast", "Brk"),
    LUNCH("Lunch", "Lun"),
    SNACK("Snack", "Snk"),
    DINNER("Dinner", "Din");

    companion object {
        fun guessFromHour(hour: Int): MealSlot = when (hour) {
            in 4..10 -> BREAKFAST
            in 11..15 -> LUNCH
            in 16..18 -> SNACK
            else -> DINNER
        }

        fun fromStorage(v: String): MealSlot = entries.firstOrNull { it.name == v } ?: LUNCH
    }
}

data class Macros(
    val kcal: Double = 0.0,
    val protein: Double = 0.0,
    val carbs: Double = 0.0,
    val fat: Double = 0.0,
    val fiber: Double = 0.0,
    val caMg: Double = 0.0,
    val feMg: Double = 0.0
) {
    operator fun plus(other: Macros): Macros = Macros(
        kcal = kcal + other.kcal,
        protein = protein + other.protein,
        carbs = carbs + other.carbs,
        fat = fat + other.fat,
        fiber = fiber + other.fiber,
        caMg = caMg + other.caMg,
        feMg = feMg + other.feMg
    )

    operator fun minus(other: Macros): Macros = Macros(
        kcal = (kcal - other.kcal).coerceAtLeast(0.0),
        protein = (protein - other.protein).coerceAtLeast(0.0),
        carbs = (carbs - other.carbs).coerceAtLeast(0.0),
        fat = (fat - other.fat).coerceAtLeast(0.0),
        fiber = (fiber - other.fiber).coerceAtLeast(0.0),
        caMg = (caMg - other.caMg).coerceAtLeast(0.0),
        feMg = (feMg - other.feMg).coerceAtLeast(0.0)
    )

    fun scaled(factor: Double): Macros = Macros(
        kcal = kcal * factor,
        protein = protein * factor,
        carbs = carbs * factor,
        fat = fat * factor,
        fiber = fiber * factor,
        caMg = caMg * factor,
        feMg = feMg * factor
    )

    val roundedKcal: Int get() = kcal.roundToInt()
}

data class FoodItem(
    val id: String,
    val name: String,
    val group: String,
    val source: FoodSource,
    val aliases: List<String>,
    val per100: Macros,
    val unitName: String,
    val unitGrams: Double
) {
    fun macrosForGrams(grams: Double): Macros = per100.scaled(grams / 100.0)
}

data class RecipeIngredientDef(
    val foodId: String,
    val grams: Double,
    val isOil: Boolean = false
)

data class RecipeDef(
    val id: String,
    val name: String,
    val category: String,
    val defaultUnit: String,
    val unitAliases: List<String>,
    val aliases: List<String>,
    val ingredients: List<RecipeIngredientDef>,
    val source: FoodSource = FoodSource.IFCT
)

sealed class CatalogEntry {
    abstract val id: String
    abstract val name: String
    abstract val category: String
    abstract val source: FoodSource
    abstract val aliases: List<String>

    data class SingleFood(val item: FoodItem) : CatalogEntry() {
        override val id: String get() = item.id
        override val name: String get() = item.name
        override val category: String get() = item.group
        override val source: FoodSource get() = item.source
        override val aliases: List<String> get() = item.aliases
    }

    data class Recipe(val def: RecipeDef) : CatalogEntry() {
        override val id: String get() = def.id
        override val name: String get() = def.name
        override val category: String get() = def.category
        override val source: FoodSource get() = def.source
        override val aliases: List<String> get() = def.aliases
    }
}

data class LoggedIngredient(
    val id: Long = 0L,
    val foodId: String,
    val name: String,
    val source: FoodSource,
    val grams: Double,
    val isOil: Boolean,
    val per100: Macros
) {
    val macros: Macros get() = per100.scaled(grams / 100.0)
}

data class LoggedMeal(
    val id: Long = 0L,
    val dateKey: String,
    val messageId: Long = 0L,
    val name: String,
    val mealSlot: MealSlot,
    val servings: Double,
    val unitLabel: String,
    val originTag: String, // "DB", "Custom", "AI->DB", "AI Est."
    val ingredients: List<LoggedIngredient>,
    val timestamp: Long = System.currentTimeMillis()
) {
    val macros: Macros
        get() = ingredients.fold(Macros()) { acc, ing -> acc + ing.macros }

    val primaryOilIngredient: LoggedIngredient?
        get() = ingredients.firstOrNull { it.isOil }

    val hasAiEstimate: Boolean
        get() = ingredients.any { it.source == FoodSource.AI_EST }
}

enum class ChatRole { USER, ASSISTANT }

enum class ChatMessageType {
    TEXT,
    MEAL_LOG,
    SUMMARY,
    UNMATCHED,
    ERROR,
    WATER
}

data class ChatMessage(
    val id: Long = 0L,
    val dateKey: String,
    val role: ChatRole,
    val type: ChatMessageType,
    val text: String,
    val photoPath: String? = null,
    val mealIds: List<Long> = emptyList(),
    val unmatchedQuery: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

enum class CalorieGoal(val label: String) {
    CUT("Cut"),
    MAINTAIN("Maintain"),
    BULK("Bulk")
}

data class DailyTargets(
    val kcal: Int = 2000,
    val proteinG: Int = 120,
    val carbsG: Int = 220,
    val fatG: Int = 65,
    val fiberG: Int = 30,
    val waterMl: Int = 3000,
    val goal: CalorieGoal = CalorieGoal.MAINTAIN
)

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark")
}

enum class HapticIntensity(
    val label: String,
    val tickMs: Long,
    val tickAmp: Int,
    val confirmMs: Long,
    val confirmAmp: Int,
    val heavyMs: Long,
    val heavyAmp: Int
) {
    LIGHT("Light", 8L, 85, 14L, 130, 20L, 175),
    MEDIUM("Medium", 12L, 145, 22L, 210, 30L, 235),
    STRONG("Strong", 18L, 210, 30L, 255, 42L, 255)
}

data class HapticSettings(
    val enabled: Boolean = true,
    val intensity: HapticIntensity = HapticIntensity.MEDIUM
)

data class AiSettings(
    val apiKey: String = "",
    val model: String = "gemini-3.5-flash-lite",
    val autoFallback: Boolean = true
) {
    val isConfigured: Boolean get() = apiKey.isNotBlank()
}

data class DailySummary(
    val dateKey: String,
    val macros: Macros,
    val waterMl: Int,
    val mealCount: Int
)

/** Compact reference to a user-saved recipe or recently repeated meal for exact replay & quick-log. */
data class MealTemplateRef(
    val refId: String,
    val name: String,
    val mealSlot: MealSlot,
    val unitLabel: String,
    val ingredients: List<LoggedIngredient>,
    val originTag: String,
    val frequency: Int = 1,
    val lastDateKey: String? = null,
    val isYesterday: Boolean = false,
    val aliases: List<String> = emptyList()
) {
    val macros: Macros get() = ingredients.fold(Macros()) { acc, ing -> acc + ing.macros }
}
