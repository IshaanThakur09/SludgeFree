package com.nofudge.app.domain

import com.nofudge.app.data.CatalogEntry
import com.nofudge.app.data.FoodCatalog
import com.nofudge.app.data.FoodSource
import com.nofudge.app.data.LoggedIngredient
import com.nofudge.app.data.LoggedMeal
import com.nofudge.app.data.MealSlot
import kotlin.math.roundToInt

sealed class ChatIntent {
    data object Summary : ChatIntent()
    data object Remaining : ChatIntent()
    data object UndoLast : ChatIntent()
    data class DeleteMatching(val query: String) : ChatIntent()
    data object Help : ChatIntent()
    data class TweakLastOil(val newGrams: Double, val label: String) : ChatIntent()
    data class TweakLastPortion(val multiplier: Double) : ChatIntent()
    data class LogMeals(
        val meals: List<LoggedMeal>,
        val unmatched: List<String>
    ) : ChatIntent()
}

class LocalMealParser(private val catalog: FoodCatalog) {

    private val numberWords = mapOf(
        "ek" to 1.0, "a" to 1.0, "an" to 1.0, "one" to 1.0,
        "do" to 2.0, "two" to 2.0,
        "teen" to 3.0, "tin" to 3.0, "three" to 3.0,
        "char" to 4.0, "chaar" to 4.0, "four" to 4.0,
        "paanch" to 5.0, "panch" to 5.0, "five" to 5.0,
        "che" to 6.0, "chhe" to 6.0, "six" to 6.0,
        "saat" to 7.0, "seven" to 7.0,
        "aath" to 8.0, "eight" to 8.0,
        "nau" to 9.0, "nine" to 9.0,
        "das" to 10.0, "ten" to 10.0,
        "aadha" to 0.5, "adha" to 0.5, "half" to 0.5,
        "dedh" to 1.5, "dhai" to 2.5, "sawa" to 1.25, "pau" to 0.25
    )

    private val knownUnits = setOf(
        "g", "gm", "gms", "gram", "grams", "kg", "ml", "l", "ltr", "litre", "liter",
        "katori", "katoris", "bowl", "bowls", "cup", "cups", "glass", "glasses",
        "tbsp", "tablespoon", "tablespoons", "tsp", "teaspoon", "teaspoons", "chammach", "spoon",
        "roti", "rotis", "chapati", "chapatis", "chapatti", "phulka",
        "paratha", "parathas", "parantha", "paranthas",
        "chilla", "chillas", "chila", "cheela", "cheelas",
        "idli", "idlis", "dosa", "dosas", "uttapam", "thepla",
        "egg", "eggs", "anda", "ande", "eggwhite", "white", "whites",
        "scoop", "scoops", "slice", "slices", "plate", "plates",
        "packet", "packets", "pack", "pc", "pcs", "piece", "pieces",
        "pav", "samosa", "samosas", "naan", "omelette", "omlet", "papad", "serving", "servings",
        "medium", "small", "large", "big"
    )

    private val fillerWords = setOf(
        "subah", "morning", "breakfast", "nashta", "nashte", "dopahar", "lunch", "afternoon",
        "shaam", "sham", "evening", "snack", "snacks", "raat", "rat", "dinner", "night",
        "aaj", "today", "maine", "main", "mene", "I", "ate", "had", "drank", "eat",
        "khaya", "khayi", "khaye", "piya", "pi", "liya", "li", "liye", "thoda", "thodi",
        "bhi", "aur", "mein", "me", "ko", "log", "add", "plus", "karo", "kardo"
    )

