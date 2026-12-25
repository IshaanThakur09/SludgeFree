package com.nofudge.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.TimeUnit

sealed class AiAction {
    data class UpdateMeal(
        val mealId: Long,
        val newServings: Double? = null,
        val newUnitLabel: String? = null,
        val newOilGrams: Double? = null
    ) : AiAction()

    data class DeleteMeal(val mealId: Long) : AiAction()
}

sealed class AiParseResult {
    data class Success(
        val meals: List<LoggedMeal> = emptyList(),
        val actions: List<AiAction> = emptyList(),
        val reply: String = ""
    ) : AiParseResult()

    data class Failure(val error: String) : AiParseResult()
}

/**
 * Low-latency, context-aware Gemini Interactions API client:
 * - Sees today's logged meals + recent chat so follow-up corrections
 *   ("actually only 2 mb", "remove the biscuit", "make oil 1 tbsp") UPDATE/DELETE
 *   existing SQLite meals instead of hallucinating new food entries!
 * - Strict anti-fudge math: every returned ingredient is matched against local
 *   ICMR-NIN IFCT 2017 / Pantry / Custom DB first; unmatched items are tagged AI Est.
 * - Matches user's actual language strictly (English stays English, even with slang like "mb").
 */
class GeminiMealParser(
    private val catalog: FoodCatalog,
    private val onUsageEvent: ((model: String, tokens: Long, status: String, was429: Boolean, was503: Boolean) -> Unit)? = null
) {

    private val ipv4FirstDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            val v4 = all.filterIsInstance<Inet4Address>()
            val rest = all.filterNot { it is Inet4Address }
            return v4 + rest
        }
    }

    private val client = OkHttpClient.Builder()
        .dns(ipv4FirstDns)
        .connectionPool(ConnectionPool(4, 5, TimeUnit.MINUTES))
        .connectTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .readTimeout(28, TimeUnit.SECONDS)
        .callTimeout(32, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val fallbackOrder = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.1-flash-lite"
    )

    private fun candidateModels(preferred: String): List<String> {
        val clean = preferred.ifBlank { DEFAULT_MODEL }
        return (listOf(clean) + fallbackOrder).distinct()
    }

    private fun isRetryableHttp(code: Int): Boolean = code == 429 || code == 500 || code == 502 || code == 503 || code == 504

    private fun executeWithFallback(
        apiKey: String,
        preferredModel: String,
        buildPayload: (model: String) -> JSONObject
    ): Pair<String, Result<String>> {
        val models = candidateModels(preferredModel)
        var lastError: Exception = IllegalStateException("No models available")
        for ((idx, model) in models.withIndex()) {
            val t0 = System.nanoTime()
            try {
                val payload = buildPayload(model)
                val req = Request.Builder()
                    .url(endpoint)
                    .addHeader("x-goog-api-key", apiKey.trim())
                    .addHeader("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody(jsonMedia))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    val secs = elapsedSec(t0)
                    if (resp.isSuccessful) {
                        val tokens = extractTotalTokens(body)
                        onUsageEvent?.invoke(model, tokens, "OK (${secs}s)", false, false)
                        return model to Result.success(body)
                    }
                    val msg = extractErrorMessage(body)
                    lastError = IllegalStateException("HTTP ${resp.code}: $msg")
                    onUsageEvent?.invoke(
                        model,
                        0L,
                        "HTTP ${resp.code} (${secs}s)",
                        resp.code == 429,
                        resp.code == 503
                    )
                    if (!isRetryableHttp(resp.code)) {
                        // Bad key (400/401/403) — fail immediately, don't waste retries
                        return model to Result.failure(lastError)
                    }
                }
            } catch (e: Exception) {
                lastError = e
                val secs = elapsedSec(t0)
                onUsageEvent?.invoke(model, 0L, "${e.javaClass.simpleName} (${secs}s)", false, false)
            }
            if (idx < models.lastIndex) {
                try {
                    Thread.sleep(350L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
        return preferredModel to Result.failure(lastError)
    }

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val endpoint = "https://generativelanguage.googleapis.com/v1/interactions"

    suspend fun testConnection(apiKey: String, model: String): Result<String> = withContext(Dispatchers.IO) {
        val t0 = System.nanoTime()
        val (usedModel, res) = executeWithFallback(apiKey, model) { m ->
            JSONObject().apply {
                put("model", m)
                put("store", false)
                put("generation_config", JSONObject().put("thinking_level", "minimal"))
                put("input", "OK")
            }
        }
        val secs = elapsedSec(t0)
        res.map { body ->
            val text = extractInteractionText(JSONObject(body)).ifBlank { "OK" }
            val tag = if (usedModel == model.ifBlank { DEFAULT_MODEL }) usedModel else "fallback $usedModel"
            "Connected ($tag) in ${secs}s: ${text.take(28)}"
        }.recoverCatching { e ->
            throw IllegalStateException("${e.message} (${secs}s)")
        }
    }

    suspend fun parseMeal(
        context: Context,
        settings: AiSettings,
        userText: String,
        photoPath: String?,
        dateKey: String,
        defaultSlot: MealSlot,
        recentMeals: List<LoggedMeal> = emptyList(),
        recentMessages: List<ChatMessage> = emptyList(),
        todayTotals: Macros = Macros(),
        targets: DailyTargets = DailyTargets(),
        savedTemplates: List<MealTemplateRef> = emptyList(),
        recentTemplates: List<MealTemplateRef> = emptyList()
    ): AiParseResult = withContext(Dispatchers.IO) {
        if (!settings.isConfigured) {
            return@withContext AiParseResult.Failure("No Gemini API key configured. Add one in Settings.")
        }
        val activeModel = settings.model.ifBlank { DEFAULT_MODEL }
        val contextSummary = buildContextSummary(
            recentMeals = recentMeals,
            recentMessages = recentMessages,
            todayTotals = todayTotals,
            targets = targets,
            savedTemplates = savedTemplates,
            recentTemplates = recentTemplates
        )
        val allTemplates = savedTemplates + recentTemplates

        // Unified Action Lane: EVERY message gets real dishes/updates/deleteMealIds tools so
        // the AI can never pretend it edited/added/deleted something inside a text-only lane!
        try {
            val inputs = JSONArray().apply {
                put(JSONObject().apply {
                    put("type", "text")
                    put(
                        "text",
                        buildString {
                            append(contextSummary)
                            if (userText.isNotBlank()) {
                                append("\nUser message: ").append(userText)
                            } else {
                                append("\nIdentify every dish in this photo and break each down into raw ingredients in grams (include oil/ghee with isOil=true).")
                            }
                            append("\nDecide cleanly:")
                            append("\n- Correcting an existing meal (e.g. 'actually only 2', 'mb meant 2', 'change oil to 1 tbsp', 'make it half'): put it in 'updates' using the exact [id], leave 'dishes' empty.")
                            append("\n- Removing a meal: put its [id] in 'deleteMealIds', leave 'dishes' empty.")
                            append("\n- Logging new food: if it matches a Saved/Recent [ref=...] entry with no changes, set 'reuseRef' + 'servings' and leave 'ingredients' empty. Else if it matches a built-in VERIFIED RECIPES ID with no custom ingredient list or oil/prep override, set 'recipeId' + 'servings' and leave 'ingredients' empty. Otherwise emit 'dishes' with full 'ingredients' (dry weights for raw dal/rice/atta, oil/ghee with isOil=true).")
                            append("\n- Casual chat/question: leave 'dishes', 'updates', 'deleteMealIds' empty and answer in 'reply'.")
                        }
                    )
                })
                if (!photoPath.isNullOrBlank()) {
                    encodeImageFile(photoPath)?.let { b64 ->
                        put(JSONObject().apply {
                            put("type", "image")
                            put("data", b64)
                            put("mime_type", "image/jpeg")
                        })
                    }
                }
            }

            val (_, execRes) = executeWithFallback(settings.apiKey.trim(), activeModel) { m ->
                JSONObject().apply {
                    put("model", m)
                    put("store", false)
                    put("generation_config", JSONObject().put("thinking_level", if (photoPath != null || userText.length > 180) "low" else "minimal"))
                    put(
                        "system_instruction",
                        "You are SludgeFree, a grounded, honest AI inside a diet-tracking chat app. " +
                            "CRITICAL: Whenever you tell the user you logged, added, updated, restored, or removed a meal/oil/ingredient, you MUST emit the corresponding entry in 'dishes', 'updates', or 'deleteMealIds' in THIS exact JSON response. NEVER claim you changed the log if those arrays are empty. " +
                            "If the user says 'there was oil used', 'add oil back', or 'just assume' for an existing meal, immediately emit updates: [{mealId, newOilGrams: 5}] (1 tsp = 5g default). " +
                            "DECOMPOSE EXPLICIT RECIPES: Whenever the user lists specific ingredients or amounts for a dish (e.g., eggs + onion + tomato + 5g oil, or a custom shake with exact ml/g), emit EVERY listed ingredient individually with its exact weight — NEVER drop vegetables (onion, tomato, etc.) and NEVER replace them with a generic composite dish. Only use default recipe ingredients when the user gives a dish name with no ingredient list. " +
                            "SAVED & RECENT REPLAY: When the user refers to a meal matching an entry in 'Saved' or 'Recent (14d)' (e.g. 'shake', 'my shake', 'same breakfast as yesterday') with NO ingredient changes, set 'reuseRef' to its exact [ref=...] value (e.g. 'S:CUST_123' or 'H:42'), set 'servings' (default 1, or 0.5/2 etc.), and leave 'ingredients' EMPTY — the app copies exact stored grams deterministically. Prefer Saved > most frequent > most recent. If the user tweaks an ingredient (e.g. 'shake without honey', '30g pb instead'), omit 'reuseRef' and emit the full modified 'ingredients' list using the ingredients listed in that entry. Only ask to clarify (with empty 'dishes') when two saved/recent meals genuinely tie on a vague shorthand. " +
                            "POOLED QUANTITIES: When the user writes 'X g TOTAL across N slices/rotis' (e.g. '8g desi ghee TOTAL across 3 rotis', '10g white sugar TOTAL across 3 slices'), record that weight ONCE (8g, 10g) — NEVER multiply it per slice/roti. " +
                            "EXACT WEIGHTS & OIL: Copy stated gram/ml weights verbatim (do NOT inflate 5g/1 tsp oil into 50g/55g or add veggie weights into oil). Standard unweighed defaults: 1 tsp oil/ghee=5g, 1 tbsp=15g, 1 medium egg=50g edible, 1 small onion=40g, 1 small tomato=50g. Set isOil=true ONLY for pure oils, ghee, butter, or vanaspati (never for eggs, nuts, peanut butter, milk, or veggies). " +
                            "QUALIFIERS: Preserve nutrition qualifiers verbatim in ingredient 'name' (e.g., 'toned milk', 'double toned milk', 'skim milk', 'full cream milk', 'dry oats', 'boiled egg', 'raw egg', 'brown bread', 'white bread', 'white sugar', 'desi ghee'). Do NOT drop 'toned'/'skim'/'dry'/'boiled'. " +
                            "Never skip oil/ghee/butter/sugar when logging food; never invent calorie/macro numbers in 'reply' for logs/edits (the app computes exact totals from IFCT 2017 tables). " +
                            "English slang: 'mb' = 'my bad' (NOT marie biscuit). " +
                            "For normal chat, feelings, or venting, respond like a genuine, calm, thoughtful friend — do NOT force protein/diet/chana/milk advice into non-food conversations. " +
                            "Match the user's exact language strictly (English stays English unless they actually use Hindi words). Keep replies short and natural.\n" +
                            "VERIFIED RECIPES (id|name|unit):\n" + catalog.compactRecipeIndex()
                    )
                    put("input", inputs)
                    put("response_format", JSONObject().apply {
                        put("type", "text")
                        put("mime_type", "application/json")
                        put("schema", buildActionSchema())
                    })
                }
            }
            val rawBody = execRes.getOrElse { e ->
                val msg = e.message.orEmpty()
                val friendly = if (msg.contains("high demand", ignoreCase = true) || msg.contains("503") || msg.contains("429")) {
                    "All free-tier Gemini models are busy right now (high demand). Your offline IFCT database still works — try again in a minute."
                } else if (e is java.net.SocketTimeoutException) {
                    "Timed out across all Gemini models — check connection or try again in a minute."
                } else {
                    msg.ifBlank { "Network or parsing error" }
                }
                return@withContext AiParseResult.Failure(friendly)
            }

            run {
                val text = extractInteractionText(JSONObject(rawBody))
                    .replace(Regex("^```json\\s*"), "")
                    .replace(Regex("```\\s*$"), "")
                    .trim()
                val parsed = JSONObject(text)
                val validIds = recentMeals.map { it.id }.toSet()
                val actions = mutableListOf<AiAction>()

                // Parse delete actions (strictly validated against real meal IDs)
                parsed.optJSONArray("deleteMealIds")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val id = arr.optLong(i, -1L)
                        if (id in validIds) actions.add(AiAction.DeleteMeal(id))
                    }
                }

                // Parse update actions (strictly validated against real meal IDs)
                parsed.optJSONArray("updates")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val u = arr.getJSONObject(i)
                        val id = u.optLong("mealId", -1L)
                        if (id !in validIds) continue
                        val newServings = if (u.has("newServings") && !u.isNull("newServings")) {
                            u.optDouble("newServings").takeIf { it.isFinite() && it > 0.0 }
                        } else null
                        val newLabel = u.optString("newUnitLabel", "").takeIf { it.isNotBlank() }
                        val newOil = if (u.has("newOilGrams") && !u.isNull("newOilGrams")) {
                            u.optDouble("newOilGrams").takeIf { it.isFinite() && it >= 0.0 }
                        } else null
                        if (newServings != null || newOil != null) {
                            actions.add(AiAction.UpdateMeal(id, newServings, newLabel, newOil))
                        }
                    }
                }

                // Parse new dishes
                val dishesArr = parsed.optJSONArray("dishes") ?: JSONArray()
                val (meals, sanityWarnings) = resolveDishesArray(
                    dishesArr = dishesArr,
                    dateKey = dateKey,
                    defaultSlot = defaultSlot,
                    userText = userText,
                    templates = allTemplates,
                    allowFuzzyRecipeMatch = photoPath == null
                )

                val baseReply = parsed.optString("reply", "").trim()
                val reply = if (sanityWarnings.isEmpty()) baseReply else {
                    listOf(baseReply, sanityWarnings.joinToString("\n"))
                        .filter { it.isNotBlank() }
                        .joinToString("\n")
                }
                if (meals.isEmpty() && actions.isEmpty() && reply.isBlank()) {
                    AiParseResult.Failure("No response or food items detected.")
                } else {
                    AiParseResult.Success(meals = meals, actions = actions, reply = reply)
                }
            }
        } catch (e: java.net.SocketTimeoutException) {
            AiParseResult.Failure("Timed out on $activeModel — try gemini-3.1-flash-lite in Settings.")
        } catch (e: Exception) {
            AiParseResult.Failure(e.message ?: "Network or parsing error")
        }
    }

    internal fun resolveDishesArray(
        dishesArr: JSONArray,
        dateKey: String,
        defaultSlot: MealSlot,
        userText: String = "",
        templates: List<MealTemplateRef> = emptyList(),
        allowFuzzyRecipeMatch: Boolean = true
    ): Pair<List<LoggedMeal>, List<String>> {
        val maxStatedOilG = extractMaxStatedOilGrams(userText)
        val templateByRef = templates.associateBy { it.refId }
        val skipCanonicalRecipe = hasExplicitPrepModifier(userText)
        val meals = mutableListOf<LoggedMeal>()
        val warnings = mutableListOf<String>()

        for (i in 0 until dishesArr.length()) {
            val d = dishesArr.getJSONObject(i)
            val dishName = d.optString("dishName", "").ifBlank { "Meal Item" }
            val slotStr = d.optString("mealType", "").uppercase()
            val slot = MealSlot.entries.firstOrNull { it.name == slotStr } ?: defaultSlot
            val unitLabel = d.optString("portionLabel", "1 serving").ifBlank { "1 serving" }
            val ingArr = d.optJSONArray("ingredients") ?: JSONArray()
            val reuseRef = d.optString("reuseRef", "").trim().takeIf { it.isNotBlank() }
            val recipeId = d.optString("recipeId", "").trim().takeIf { it.isNotBlank() }
            val explicitServings = if (d.has("servings") && !d.isNull("servings")) d.optDouble("servings", Double.NaN) else Double.NaN
            val servings = when {
                explicitServings.isFinite() && explicitServings > 0.0 -> explicitServings.coerceIn(0.15, 25.0)
                else -> Regex("^(\\d+(?:\\.\\d+)?)").find(unitLabel.trim())?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                    ?.takeIf { it in 0.15..25.0 } ?: 1.0
            }

            // 1. Exact replay path: copy stored Saved/Recent ingredients verbatim when reuseRef matches and no inline overrides were given
            val matchedTemplate = reuseRef?.let { templateByRef[it] }
            if (matchedTemplate != null && ingArr.length() == 0) {
                val replayedIngs = matchedTemplate.ingredients.map { ing ->
                    ing.copy(
                        id = 0L,
                        grams = FoodCatalog.round1(ing.grams * servings)
                    )
                }
                val resolvedName = if (dishName == "Meal Item") matchedTemplate.name else dishName
                val resolvedLabel = when {
                    servings != 1.0 && unitLabel == "1 serving" ->
                        "${com.nofudge.app.domain.LocalMealParser.fmt(servings)}× ${matchedTemplate.unitLabel}"
                    unitLabel == "1 serving" -> matchedTemplate.unitLabel
                    else -> unitLabel
                }
                meals.add(
                    LoggedMeal(
                        dateKey = dateKey,
                        name = resolvedName,
                        mealSlot = slot,
                        servings = servings,
                        unitLabel = resolvedLabel,
                        originTag = matchedTemplate.originTag,
                        ingredients = replayedIngs
                    )
                )
                continue
            }

            // 2. Canonical built-in/custom recipe lock: exact recipeId (or fuzzy dishName fallback on text-only logs)
            // Only applies when Gemini didn't emit explicit ingredients and user didn't request a prep/oil override.
            if (reuseRef == null && ingArr.length() == 0 && !skipCanonicalRecipe) {
                val exactHit = recipeId?.let { catalog.recipeById(it) }
                val recipeHit = exactHit
                    ?: if (allowFuzzyRecipeMatch) (catalog.bestMatch(dishName, minScore = 0.78)?.first as? CatalogEntry.Recipe)?.def else null
                if (recipeHit != null) {
                    val resolvedLabel = if (unitLabel == "1 serving") {
                        "${com.nofudge.app.domain.LocalMealParser.fmt(servings)} ${com.nofudge.app.domain.LocalMealParser.pluralize(recipeHit.defaultUnit, servings)}"
                    } else unitLabel
                    meals.add(
                        LoggedMeal(
                            dateKey = dateKey,
                            name = recipeHit.name,
                            mealSlot = slot,
                            servings = servings,
                            unitLabel = resolvedLabel,
                            originTag = if (recipeHit.source == FoodSource.CUSTOM) "Custom" else "AI→DB",
                            ingredients = catalog.buildLoggedIngredients(recipeHit, servings)
                        )
                    )
                    continue
                }
            }

            val loggedIngs = mutableListOf<LoggedIngredient>()
            var verifiedCount = 0

            for (j in 0 until ingArr.length()) {
                val io = ingArr.getJSONObject(j)
                val name = io.optString("name", "").trim()
                val rawGrams = io.optDouble("grams", 0.0)
                if (name.isEmpty() || !rawGrams.isFinite() || rawGrams <= 0.0) continue
                val grams = rawGrams.coerceIn(0.5, 2000.0)
                val isOil = io.optBoolean("isOil", false)

                val dbHit = catalog.bestRawFoodMatch(name, minScore = 0.56)
                if (dbHit != null) {
                    verifiedCount++
                    val looksLikePureFat = isOil && dbHit.per100.fat >= 75.0 ||
                        dbHit.group.contains("Oil", ignoreCase = true) ||
                        dbHit.name.equals("Ghee", ignoreCase = true)
                    loggedIngs.add(
                        LoggedIngredient(
                            foodId = dbHit.id,
                            name = dbHit.name,
                            source = dbHit.source,
                            grams = FoodCatalog.round1(grams),
                            isOil = looksLikePureFat,
                            per100 = dbHit.per100
                        )
                    )
                } else {
                    val fbP = io.optDouble("p", 0.0).coerceIn(0.0, 100.0)
                    val fbC = io.optDouble("c", 0.0).coerceIn(0.0, 100.0)
                    val fbF = io.optDouble("f", 0.0).coerceIn(0.0, 100.0)
                    val fbFib = io.optDouble("fib", 0.0).coerceIn(0.0, 80.0)
                    val atwater = fbP * 4.0 + fbC * 4.0 + fbF * 9.0
                    val fbKcal = io.optDouble("kcal", atwater).coerceIn(0.0, 900.0)
                    val cleanKcal = if (fbKcal <= 0.0 || kotlin.math.abs(fbKcal - atwater) > 35.0) atwater else fbKcal
                    loggedIngs.add(
                        LoggedIngredient(
                            foodId = "AI_EST_${name.lowercase().replace(Regex("[^a-z0-9]"), "_")}",
                            name = name,
                            source = FoodSource.AI_EST,
                            grams = FoodCatalog.round1(grams),
                            isOil = isOil && fbF >= 75.0,
                            per100 = Macros(
                                kcal = FoodCatalog.round1(cleanKcal),
                                protein = FoodCatalog.round1(fbP),
                                carbs = FoodCatalog.round1(fbC),
                                fat = FoodCatalog.round1(fbF),
                                fiber = FoodCatalog.round1(fbFib)
                            )
                        )
                    )
                }
            }

            if (loggedIngs.isNotEmpty()) {
                val oilTotal = loggedIngs.filter { it.isOil }.sumOf { it.grams }
                if (maxStatedOilG != null && oilTotal > maxStatedOilG * 2.0 && oilTotal >= 20.0) {
                    warnings.add(
                        "Check oil/ghee on \"$dishName\": AI logged ${FoodCatalog.round1(oilTotal)}g fat, but your message only mentions up to ${FoodCatalog.round1(maxStatedOilG)}g. Tap Edit to adjust."
                    )
                }
                val origin = when {
                    verifiedCount == loggedIngs.size -> "AI→DB"
                    verifiedCount > 0 -> "AI→DB+"
                    else -> "AI Est."
                }
                meals.add(
                    LoggedMeal(
                        dateKey = dateKey,
                        name = dishName,
                        mealSlot = slot,
                        servings = 1.0,
                        unitLabel = unitLabel,
                        originTag = origin,
                        ingredients = loggedIngs
                    )
                )
            }
        }
        return meals to warnings
    }

    internal fun extractMaxStatedOilGrams(userText: String): Double? {
        if (userText.isBlank()) return null
        val lower = userText.lowercase()
        val found = mutableListOf<Double>()
        // Match "<num> g/tsp/tbsp (optional parenthetical) (optional words) oil/ghee/butter", skipping nut butters
        val rx = Regex("""(\d+(?:\.\d+)?)\s*(g|gm|gms|gram|grams|ml|tsp|teaspoon|tbsp|tablespoon)?\s+(?:\([^)]*\)\s*)?(?:[a-z]+\s+){0,2}(oil|ghee|butter|tel|makkhan)\b""")
        for (m in rx.findAll(lower)) {
            val matchText = m.value
            if (Regex("""\b(peanut|almond|cashew|hazelnut|walnut|sesame|seed|nut|cocoa|shea)\s+butter\b""").containsMatchIn(matchText)) {
                continue
            }
            val qty = m.groupValues[1].toDoubleOrNull() ?: continue
            val unit = m.groupValues[2]
            val grams = when {
                unit.startsWith("tbsp") || unit.startsWith("tablespoon") -> qty * 15.0
                unit.startsWith("tsp") || unit.startsWith("teaspoon") -> qty * 5.0
                unit in setOf("g", "gm", "gms", "gram", "grams", "ml") -> qty
                else -> continue
            }
            if (grams > 0.0) found.add(grams)
        }
        return found.maxOrNull()
    }

    private fun runQuickChat(apiKey: String, model: String, userText: String, contextSummary: String): AiParseResult {
        val (_, execRes) = executeWithFallback(apiKey, model) { m ->
            JSONObject().apply {
                put("model", m)
                put("store", false)
                put("generation_config", JSONObject().put("thinking_level", "minimal"))
                put(
                    "system_instruction",
                    "You are SludgeFree, a grounded, genuine AI sitting inside a diet app — not a cheesy fitness bro. When the user isn't talking about food, just talk like a real, supportive, calm human (NO forcing protein goals, roasted chana, warm milk, or 'crush those numbers'!). If they are tired or down, just acknowledge it honestly without pivoting to diet tips. Match the user's exact language strictly (English stays English; only use Hinglish if they use Hindi words). Keep replies short and natural (1-2 sentences)."
                )
                put("input", "$contextSummary\nUser: $userText")
            }
        }
        return execRes.fold(
            onSuccess = { rawBody ->
                val reply = runCatching { extractInteractionText(JSONObject(rawBody)).trim() }.getOrDefault("")
                if (reply.isBlank()) AiParseResult.Failure("Empty reply from AI.")
                else AiParseResult.Success(reply = reply)
            },
            onFailure = { e ->
                val msg = e.message.orEmpty()
                val friendly = if (msg.contains("high demand", ignoreCase = true) || msg.contains("503") || msg.contains("429")) {
                    "All free-tier Gemini models are busy right now (high demand). Your offline IFCT database still works — try again in a minute."
                } else if (e is java.net.SocketTimeoutException) {
                    "Timed out across all Gemini models — check connection or try again in a minute."
                } else {
                    msg.ifBlank { "Network error" }
                }
                AiParseResult.Failure(friendly)
            }
        )
    }

    private fun buildContextSummary(
        recentMeals: List<LoggedMeal>,
        recentMessages: List<ChatMessage>,
        todayTotals: Macros,
        targets: DailyTargets,
        savedTemplates: List<MealTemplateRef> = emptyList(),
        recentTemplates: List<MealTemplateRef> = emptyList()
    ): String {
        val sb = StringBuilder()
        sb.append("Today: ${todayTotals.roundedKcal}/${targets.kcal} kcal, P ${todayTotals.protein.toInt()}/${targets.proteinG}g, C ${todayTotals.carbs.toInt()}/${targets.carbsG}g, F ${todayTotals.fat.toInt()}/${targets.fatG}g\n")
        if (savedTemplates.isNotEmpty()) {
            sb.append("Saved:\n")
            savedTemplates.take(15).forEach { t ->
                val aliasPart = if (t.aliases.isNotEmpty()) " | aliases: ${t.aliases.take(3).joinToString(", ")}" else ""
                sb.append("[ref=${t.refId}] ${t.name} (${t.unitLabel}, ${t.macros.roundedKcal} kcal$aliasPart | ${formatTemplateIngredients(t)})\n")
            }
        }
        if (recentTemplates.isNotEmpty()) {
            sb.append("Recent (14d):\n")
            recentTemplates.take(12).forEach { t ->
                val whenTag = if (t.isYesterday) ", yesterday" else ""
                sb.append("[ref=${t.refId}] ${t.name} (${t.unitLabel}, ${t.macros.roundedKcal} kcal, ${t.frequency}x$whenTag | ${formatTemplateIngredients(t)})\n")
            }
        }
        if (recentMeals.isNotEmpty()) {
            sb.append("Currently logged meals (SOURCE OF TRUTH — anything NOT here was deleted):\n")
            recentMeals.takeLast(8).forEach { m ->
                val oilStr = m.primaryOilIngredient?.let { ", oil=${it.grams.toInt()}g" }.orEmpty()
                sb.append("[id=${m.id}] ${m.name} (${m.unitLabel}, servings=${m.servings}$oilStr)\n")
            }
        } else {
            sb.append("Currently logged meals: NONE (treat any earlier meal mentions in chat as already removed).\n")
        }
        if (recentMessages.isNotEmpty()) {
            sb.append("Recent chat:\n")
            recentMessages.takeLast(6).forEach { msg ->
                val who = if (msg.role == ChatRole.USER) "U" else "A"
                sb.append("$who: ${msg.text.take(100)}\n")
            }
        }
        return sb.toString().trim()
    }

    private fun formatTemplateIngredients(t: MealTemplateRef): String {
        return t.ingredients.take(6).joinToString(", ") { ing ->
            val shortName = ing.name.substringBefore(" (").take(22).trim()
            "${com.nofudge.app.domain.LocalMealParser.fmt(ing.grams)}g $shortName"
        }
    }

    private fun isLikelyCasualChat(text: String): Boolean {
        val lower = text.trim().lowercase()
        if (lower.isEmpty()) return false
        val hasNumber = Regex("\\d").containsMatchIn(lower)
        val hasEditIntent = Regex("\\b(actually|only|instead|change|update|make|set|remove|delete|drop|skip|fix|wrong|oops|mb|my bad|half|double|less|more)\\b")
            .containsMatchIn(lower)
        val hasMealVerb = Regex("\\b(ate|had|eaten|drank|khaya|khayi|khaye|piya|katori|roti|chilla|chila|dal|paneer|rice|chawal|egg|anda|whey|oats|dosa|idli|paratha|biryani|sabzi|poha|chai|coffee|shake|samosa|maggi|milk|curd|dahi|chicken|ghee|butter|oil|gram|gm|ml)\\b")
            .containsMatchIn(lower)
        if (hasNumber || hasEditIntent || hasMealVerb) return false
        return lower.endsWith("?") ||
            Regex("^(hi|hey|yo|hello|sup|hii+|namaste|hola|thanks|thank you|ok|okay|cool|nice|who|what|why|how|when|where|can|should|is|are|do|does|tell|suggest|recommend|explain|compare|kya|kaun|kaise|bata|bhai)\\b")
                .containsMatchIn(lower) ||
            lower.split(" ").size <= 5
    }

    private fun hasExplicitPrepModifier(text: String): Boolean {
        val lower = text.lowercase()
        return Regex("\\b(no|without|zero|extra|less|more|low|heavy|added|skip|bina)\\s+(oil|ghee|butter|tel|makkhan|sugar|cheeni|salt|malai|cream|cheese|paneer|sauce)\\b")
            .containsMatchIn(lower)
    }

    private fun buildActionSchema(): JSONObject = JSONObject().apply {
        put("type", "object")
        put("required", JSONArray(listOf("reply", "dishes")))
        put("properties", JSONObject().apply {
            put("reply", JSONObject().put("type", "string"))
            put("deleteMealIds", JSONObject().put("type", "array").put("items", JSONObject().put("type", "integer")))
            put("updates", JSONObject().apply {
                put("type", "array")
                put("items", JSONObject().apply {
                    put("type", "object")
                    put("required", JSONArray(listOf("mealId")))
                    put("properties", JSONObject().apply {
                        put("mealId", JSONObject().put("type", "integer"))
                        put("newServings", JSONObject().put("type", "number"))
                        put("newUnitLabel", JSONObject().put("type", "string"))
                        put("newOilGrams", JSONObject().put("type", "number"))
                    })
                })
            })
            put("dishes", JSONObject().apply {
                put("type", "array")
                put("items", JSONObject().apply {
                    put("type", "object")
                    put("required", JSONArray(listOf("dishName", "portionLabel")))
                    put("properties", JSONObject().apply {
                        put("dishName", JSONObject().put("type", "string"))
                        put("portionLabel", JSONObject().put("type", "string"))
                        put("reuseRef", JSONObject().put("type", "string"))
                        put("recipeId", JSONObject().put("type", "string"))
                        put("servings", JSONObject().put("type", "number"))
                        put("mealType", JSONObject().put("type", "string").put("enum", JSONArray(listOf("breakfast", "lunch", "dinner", "snack"))))
                        put("ingredients", JSONObject().apply {
                            put("type", "array")
                            put("items", JSONObject().apply {
                                put("type", "object")
                                put("required", JSONArray(listOf("name", "grams", "isOil")))
                                put("properties", JSONObject().apply {
                                    put("name", JSONObject().put("type", "string"))
                                    put("grams", JSONObject().put("type", "number"))
                                    put("isOil", JSONObject().put("type", "boolean"))
                                    put("kcal", JSONObject().put("type", "number"))
                                    put("p", JSONObject().put("type", "number"))
                                    put("c", JSONObject().put("type", "number"))
                                    put("f", JSONObject().put("type", "number"))
                                    put("fib", JSONObject().put("type", "number"))
                                })
                            })
                        })
                    })
                })
            })
        })
    }

    private fun extractInteractionText(root: JSONObject): String {
        val outputText = root.optString("output_text", "")
        if (outputText.isNotBlank()) return outputText
        val steps = root.optJSONArray("steps") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until steps.length()) {
            val step = steps.getJSONObject(i)
            if (step.optString("type") == "model_output") {
                val content = step.optJSONArray("content") ?: continue
                for (j in 0 until content.length()) {
                    val block = content.getJSONObject(j)
                    if (block.optString("type") == "text") {
                        sb.append(block.optString("text", ""))
                    }
                }
            }
        }
        return sb.toString()
    }

    private fun extractTotalTokens(rawBody: String): Long {
        return try {
            val u = JSONObject(rawBody).optJSONObject("usage") ?: return 0L
            val total = u.optLong("total_tokens", 0L)
            if (total > 0L) total else {
                u.optLong("total_input_tokens", u.optLong("input_tokens", 0L)) +
                    u.optLong("total_output_tokens", u.optLong("output_tokens", 0L))
            }
        } catch (_: Exception) {
            0L
        }
    }

    private fun extractErrorMessage(body: String): String {
        return try {
            val o = JSONObject(body)
            o.optJSONObject("error")?.optString("message") ?: body.take(180)
        } catch (_: Exception) {
            body.take(180)
        }
    }

    private fun elapsedSec(startNano: Long): String {
        val s = (System.nanoTime() - startNano) / 1_000_000_000.0
        return String.format(Locale.US, "%.1f", s)
    }

    private fun encodeImageFile(path: String): String? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var sample = 1
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxDim / sample > 768) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeFile(path, opts) ?: return null
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
            bmp.recycle()
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"

        fun copyPhotoToInternal(context: Context, uri: Uri): String? {
            return try {
                val dir = java.io.File(context.filesDir, "meal_photos").apply { mkdirs() }
                val dest = java.io.File(dir, "meal_${System.currentTimeMillis()}.jpg")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
                if (dest.exists() && dest.length() > 0) dest.absolutePath else null
            } catch (_: Exception) {
                null
            }
        }
    }
}
