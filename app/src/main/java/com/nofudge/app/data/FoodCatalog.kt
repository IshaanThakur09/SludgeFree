package com.nofudge.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

class FoodCatalog(
    ifctJson: String,
    pantryJson: String,
    recipesJson: String,
    initialCustomFoods: List<FoodItem> = emptyList(),
    initialCustomRecipes: List<RecipeDef> = emptyList()
) {
    private val baseFoods: MutableMap<String, FoodItem> = linkedMapOf()
    private val baseRecipes: MutableList<RecipeDef> = mutableListOf()
    private val customFoods: MutableList<FoodItem> = mutableListOf()
    private val customRecipes: MutableList<RecipeDef> = mutableListOf()

    init {
        parseFoods(ifctJson).forEach { baseFoods[it.id] = it }
        parseFoods(pantryJson).forEach { baseFoods[it.id] = it }
        baseRecipes.addAll(parseRecipes(recipesJson))
        customFoods.addAll(initialCustomFoods)
        customRecipes.addAll(initialCustomRecipes)
    }

    fun replaceCustom(foods: List<FoodItem>, recipes: List<RecipeDef>) {
        customFoods.clear()
        customFoods.addAll(foods)
        customRecipes.clear()
        customRecipes.addAll(recipes)
    }

    fun allFoodsCount(): Int = baseFoods.size + customFoods.size
    fun ifctCount(): Int = baseFoods.values.count { it.source == FoodSource.IFCT }
    fun pantryCount(): Int = baseFoods.values.count { it.source == FoodSource.STD }
    fun recipesCount(): Int = baseRecipes.size + customRecipes.size
    fun customCount(): Int = customFoods.size + customRecipes.size
    fun savedRecipes(): List<RecipeDef> = customRecipes.toList()

    fun savedFoodNames(): Set<String> = buildSet {
        customFoods.forEach { add(normalize(it.name)) }
        customRecipes.forEach { add(normalize(it.name)) }
    }

    fun foodById(id: String): FoodItem? =
        customFoods.firstOrNull { it.id == id } ?: baseFoods[id]

    fun recipeById(id: String): RecipeDef? =
        customRecipes.firstOrNull { it.id == id } ?: baseRecipes.firstOrNull { it.id == id }

    /** Compact ID|Name|Unit index passed to Gemini so it selects exact DB recipes instead of guessing grams. */
    fun compactRecipeIndex(): String = buildString {
        (customRecipes + baseRecipes).forEach { r ->
            append(r.id).append('|').append(r.name).append('|').append(r.defaultUnit).append('\n')
        }
    }.trim()

    fun allEntries(): List<CatalogEntry> {
        val list = ArrayList<CatalogEntry>(customRecipes.size + customFoods.size + baseRecipes.size + baseFoods.size)
        customRecipes.forEach { list.add(CatalogEntry.Recipe(it)) }
        customFoods.forEach { list.add(CatalogEntry.SingleFood(it)) }
        baseRecipes.forEach { list.add(CatalogEntry.Recipe(it)) }
        baseFoods.values.forEach { list.add(CatalogEntry.SingleFood(it)) }
        return list
    }

    fun macrosForRecipe(def: RecipeDef, servings: Double = 1.0): Macros {
        var acc = Macros()
        for (ing in def.ingredients) {
            val food = foodById(ing.foodId) ?: continue
            acc += food.macrosForGrams(ing.grams * servings)
        }
        return acc
    }

    fun buildLoggedIngredients(def: RecipeDef, servings: Double = 1.0): List<LoggedIngredient> {
        return def.ingredients.mapNotNull { ing ->
            val food = foodById(ing.foodId) ?: return@mapNotNull null
            LoggedIngredient(
                foodId = food.id,
                name = food.name,
                source = food.source,
                grams = round1(ing.grams * servings),
                isOil = ing.isOil,
                per100 = food.per100
            )
        }
    }

    fun search(query: String, limit: Int = 40): List<CatalogEntry> {
        val q = normalize(query)
        if (q.isEmpty()) return allEntries().take(limit)
        val qTokens = q.split(" ").filter { it.isNotEmpty() }

        return allEntries()
            .mapNotNull { entry ->
                val score = scoreEntry(q, qTokens, entry)
                if (score > 0.0) entry to score else null
            }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    fun bestMatch(query: String, minScore: Double = 0.54): Pair<CatalogEntry, Double>? {
        val q = normalize(query)
        if (q.length < 2) return null
        val qTokens = q.split(" ").filter { it.isNotEmpty() }
        var best: CatalogEntry? = null
        var bestScore = 0.0
        for (entry in allEntries()) {
            val score = scoreEntry(q, qTokens, entry)
            if (score > bestScore) {
                bestScore = score
                best = entry
            }
        }
        return if (best != null && bestScore >= minScore) best to bestScore else null
    }

    /** Used by Gemini breakdown resolver: always prefers verified raw foods (IFCT/Std/Custom). */
    fun bestRawFoodMatch(query: String, minScore: Double = 0.55): FoodItem? {
        val q = stripPrepDescriptors(normalize(query))
        if (q.length < 2) return null
        val qTokens = q.split(" ").filter { it.isNotEmpty() }
        var best: FoodItem? = null
        var bestScore = 0.0
        val candidates = customFoods + baseFoods.values
        for (item in candidates) {
            val s = scoreRawFood(q, qTokens, item)
            if (s > bestScore) {
                bestScore = s
                best = item
            }
        }
        return if (best != null && bestScore >= minScore) best else null
    }

    private fun scoreEntry(q: String, qTokens: List<String>, entry: CatalogEntry): Double {
        val sourceBoost = when {
            entry.source == FoodSource.CUSTOM -> 0.08
            entry is CatalogEntry.Recipe -> 0.06
            entry.source == FoodSource.STD -> 0.03
            else -> 0.0
        }
        val names = buildList {
            add(normalize(entry.name))
            entry.aliases.forEach { add(normalize(it)) }
        }.filter { it.isNotEmpty() }

        val group = when (entry) {
            is CatalogEntry.SingleFood -> entry.item.group
            is CatalogEntry.Recipe -> entry.def.category
        }
        var best = 0.0
        for (cand in names) {
            val s = similarity(q, qTokens, cand)
            if (s > best) best = s
        }
        if (best <= 0.0) return 0.0
        val qAdj = qualifierAdjustment(q, qTokens, normalize(entry.name), group)
        val total = best + sourceBoost + qAdj
        return if (total > 0.0) total else 0.0
    }

    private fun scoreRawFood(q: String, qTokens: List<String>, item: FoodItem): Double {
        // Don't silently collapse a composite dish name (e.g. "egg bhurji") into a single raw ingredient
        if ("bhurji" in qTokens && !item.name.contains("bhurji", ignoreCase = true) &&
            item.aliases.none { it.contains("bhurji", ignoreCase = true) }
        ) {
            return 0.0
        }
        val boost = when (item.source) {
            FoodSource.CUSTOM -> 0.05
            FoodSource.IFCT -> 0.03
            FoodSource.STD -> 0.02
            FoodSource.AI_EST -> 0.0
        }
        val names = buildList {
            add(normalize(item.name))
            item.aliases.forEach { add(normalize(it)) }
        }.filter { it.isNotEmpty() }
        var best = 0.0
        for (cand in names) {
            val s = similarity(q, qTokens, cand)
            if (s > best) best = s
        }
        if (best <= 0.0) return 0.0
        val qAdj = qualifierAdjustment(q, qTokens, normalize(item.name), item.group, item.aliases)
        val total = best + boost + qAdj
        return if (total > 0.0) total else 0.0
    }

    /**
     * Prioritizes explicit nutrition/state qualifiers (toned/low-fat/skim vs whole/full-cream milk,
     * bread type, egg state/part, dry vs cooked) so source boosts never override user intent.
     */
    private fun qualifierAdjustment(
        q: String,
        qTokens: List<String>,
        candName: String,
        group: String,
        aliases: List<String> = emptyList()
    ): Double {
        var adj = 0.0
        val candMeta = buildString {
            append(candName)
            aliases.forEach { append(' ').append(normalize(it)) }
        }
        val candTokens = candMeta.split(" ").filter { it.isNotEmpty() }.toSet()
        val isDairy = group.contains("Milk", ignoreCase = true) ||
            "milk" in candTokens || "doodh" in candTokens || "curd" in candTokens || "dahi" in candTokens

        if (isDairy && ("milk" in qTokens || "doodh" in qTokens || "curd" in qTokens || "dahi" in qTokens)) {
            val wantsSkim = "skim" in qTokens || "skimmed" in qTokens || "nonfat" in qTokens ||
                q.contains("double toned") || q.contains("fat free")
            val wantsToned = !wantsSkim && ("toned" in qTokens || q.contains("low fat"))
            val wantsFullFat = q.contains("full cream") || "buffalo" in qTokens ||
                ("whole" in qTokens && !wantsToned && !wantsSkim)

            val candIsSkim = "skim" in candTokens || "skimmed" in candTokens
            val candIsToned = "toned" in candTokens || candName.contains("3 fat")
            val candIsWholeOrFull = candName.contains("whole") || candMeta.contains("full cream") || "buffalo" in candTokens

            when {
                wantsSkim -> {
                    adj += when {
                        candIsSkim -> 0.22
                        candIsToned -> 0.04
                        candIsWholeOrFull -> -0.35
                        else -> 0.0
                    }
                }
                wantsToned -> {
                    adj += when {
                        candIsToned && !candIsSkim -> 0.22
                        candIsSkim -> -0.05
                        candIsWholeOrFull -> -0.35
                        else -> 0.0
                    }
                }
                wantsFullFat -> {
                    adj += when {
                        candIsWholeOrFull -> 0.14
                        candIsSkim || candIsToned -> -0.30
                        else -> 0.0
                    }
                }
            }
        }

        // Bread variant qualifiers
        if ("bread" in qTokens && "bread" in candTokens) {
            when {
                "white" in qTokens -> adj += if ("white" in candTokens) 0.12 else -0.20
                "brown" in qTokens || q.contains("whole wheat") || "atta" in qTokens -> {
                    adj += if ("brown" in candTokens || candName.contains("whole wheat")) 0.12 else -0.20
                }
                "multigrain" in qTokens -> adj += if ("multigrain" in candTokens) 0.12 else -0.20
            }
        }

        // Egg part / cooking state qualifiers
        if (("egg" in qTokens || "eggs" in qTokens || "anda" in qTokens || "ande" in qTokens) &&
            ("egg" in candTokens || group.contains("Egg", ignoreCase = true))
        ) {
            when {
                "white" in qTokens || "whites" in qTokens -> adj += if ("white" in candName) 0.18 else -0.25
                "yolk" in qTokens -> adj += if ("yolk" in candName) 0.18 else -0.25
                "whole" in qTokens -> if ("white" in candName || "yolk" in candName) adj -= 0.25
            }
            if ("boiled" in qTokens && "raw" in candName) adj -= 0.18
            if ("raw" in qTokens && "boiled" in candName) adj -= 0.18
            if ("boiled" in qTokens && "boiled" in candName) adj += 0.10
            if ("raw" in qTokens && "raw" in candName) adj += 0.10
        }

        // Dry vs cooked qualifiers (oats, rice, dal, etc.)
        val candIsDry = "dry" in candName || "raw" in candName
        val candIsCooked = "cooked" in candName || "steamed" in candName || "boiled" in candName
        if (("dry" in qTokens || "uncooked" in qTokens) && candIsCooked && !candIsDry) adj -= 0.22
        if (("cooked" in qTokens || "steamed" in qTokens) && candIsDry && !candIsCooked) adj -= 0.22

        return adj
    }

    private fun stripPrepDescriptors(normalized: String): String {
        val stripped = normalized.split(" ")
            .filter {
                it.isNotEmpty() && it !in PREP_DESCRIPTORS
            }
            .joinToString(" ")
            .trim()
        return stripped.ifEmpty { normalized }
    }

    private fun similarity(q: String, qTokens: List<String>, cand: String): Double {
        if (q == cand) return 1.0
        val cTokens = cand.split(" ").filter { it.isNotEmpty() }
        if (cTokens.isEmpty()) return 0.0

        // Exact singular/plural tolerance
        if (q + "s" == cand || cand + "s" == q) return 0.98

        // Strong prefix/substring match
        if (cand.startsWith(q)) {
            return 0.82 + 0.12 * (q.length.toDouble() / cand.length.coerceAtLeast(1))
        }
        if (q.length >= 4 && cand.contains(q)) {
            return 0.72 + 0.12 * (q.length.toDouble() / cand.length.coerceAtLeast(1))
        }

        // Token overlap (handles "besan chilla" matching "besan ka chilla")
        var matched = 0.0
        for (qt in qTokens) {
            var tokenBest = 0.0
            for (ct in cTokens) {
                val ts = when {
                    qt == ct -> 1.0
                    qt + "s" == ct || ct + "s" == qt -> 0.95
                    qt.length >= 3 && ct.startsWith(qt) -> 0.78
                    qt.length >= 4 && ct.length >= 4 && levenshtein(qt, ct) <= 1 -> 0.84
                    qt.length >= 8 && ct.length >= 8 && levenshtein(qt, ct) <= 2 -> 0.72
                    else -> 0.0
                }
                if (ts > tokenBest) tokenBest = ts
            }
            matched += tokenBest
        }
        val recall = matched / qTokens.size.coerceAtLeast(1)
        val precision = matched / cTokens.size.coerceAtLeast(1)
        if (recall < 0.5) {
            // Last chance: close single-word typo (e.g. "chila" vs "chilla")
            if (q.length >= 4 && cand.length >= 4) {
                val dist = levenshtein(q, cand)
                val maxLen = maxOf(q.length, cand.length)
                val ratio = 1.0 - dist.toDouble() / maxLen
                if (ratio >= 0.72) return ratio * 0.85
            }
            return 0.0
        }
        return (0.68 * recall + 0.24 * precision).coerceAtMost(0.95)
    }

    companion object {
        private val PREP_DESCRIPTORS = setOf(
            "chopped", "diced", "sliced", "minced", "grated", "crushed", "mashed",
            "finely", "roughly", "fresh", "normal", "regular", "standard",
            "creamy", "crunchy", "smooth", "toasted", "homemade", "home", "style", "extra"
        )

        fun fromAssets(
            context: Context,
            customFoods: List<FoodItem> = emptyList(),
            customRecipes: List<RecipeDef> = emptyList()
        ): FoodCatalog {
            val ifct = context.assets.open("ifct2017_foods.json").bufferedReader().use { it.readText() }
            val pantry = context.assets.open("pantry_foods.json").bufferedReader().use { it.readText() }
            val recipes = context.assets.open("indian_recipes.json").bufferedReader().use { it.readText() }
            return FoodCatalog(ifct, pantry, recipes, customFoods, customRecipes)
        }

        fun normalize(raw: String): String {
            return raw.lowercase()
                .replace(Regex("[^a-z0-9\\s]"), " ")
                .replace(Regex("\\b(ka|ki|ke|wala|wali|wale|of|in|with|plain)\\b"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        fun round1(v: Double): Double = kotlin.math.round(v * 10.0) / 10.0

        private fun parseFoods(json: String): List<FoodItem> {
            val arr = JSONArray(json)
            val result = ArrayList<FoodItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val aliasesArr = o.optJSONArray("aliases")
                val aliases = mutableListOf<String>()
                if (aliasesArr != null) {
                    for (j in 0 until aliasesArr.length()) aliases.add(aliasesArr.getString(j))
                }
                val src = when (o.optString("source")) {
                    "IFCT" -> FoodSource.IFCT
                    "Custom" -> FoodSource.CUSTOM
                    else -> FoodSource.STD
                }
                result.add(
                    FoodItem(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        group = o.optString("group", "General"),
                        source = src,
                        aliases = aliases,
                        per100 = Macros(
                            kcal = o.optDouble("kcal", 0.0),
                            protein = o.optDouble("protein", 0.0),
                            carbs = o.optDouble("carbs", 0.0),
                            fat = o.optDouble("fat", 0.0),
                            fiber = o.optDouble("fiber", 0.0),
                            caMg = o.optDouble("caMg", 0.0),
                            feMg = o.optDouble("feMg", 0.0)
                        ),
                        unitName = o.optString("unitName", "g"),
                        unitGrams = o.optDouble("unitGrams", 100.0)
                    )
                )
            }
            return result
        }

        private fun parseRecipes(json: String): List<RecipeDef> {
            val arr = JSONArray(json)
            val result = ArrayList<RecipeDef>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                result.add(recipeFromJson(o, FoodSource.IFCT))
            }
            return result
        }

        fun recipeToJson(def: RecipeDef): String {
            val o = JSONObject()
            o.put("id", def.id)
            o.put("name", def.name)
            o.put("category", def.category)
            o.put("defaultUnit", def.defaultUnit)
            o.put("unitAliases", JSONArray(def.unitAliases))
            o.put("aliases", JSONArray(def.aliases))
            val ings = JSONArray()
            def.ingredients.forEach {
                val io = JSONObject()
                io.put("foodId", it.foodId)
                io.put("grams", it.grams)
                io.put("isOil", it.isOil)
                ings.put(io)
            }
            o.put("ingredients", ings)
            return o.toString()
        }

        fun recipeFromJson(o: JSONObject, source: FoodSource = FoodSource.CUSTOM): RecipeDef {
            val unitAliases = mutableListOf<String>()
            o.optJSONArray("unitAliases")?.let { a ->
                for (j in 0 until a.length()) unitAliases.add(a.getString(j))
            }
            val aliases = mutableListOf<String>()
            o.optJSONArray("aliases")?.let { a ->
                for (j in 0 until a.length()) aliases.add(a.getString(j))
            }
            val ings = mutableListOf<RecipeIngredientDef>()
            o.optJSONArray("ingredients")?.let { a ->
                for (j in 0 until a.length()) {
                    val io = a.getJSONObject(j)
                    ings.add(
                        RecipeIngredientDef(
                            foodId = io.getString("foodId"),
                            grams = io.optDouble("grams", 100.0),
                            isOil = io.optBoolean("isOil", false)
                        )
                    )
                }
            }
            return RecipeDef(
                id = o.getString("id"),
                name = o.getString("name"),
                category = o.optString("category", "Dishes"),
                defaultUnit = o.optString("defaultUnit", "serving"),
                unitAliases = unitAliases,
                aliases = aliases,
                ingredients = ings,
                source = source
            )
        }

        private fun levenshtein(a: String, b: String): Int {
            if (a == b) return 0
            if (a.isEmpty()) return b.length
            if (b.isEmpty()) return a.length
            var prev = IntArray(b.length + 1) { it }
            var curr = IntArray(b.length + 1)
            for (i in 1..a.length) {
                curr[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
                }
                val tmp = prev; prev = curr; curr = tmp
            }
            return prev[b.length]
        }
    }
}