    fun parse(inputRaw: String, dateKey: String, defaultSlot: MealSlot): ChatIntent {
        val raw = inputRaw.trim()
        val lower = raw.lowercase().replace(Regex("\\s+"), " ").trim()

        // 1. Conversational commands / queries
        if (lower in setOf("help", "madad", "commands", "kya kar sakte ho", "?")) {
            return ChatIntent.Help
        }
        // Never fuzzy-match casual chat, thanks, greetings, or feelings into random IFCT foods!
        val casualExact = setOf(
            "thanks", "thank you", "thankyou", "thx", "ty", "tysm",
            "ok", "okay", "k", "kk", "cool", "nice", "great", "good", "bet", "word", "lit", "fire",
            "lol", "lmao", "lmfao", "rofl", "haha", "hehe", "xd", "fr", "ong", "real", "valid",
            "hi", "hii", "hey", "yo", "sup", "hello", "namaste", "hola", "wassup", "wsg",
            "bye", "gn", "gm", "good night", "good morning", "night",
            "yes", "no", "yeah", "yea", "yep", "nah", "nope", "sure", "alright", "aight", "fine",
            "bro", "bruh", "brah", "man", "dude", "boss", "got it", "fair", "same", "mood", "tired", "sleepy", "sad", "bored"
        )
        if (lower in casualExact || Regex("^(thanks|thank you|thx|ty|hey|hi|yo|hello|sup|im |i'm |i am |do i |am i |why do |feeling )").containsMatchIn(lower) && !Regex("\\d").containsMatchIn(lower) && !Regex("\\b(ate|had|eaten|drank|khaya|khayi|piya|roti|chilla|dal|paneer|rice|chawal|egg|chicken|dahi|curd|milk|whey|oats|dosa|idli|paratha|chai|coffee|shake|poha)\\b").containsMatchIn(lower)) {
            return ChatIntent.LogMeals(meals = emptyList(), unmatched = listOf(raw))
        }
        if (Regex("\\b(undo|delete last|remove last|last hata|last hatao|pichla hata|pichhla hata|cancel last)\\b").containsMatchIn(lower)) {
            return ChatIntent.UndoLast
        }
        // Specific remove/delete command: "remove chicken", "delete marie biscuit", "hatao chai"
        val deleteMatch = Regex("^(?:please\\s+|plz\\s+|yo\\s+)?(?:remove|delete|drop|skip|cancel|minus|subtract|hatao|hata\\s+do|nikal\\s+do|nikalo)\\s+(.+?)(?:\\s+please|\\s+plz|\\s+from.*)?$").find(lower)
        if (deleteMatch != null) {
            val target = deleteMatch.groupValues[1]
                .replace(Regex("^(the|that|this|my|last|previous|a|an)\\s+"), "")
                .replace(Regex("\\s+(entry|meal|item|card|log)$"), "")
                .trim()
            if (target.isNotEmpty() && target !in setOf("last", "it", "that", "this", "previous")) {
                return ChatIntent.DeleteMatching(target)
            }
            return ChatIntent.UndoLast
        }
        // Guardrail: never let correction/edit/negation sentences fall through as "add new food"!
        if (Regex("\\b(actually|instead|change|update|replace|fix|wrong|oops|mb|my bad|nvm|nevermind|make it|only ate|only had|didn't eat|didnt eat|don't add|dont add|remove|delete|drop|skip|cancel|hata|hatao|nikal)\\b").containsMatchIn(lower)) {
            return ChatIntent.LogMeals(meals = emptyList(), unmatched = listOf(raw))
        }
        if (Regex("\\b(kitna.*bacha|remaining|left|baki|baaki|how much left|protein bacha|calories left)\\b").containsMatchIn(lower)) {
            return ChatIntent.Remaining
        }
        if (Regex("\\b(summary|aaj ka total|total|status|report|kya khaya)\\b").containsMatchIn(lower) &&
            !Regex("\\d").containsMatchIn(lower)
        ) {
            return ChatIntent.Summary
        }

        // 2. Tweak last meal oil/ghee
        if (Regex("^(ghee|oil|tel|butter|makkhan)\\b").containsMatchIn(lower) &&
            Regex("\\b(kar do|kardo|change|update|make|set|to)\\b").containsMatchIn(lower)
        ) {
            val grams = parseOilGrams(lower)
            val label = if (lower.contains("tbsp") || lower.contains("tablespoon")) {
                "${fmt(grams / 15.0)} tbsp"
            } else if (lower.contains("tsp") || lower.contains("teaspoon") || lower.contains("chammach")) {
                "${fmt(grams / 5.0)} tsp"
            } else {
                "${grams.roundToInt()}g"
            }
            return ChatIntent.TweakLastOil(grams, label)
        }
        if (Regex("^(double|2x|twice|double kar do|double kardo)$").matches(lower)) {
            return ChatIntent.TweakLastPortion(2.0)
        }
        if (Regex("^(half|0\\.5x|aadha|aadha kar do|half kar do|half kardo)$").matches(lower)) {
            return ChatIntent.TweakLastPortion(0.5)
        }

        // 4. Detect inline meal slot
        val slot = detectMealSlot(lower) ?: defaultSlot

        // 5. Split into clauses (handle Hinglish connectors cleanly)
        val clauses = splitClauses(raw)
        val meals = mutableListOf<LoggedMeal>()
        val unmatched = mutableListOf<String>()

        for (clause in clauses) {
            val cleaned = clause.trim()
            if (cleaned.length < 2) continue
            val stripped = stripFillers(cleaned)
            if (stripped.length < 2) continue

            val meal = parseClause(stripped, dateKey, slot)
            if (meal != null) {
                meals.add(meal)
            } else {
                unmatched.add(cleaned)
            }
        }

        // Post-pass: if user wrote "2 besan chilla, 1 tsp ghee" attach ghee cleanly?
        // Actually keeping ghee as its own clear card lets users see & edit both separately —
        // OR if the previous meal already has an oil ingredient with default 3g, we still keep
        // explicit "1 tsp ghee" separate so we NEVER double-count or silently drop it!
        return ChatIntent.LogMeals(meals = meals, unmatched = unmatched)
    }

    private fun detectMealSlot(lower: String): MealSlot? = when {
        Regex("\\b(subah|breakfast|nashta|nashte|morning)\\b").containsMatchIn(lower) -> MealSlot.BREAKFAST
        Regex("\\b(dopahar|lunch|afternoon)\\b").containsMatchIn(lower) -> MealSlot.LUNCH
        Regex("\\b(shaam|sham|evening|snack|snacks|chai time)\\b").containsMatchIn(lower) -> MealSlot.SNACK
        Regex("\\b(raat|rat|dinner|night)\\b").containsMatchIn(lower) -> MealSlot.DINNER
        else -> null
    }

    private fun parseOilGrams(lower: String): Double {
        val m = Regex("(\\d+(?:\\.\\d+)?)\\s*(tbsp|tablespoon|tsp|teaspoon|chammach|g|gm|gram|grams|ml)?").find(lower)
        val qty = m?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: parseLeadingWordNumber(lower) ?: 1.0
        val unit = m?.groupValues?.getOrNull(2).orEmpty()
        return when {
            unit.startsWith("tbsp") || unit.startsWith("tablespoon") -> qty * 15.0
            unit.startsWith("tsp") || unit.startsWith("teaspoon") || unit.startsWith("chammach") -> qty * 5.0
            unit in setOf("g", "gm", "gram", "grams", "ml") -> qty
            else -> qty * 5.0
        }.coerceIn(0.0, 100.0)
    }

    private fun parseLeadingWordNumber(s: String): Double? {
        val first = s.split(" ").firstOrNull { it.isNotBlank() } ?: return null
        return numberWords[first]
    }

    private fun splitClauses(raw: String): List<String> {
        val normalized = raw
            .replace("\n", ",")
            .replace(";", ",")
            .replace("+", ",")
            .replace("&", ",")
            .replace(Regex("\\s+(aur|and|with|plus|ke saath|ke sath|along with)\\s+", RegexOption.IGNORE_CASE), ",")
        // Keep comma-separated items; avoid splitting decimals like "1,5"
        return normalized.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun stripFillers(clause: String): String {
        val tokens = clause.lowercase()
            .replace(Regex("[^a-z0-9.\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .split(" ")
            .filter { it.isNotEmpty() }

        val kept = mutableListOf<String>()
        for (t in tokens) {
            // Keep "half" when used as quantity modifier
            if (t in fillerWords && t != "half" && t != "aur") continue
            kept.add(t)
        }
        return kept.joinToString(" ").trim()
    }

    private fun parseClause(clause: String, dateKey: String, slot: MealSlot): LoggedMeal? {
        // Handle "2x besan chilla" / "100g paneer" / "1.5 katori dal" / "do roti" / "besan ka chilla"
        var working = clause
            .replace(Regex("^(\\d+(?:\\.\\d+)?)\\s*x\\s+"), "$1 ")
            .replace(Regex("(\\d+(?:\\.\\d+)?)(g|gm|gms|gram|grams|kg|ml|ltr|l|tsp|tbsp)\\b"), "$1 $2")
            .replace(Regex("\\s+"), " ")
            .trim()

        // Also handle trailing quantity like "paneer 100 g" or "dahi 1 katori"
        val trailingMatch = Regex("^(.*?)\\s+(\\d+(?:\\.\\d+)?)\\s*(g|gm|gms|gram|grams|kg|ml|ltr|l|katori|bowl|cup|glass|tsp|tbsp|scoop|slice|plate|pc|piece)$").find(working)
        var qty = 1.0
        var unit = ""
        var foodQuery = working

        if (trailingMatch != null && trailingMatch.groupValues[1].isNotBlank()) {
            foodQuery = trailingMatch.groupValues[1].trim()
            qty = trailingMatch.groupValues[2].toDoubleOrNull() ?: 1.0
            unit = trailingMatch.groupValues[3]
        } else {
            val tokens = working.split(" ").filter { it.isNotEmpty() }.toMutableList()
            if (tokens.isNotEmpty()) {
                val firstNum = tokens[0].toDoubleOrNull() ?: numberWords[tokens[0]]
                if (firstNum != null && tokens.size > 1) {
                    qty = firstNum
                    tokens.removeAt(0)
                    // Check if next token is a unit (keep e.g. "egg" if it's the only remaining noun!)
                    if (tokens.size >= 2 && tokens[0] in knownUnits) {
                        val candidateUnit = tokens[0]
                        if (candidateUnit !in setOf("medium", "small", "large", "big")) {
                            unit = candidateUnit
                        }
                        // Special case: "2 egg white" -> keep "egg white" as query!
                        if (candidateUnit in setOf("egg", "eggs") && tokens.getOrNull(1)?.startsWith("white") == true) {
                            unit = "egg white"
                        } else {
                            tokens.removeAt(0)
                        }
                    } else if (tokens.size == 1 && tokens[0] in setOf("egg", "eggs", "anda", "ande", "roti", "rotis", "chapati", "paratha", "chilla", "chila", "cheela", "idli", "dosa", "samosa", "papad", "naan", "thepla", "uttapam", "omelette", "omlet", "pav")) {
                        unit = tokens[0]
                    }
                    foodQuery = tokens.joinToString(" ").trim()
                }
            }
        }

        // Remove lingering leading prepositions ("of", "ka", "ki")
        foodQuery = foodQuery.replace(Regex("^(of|ka|ki|ke|with|without)\\s+"), "").trim()
        if (foodQuery.isEmpty()) return null

        // Special case: "without sugar chai" / "fiki chai" handled directly via alias match
        val matchPair = catalog.bestMatch(foodQuery, minScore = 0.68) ?: return null
        val entry = matchPair.first

        // Apply sensible size modifier
        val sizeMult = when {
            clause.contains("small") -> 0.8
            clause.contains("large") || clause.contains("big") -> 1.25
            else -> 1.0
        }

        return when (entry) {
            is CatalogEntry.Recipe -> {
                val servings = computeRecipeServings(qty * sizeMult, unit, entry.def.defaultUnit)
                val unitLabel = if (unit in setOf("g", "gm", "gms", "gram", "grams")) {
                    "${(qty).roundToInt()}g"
                } else {
                    "${fmt(qty * sizeMult)} ${pluralize(entry.def.defaultUnit, qty * sizeMult)}"
                }
                LoggedMeal(
                    dateKey = dateKey,
                    name = entry.def.name,
                    mealSlot = slot,
                    servings = servings,
                    unitLabel = unitLabel,
                    originTag = if (entry.source == FoodSource.CUSTOM) "Custom" else "DB",
                    ingredients = catalog.buildLoggedIngredients(entry.def, servings)
                )
            }

            is CatalogEntry.SingleFood -> {
                val grams = computeSingleFoodGrams(qty * sizeMult, unit, entry.item.unitName, entry.item.unitGrams)
                val unitLabel = if (unit.isNotEmpty() && unit !in setOf("medium", "small", "large", "big")) {
                    "${fmt(qty)}${if (unit in setOf("g", "gm", "gram", "grams", "ml", "kg")) unit else " $unit"}"
                } else {
                    "${grams.roundToInt()}g"
                }
                LoggedMeal(
                    dateKey = dateKey,
                    name = entry.item.name,
                    mealSlot = slot,
                    servings = if (entry.item.unitGrams > 0) grams / entry.item.unitGrams else 1.0,
                    unitLabel = unitLabel,
                    originTag = if (entry.source == FoodSource.CUSTOM) "Custom" else "DB",
                    ingredients = listOf(
                        LoggedIngredient(
                            foodId = entry.item.id,
                            name = entry.item.name,
                            source = entry.item.source,
                            grams = FoodCatalog.round1(grams),
                            isOil = entry.item.group.contains("Oil", ignoreCase = true) ||
                                entry.item.name.contains("Ghee", ignoreCase = true) ||
                                entry.item.name.contains("Butter", ignoreCase = true),
                            per100 = entry.item.per100
                        )
                    )
                )
            }
        }
    }

    private fun computeRecipeServings(qty: Double, unit: String, defaultUnit: String): Double {
        return when (unit) {
            "g", "gm", "gms", "gram", "grams" -> (qty / 150.0).coerceIn(0.15, 10.0)
            "kg" -> (qty * 1000.0 / 150.0).coerceIn(0.5, 20.0)
            "ml" -> (qty / 200.0).coerceIn(0.15, 10.0)
            "tbsp", "tablespoon", "tablespoons" -> qty * 0.15
            "tsp", "teaspoon", "teaspoons", "chammach" -> qty * 0.05
            "plate" -> if (defaultUnit == "katori") qty * 1.4 else qty
            "bowl" -> qty
            else -> qty
        }.coerceIn(0.2, 20.0)
    }

    private fun computeSingleFoodGrams(qty: Double, unit: String, defaultUnit: String, defaultGrams: Double): Double {
        return when (unit) {
            "g", "gm", "gms", "gram", "grams" -> qty
            "kg" -> qty * 1000.0
            "ml" -> qty
            "l", "ltr", "litre", "liter" -> qty * 1000.0
            "tbsp", "tablespoon", "tablespoons" -> qty * 15.0
            "tsp", "teaspoon", "teaspoons", "chammach", "spoon" -> qty * 5.0
            "katori", "katoris", "bowl", "bowls" -> if (defaultUnit == "katori") qty * defaultGrams else qty * 150.0
            "cup", "cups" -> qty * 200.0
            "glass", "glasses" -> qty * 250.0
            "scoop", "scoops" -> if (defaultUnit == "scoop") qty * defaultGrams else qty * 32.0
            "slice", "slices" -> if (defaultUnit == "slice") qty * defaultGrams else qty * 28.0
            "packet", "pack" -> if (defaultUnit == "packet") qty * defaultGrams else qty * 70.0
            else -> qty * defaultGrams
        }.coerceIn(1.0, 3000.0)
    }

    companion object {
        fun fmt(v: Double): String {
            return if (kotlin.math.abs(v - v.roundToInt()) < 0.05) {
                v.roundToInt().toString()
            } else {
                String.format(java.util.Locale.US, "%.1f", v)
            }
        }

        fun pluralize(unit: String, qty: Double): String {
            if (qty <= 1.05) return unit
            return if (unit.endsWith("s") || unit in setOf("katori", "roti", "chilla", "dosa", "idli", "paratha", "thepla", "pav", "naan", "papad")) {
                unit
            } else {
                "${unit}s"
            }
        }
    }
}
