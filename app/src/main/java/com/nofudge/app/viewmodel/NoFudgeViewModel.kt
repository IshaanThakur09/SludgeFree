package com.nofudge.app.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nofudge.app.BuildConfig
import com.nofudge.app.NoFudgeApp
import com.nofudge.app.data.AiParseResult
import com.nofudge.app.data.AiSettings
import com.nofudge.app.data.AiUsageSnapshot
import com.nofudge.app.data.AppUpdater
import com.nofudge.app.data.CatalogEntry
import com.nofudge.app.data.ChatMessage
import com.nofudge.app.data.ChatMessageType
import com.nofudge.app.data.ChatRole
import com.nofudge.app.data.DailySummary
import com.nofudge.app.data.DailyTargets
import com.nofudge.app.data.DownloadVerifyResult
import com.nofudge.app.data.FoodCatalog
import com.nofudge.app.data.FoodItem
import com.nofudge.app.data.FoodSource
import com.nofudge.app.data.GeminiMealParser
import com.nofudge.app.data.HapticSettings
import com.nofudge.app.data.LoggedIngredient
import com.nofudge.app.data.LoggedMeal
import com.nofudge.app.data.Macros
import com.nofudge.app.data.MealSlot
import com.nofudge.app.data.MealTemplateRef
import com.nofudge.app.data.RecipeDef
import com.nofudge.app.data.RecipeIngredientDef
import com.nofudge.app.data.ReleaseInfo
import com.nofudge.app.data.ThemeMode
import com.nofudge.app.data.UpdateCheckOutcome
import com.nofudge.app.data.UpdatePreferences
import com.nofudge.app.data.UpdateState
import com.nofudge.app.domain.ChatIntent
import com.nofudge.app.domain.LocalMealParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

enum class AppTab(val label: String) {
    CHAT("Chat"),
    FOODS("Foods"),
    HISTORY("History"),
    SETTINGS("Settings")
}

data class NoFudgeUiState(
    val activeTab: AppTab = AppTab.CHAT,
    val selectedDate: LocalDate = LocalDate.now(),
    val messages: List<ChatMessage> = emptyList(),
    val mealsById: Map<Long, LoggedMeal> = emptyMap(),
    val todayTotals: Macros = Macros(),
    val targets: DailyTargets = DailyTargets(),
    val aiSettings: AiSettings = AiSettings(),
    val aiUsage: AiUsageSnapshot = AiUsageSnapshot(),
    val themeMode: ThemeMode = ThemeMode.DARK,
    val hapticSettings: HapticSettings = HapticSettings(),
    val isAiBusy: Boolean = false,
    val pendingPhotoPath: String? = null,
    val searchQuery: String = "",
    val foodFilter: String = "All",
    val catalogResults: List<CatalogEntry> = emptyList(),
    val catalogStats: String = "",
    val historySummaries: List<DailySummary> = emptyList(),
    val quickLogTemplates: List<MealTemplateRef> = emptyList(),
    val savedFoodNames: Set<String> = emptySet(),
    val toastMessage: String? = null,
    val aiTestStatus: String? = null,
    val updatePrefs: UpdatePreferences = UpdatePreferences(),
    val updateState: UpdateState = UpdateState.Idle,
    val showUpdateDialog: Boolean = false
) {
    val dateKey: String get() = selectedDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
}

class NoFudgeViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as NoFudgeApp
    private val db = app.db
    private val store = app.settingsStore
    val catalog: FoodCatalog = app.catalog
    private val localParser = LocalMealParser(catalog)
    private val updater = AppUpdater()
    private val isUpdaterEnabled = !BuildConfig.DEBUG
    private var downloadJob: Job? = null
    private var awaitingInstallPermission = false
    private val _externalIntents = MutableSharedFlow<Intent>(extraBufferCapacity = 4)
    val externalIntents: SharedFlow<Intent> = _externalIntents.asSharedFlow()
    private val geminiParser = GeminiMealParser(catalog) { model, tokens, status, was429, was503 ->
        store.recordAiCall(model, tokens, status, was429, was503)
        _state.update { it.copy(aiUsage = store.loadAiUsage()) }
    }

    private val _state = MutableStateFlow(NoFudgeUiState())
    val state: StateFlow<NoFudgeUiState> = _state.asStateFlow()

    init {
        val targets = store.loadTargets()
        val ai = store.loadAiSettings()
        val theme = store.loadThemeMode()
        val haptics = store.loadHapticSettings()
        val updatePrefs = if (isUpdaterEnabled) store.loadUpdatePreferences() else UpdatePreferences(autoCheck = false)
        _state.update {
            it.copy(
                targets = targets,
                aiSettings = ai,
                aiUsage = store.loadAiUsage(),
                themeMode = theme,
                hapticSettings = haptics,
                catalogStats = buildCatalogStats(),
                updatePrefs = updatePrefs
            )
        }
        reloadDate(LocalDate.now())
        refreshCatalog()
        refreshHistory()

        if (isUpdaterEnabled) {
            viewModelScope.launch(Dispatchers.IO) { updater.cleanupOldApks(app) }
            val elapsed = System.currentTimeMillis() - updatePrefs.lastCheckMs
            if (updatePrefs.autoCheck && elapsed >= AppUpdater.CHECK_INTERVAL_MS) {
                checkForUpdates(manual = false)
            }
        }
    }

    private fun buildCatalogStats(): String =
        "${catalog.ifctCount()} IFCT 2017 · ${catalog.recipesCount()} Indian Dishes · ${catalog.pantryCount()} Pantry · ${catalog.customCount()} Saved"

    fun selectTab(tab: AppTab) {
        _state.update { it.copy(activeTab = tab) }
        if (tab == AppTab.HISTORY) refreshHistory()
        if (tab == AppTab.FOODS) refreshCatalog()
        if (tab == AppTab.SETTINGS) _state.update { it.copy(aiUsage = store.loadAiUsage()) }
    }

    fun resetAiUsageToday() {
        store.resetAiUsageToday()
        _state.update { it.copy(aiUsage = store.loadAiUsage(), toastMessage = "AI usage counter reset") }
    }

    fun saveAiLimits(dailyLimit: Int, rpmLimit: Int) {
        store.saveAiLimits(dailyLimit, rpmLimit)
        _state.update { it.copy(aiUsage = store.loadAiUsage(), toastMessage = "Usage limits updated") }
    }

    fun clearToast() {
        _state.update { it.copy(toastMessage = null) }
    }

    fun changeDate(deltaDays: Long) {
        val next = _state.value.selectedDate.plusDays(deltaDays)
        if (next.isAfter(LocalDate.now())) return
        reloadDate(next)
    }

    fun jumpToDate(date: LocalDate) {
        reloadDate(date)
        _state.update { it.copy(activeTab = AppTab.CHAT) }
    }

    private fun reloadDate(date: LocalDate) {
        val key = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val msgs = db.getMessagesForDate(key)
        val meals = db.getMealsForDate(key)
        val totals = meals.fold(Macros()) { acc, m -> acc + m.macros }
        val quickTemplates = computeQuickLogTemplates(key)
        _state.update {
            it.copy(
                selectedDate = date,
                messages = msgs,
                mealsById = meals.associateBy { m -> m.id },
                todayTotals = totals,
                quickLogTemplates = quickTemplates,
                savedFoodNames = catalog.savedFoodNames()
            )
        }
    }

    private fun buildSavedTemplates(): List<MealTemplateRef> {
        val defaultSlot = MealSlot.guessFromHour(LocalTime.now().hour)
        return catalog.savedRecipes().mapNotNull { def ->
            val ings = catalog.buildLoggedIngredients(def, 1.0)
            if (ings.isEmpty()) return@mapNotNull null
            MealTemplateRef(
                refId = "S:${def.id}",
                name = def.name,
                mealSlot = defaultSlot,
                unitLabel = "1 ${def.defaultUnit}",
                ingredients = ings,
                originTag = "Saved",
                aliases = def.aliases
            )
        }
    }

    private fun computeQuickLogTemplates(referenceDateKey: String): List<MealTemplateRef> {
        val saved = buildSavedTemplates()
        val recent = db.getRecentMealTemplates(referenceDateKey, daysBack = 14, limit = 20)
        val seen = mutableSetOf<String>()
        val combined = mutableListOf<MealTemplateRef>()
        for (t in saved + recent) {
            val k = FoodCatalog.normalize(t.name).ifBlank { t.name.trim().lowercase() }
            if (seen.add(k)) combined.add(t)
            if (combined.size >= 20) break
        }
        return combined
    }

    fun logQuickTemplate(template: MealTemplateRef) {
        val key = _state.value.dateKey
        val slot = if (template.originTag == "Repeated") template.mealSlot else MealSlot.guessFromHour(LocalTime.now().hour)
        val meal = LoggedMeal(
            dateKey = key,
            name = template.name,
            mealSlot = slot,
            servings = 1.0,
            unitLabel = template.unitLabel,
            originTag = template.originTag,
            ingredients = template.ingredients.map { it.copy(id = 0L) }
        )
        db.insertMessage(
            ChatMessage(
                dateKey = key,
                role = ChatRole.USER,
                type = ChatMessageType.TEXT,
                text = template.name
            )
        )
        persistMealsWithMessage(key, listOf(meal), replyText = "Logged ${template.name} (${template.originTag})")
        refreshHistory()
    }

    fun attachPhoto(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val path = GeminiMealParser.copyPhotoToInternal(app, uri)
            if (path != null) {
                _state.update { it.copy(pendingPhotoPath = path) }
            } else {
                _state.update { it.copy(toastMessage = "Couldn't read that photo") }
            }
        }
    }

    fun clearPendingPhoto() {
        _state.update { it.copy(pendingPhotoPath = null) }
    }

    fun sendChatMessage(rawText: String, forceAi: Boolean = false) {
        val text = rawText.trim()
        val photoPath = _state.value.pendingPhotoPath
        if (text.isEmpty() && photoPath == null) return

        val key = _state.value.dateKey
        val defaultSlot = MealSlot.guessFromHour(LocalTime.now().hour)

        val userMsg = ChatMessage(
            dateKey = key,
            role = ChatRole.USER,
            type = ChatMessageType.TEXT,
            text = text.ifEmpty { "Meal photo" },
            photoPath = photoPath
        )
        db.insertMessage(userMsg)
        _state.update { it.copy(pendingPhotoPath = null) }
        reloadDate(_state.value.selectedDate)

        // Photo, forced AI, or AI-first mode (default when key is configured) routes straight to Gemini
        val routeAiFirst = _state.value.aiSettings.isConfigured && _state.value.aiSettings.autoFallback
        if (photoPath != null || forceAi || routeAiFirst) {
            if (!_state.value.aiSettings.isConfigured) {
                db.insertMessage(
                    ChatMessage(
                        dateKey = key,
                        role = ChatRole.ASSISTANT,
                        type = ChatMessageType.ERROR,
                        text = "AI mode needs a free Gemini API key. Go to Settings → Optional AI Parser to paste your key (macros are still calculated locally from IFCT 2017!)."
                    )
                )
                reloadDate(_state.value.selectedDate)
                return
            }
            runAiParse(text, photoPath, key, defaultSlot, allowOfflineFallback = photoPath == null && !forceAi)
            return
        }

        handleOfflineParse(text, key, defaultSlot)
    }

    private fun handleOfflineParse(text: String, key: String, defaultSlot: MealSlot) {

        when (val intent = localParser.parse(text, key, defaultSlot)) {
            ChatIntent.Help -> {
                db.insertMessage(
                    ChatMessage(
                        dateKey = key,
                        role = ChatRole.ASSISTANT,
                        type = ChatMessageType.SUMMARY,
                        text = "Try natural English or Hinglish:\n• 2 besan ka chilla, 1 katori dahi\n• 3 boiled eggs and 2 brown bread\n• 100g paneer bhurji, 2 roti\n• set ghee to 1 tbsp\n• undo / summary / protein left?"
                    )
                )
                reloadDate(_state.value.selectedDate)
            }

            ChatIntent.Summary -> postSummaryReply(key, isRemaining = false)
            ChatIntent.Remaining -> postSummaryReply(key, isRemaining = true)

            ChatIntent.UndoLast -> {
                val lastMeal = db.getMealsForDate(key).lastOrNull()
                if (lastMeal == null) {
                    db.insertMessage(
                        ChatMessage(
                            dateKey = key,
                            role = ChatRole.ASSISTANT,
                            type = ChatMessageType.TEXT,
                            text = "No meals logged today yet."
                        )
                    )
                } else {
                    db.deleteMeal(lastMeal.id)
                    db.insertMessage(
                        ChatMessage(
                            dateKey = key,
                            role = ChatRole.ASSISTANT,
                            type = ChatMessageType.TEXT,
                            text = "Removed: ${lastMeal.name} (${lastMeal.macros.roundedKcal} kcal)."
                        )
                    )
                }
                reloadDate(_state.value.selectedDate)
                refreshHistory()
            }

            is ChatIntent.DeleteMatching -> {
                val qNorm = FoodCatalog.normalize(intent.query)
                val qTokens = qNorm.split(" ").filter { it.isNotEmpty() }
                val matchMeal = db.getMealsForDate(key).asReversed().firstOrNull { m ->
                    val nameNorm = FoodCatalog.normalize(m.name)
                    nameNorm.contains(qNorm) || qTokens.all { tok -> nameNorm.contains(tok) }
                }
                if (matchMeal != null) {
                    db.deleteMeal(matchMeal.id)
                    db.insertMessage(
                        ChatMessage(
                            dateKey = key,
                            role = ChatRole.ASSISTANT,
                            type = ChatMessageType.TEXT,
                            text = "Removed: ${matchMeal.name} (${matchMeal.unitLabel}, ${matchMeal.macros.roundedKcal} kcal)."
                        )
                    )
                    reloadDate(_state.value.selectedDate)
                    refreshHistory()
                } else if (_state.value.aiSettings.isConfigured && _state.value.aiSettings.autoFallback) {
                    runAiParse(text, null, key, defaultSlot)
                } else {
                    db.insertMessage(
                        ChatMessage(
                            dateKey = key,
                            role = ChatRole.ASSISTANT,
                            type = ChatMessageType.TEXT,
                            text = "Couldn't find a logged meal matching \"${intent.query}\" today."
                        )
                    )
                    reloadDate(_state.value.selectedDate)
                }
            }

            is ChatIntent.TweakLastOil -> {
                val lastMeal = db.getMealsForDate(key).lastOrNull()
                val oilIng = lastMeal?.primaryOilIngredient
                if (lastMeal != null && oilIng != null) {
                    db.updateIngredientGrams(oilIng.id, intent.newGrams)
                    db.insertMessage(
                        ChatMessage(
                            dateKey = key,
                            role = ChatRole.ASSISTANT,
                            type = ChatMessageType.TEXT,
                            text = "Updated ${lastMeal.name}: ${oilIng.name} → ${intent.label} (${intent.newGrams.roundToInt()}g). Macros recalculated!"
                        )
                    )
                } else {
                    db.insertMessage(
                        ChatMessage(
                            dateKey = key,
                            role = ChatRole.ASSISTANT,
                            type = ChatMessageType.TEXT,
                            text = "No editable oil/ghee found in your last meal — expand its ingredients to edit manually."
                        )
                    )
                }
                reloadDate(_state.value.selectedDate)
                refreshHistory()
            }

            is ChatIntent.TweakLastPortion -> {
                val lastMeal = db.getMealsForDate(key).lastOrNull()
                if (lastMeal != null) {
                    db.updateMealServings(lastMeal, lastMeal.servings * intent.multiplier)
                    db.insertMessage(
                        ChatMessage(
                            dateKey = key,
                            role = ChatRole.ASSISTANT,
                            type = ChatMessageType.TEXT,
                            text = "Scaled ${lastMeal.name} by ${LocalMealParser.fmt(intent.multiplier)}×."
                        )
                    )
                } else {
                    db.insertMessage(
                        ChatMessage(
                            dateKey = key,
                            role = ChatRole.ASSISTANT,
                            type = ChatMessageType.TEXT,
                            text = "No previous meal found to scale."
                        )
                    )
                }
                reloadDate(_state.value.selectedDate)
                refreshHistory()
            }

            is ChatIntent.LogMeals -> {
                if (intent.meals.isNotEmpty()) {
                    val savedIds = persistMealsWithMessage(key, intent.meals)
                    if (intent.unmatched.isNotEmpty()) {
                        handleUnmatched(key, intent.unmatched.joinToString(", "), defaultSlot, autoAi = _state.value.aiSettings.isConfigured && _state.value.aiSettings.autoFallback)
                    } else if (savedIds.isNotEmpty()) {
                        reloadDate(_state.value.selectedDate)
                    }
                    refreshHistory()
                } else {
                    val unmatchedText = intent.unmatched.joinToString(", ").ifBlank { text }
                    handleUnmatched(
                        key = key,
                        unmatched = unmatchedText,
                        defaultSlot = defaultSlot,
                        autoAi = _state.value.aiSettings.isConfigured && _state.value.aiSettings.autoFallback
                    )
                }
            }
        }
    }

    private fun persistMealsWithMessage(
        dateKey: String,
        meals: List<LoggedMeal>,
        replyText: String = ""
    ): List<Long> {
        val msgId = db.insertMessage(
            ChatMessage(
                dateKey = dateKey,
                role = ChatRole.ASSISTANT,
                type = ChatMessageType.MEAL_LOG,
                text = replyText.ifBlank { "Logged ${meals.size} item${if (meals.size > 1) "s" else ""}" }
            )
        )
        val ids = meals.map { m -> db.insertMeal(m.copy(messageId = msgId)) }
        db.updateMessageMealIds(msgId, ids)
        reloadDate(_state.value.selectedDate)
        return ids
    }

    private fun handleUnmatched(key: String, unmatched: String, defaultSlot: MealSlot, autoAi: Boolean) {
        if (autoAi) {
            runAiParse(unmatched, null, key, defaultSlot)
            return
        }
        db.insertMessage(
            ChatMessage(
                dateKey = key,
                role = ChatRole.ASSISTANT,
                type = ChatMessageType.UNMATCHED,
                text = "No exact match in local IFCT database for: \"$unmatched\"",
                unmatchedQuery = unmatched
            )
        )
        reloadDate(_state.value.selectedDate)
    }

    fun retryUnmatchedWithAi(query: String) {
        val key = _state.value.dateKey
        if (!_state.value.aiSettings.isConfigured) {
            _state.update { it.copy(toastMessage = "Add a free Gemini key in Settings first", activeTab = AppTab.SETTINGS) }
            return
        }
        runAiParse(query, null, key, MealSlot.guessFromHour(LocalTime.now().hour))
    }

    private fun runAiParse(
        text: String,
        photoPath: String?,
        key: String,
        defaultSlot: MealSlot,
        allowOfflineFallback: Boolean = false
    ) {
        viewModelScope.launch {
            _state.update { it.copy(isAiBusy = true) }
            val recentMeals = db.getMealsForDate(key)
            val activeMealIds = recentMeals.map { it.id }.toSet()
            val recentMsgs = db.getMessagesForDate(key).dropLast(1).filter { msg ->
                msg.type != ChatMessageType.MEAL_LOG || msg.mealIds.any { it in activeMealIds }
            }
            val curTotals = recentMeals.fold(Macros()) { acc, m -> acc + m.macros }
            val savedTemplates = buildSavedTemplates()
            val recentTemplates = db.getRecentMealTemplates(key, daysBack = 14, limit = 12)
            when (
                val res = geminiParser.parseMeal(
                    context = app,
                    settings = _state.value.aiSettings,
                    userText = text,
                    photoPath = photoPath,
                    dateKey = key,
                    defaultSlot = defaultSlot,
                    recentMeals = recentMeals,
                    recentMessages = recentMsgs,
                    todayTotals = curTotals,
                    targets = _state.value.targets,
                    savedTemplates = savedTemplates,
                    recentTemplates = recentTemplates
                )
            ) {
                is AiParseResult.Success -> {
                    var didMutate = false
                    res.actions.forEach { act ->
                        when (act) {
                            is com.nofudge.app.data.AiAction.DeleteMeal -> {
                                db.deleteMeal(act.mealId)
                                didMutate = true
                            }
                            is com.nofudge.app.data.AiAction.UpdateMeal -> {
                                val target = db.getMealsForDate(key).firstOrNull { it.id == act.mealId }
                                if (target != null) {
                                    if (act.newServings != null) {
                                        db.updateMealServings(target, act.newServings, act.newUnitLabel)
                                    }
                                    if (act.newOilGrams != null) {
                                        val refreshed = db.getMealsForDate(key).firstOrNull { it.id == act.mealId }
                                        refreshed?.primaryOilIngredient?.let { oil ->
                                            db.updateIngredientGrams(oil.id, act.newOilGrams)
                                        }
                                    }
                                    didMutate = true
                                }
                            }
                        }
                    }

                    if (res.meals.isNotEmpty()) {
                        persistMealsWithMessage(key, res.meals, replyText = res.reply)
                        refreshHistory()
                    } else {
                        if (didMutate) {
                            reloadDate(_state.value.selectedDate)
                            refreshHistory()
                        }
                        if (res.reply.isNotBlank()) {
                            db.insertMessage(
                                ChatMessage(
                                    dateKey = key,
                                    role = ChatRole.ASSISTANT,
                                    type = ChatMessageType.TEXT,
                                    text = res.reply
                                )
                            )
                            reloadDate(_state.value.selectedDate)
                        }
                    }
                }
                is AiParseResult.Failure -> {
                    val offlineRecovered = if (allowOfflineFallback && text.isNotBlank()) {
                        tryOfflineFallback(text, key, defaultSlot)
                    } else false
                    if (!offlineRecovered) {
                        db.insertMessage(
                            ChatMessage(
                                dateKey = key,
                                role = ChatRole.ASSISTANT,
                                type = ChatMessageType.ERROR,
                                text = "AI parse failed: ${res.error}\nYou can still log manually from the Foods tab."
                            )
                        )
                        reloadDate(_state.value.selectedDate)
                    }
                }
            }
            _state.update { it.copy(isAiBusy = false) }
        }
    }

    private fun tryOfflineFallback(text: String, key: String, defaultSlot: MealSlot): Boolean {
        return when (val intent = localParser.parse(text, key, defaultSlot)) {
            is ChatIntent.LogMeals -> {
                if (intent.meals.isNotEmpty() && intent.unmatched.isEmpty()) {
                    persistMealsWithMessage(key, intent.meals, replyText = "AI busy — logged offline via IFCT DB.")
                    refreshHistory()
                    true
                } else false
            }
            is ChatIntent.UndoLast -> {
                db.getMealsForDate(key).lastOrNull()?.let { m ->
                    db.deleteMeal(m.id)
                    db.insertMessage(
                        ChatMessage(
                            dateKey = key,
                            role = ChatRole.ASSISTANT,
                            type = ChatMessageType.TEXT,
                            text = "Removed offline: ${m.name}."
                        )
                    )
                    reloadDate(_state.value.selectedDate)
                    refreshHistory()
                    true
                } ?: false
            }
            else -> false
        }
    }

    private fun postSummaryReply(dateKey: String, isRemaining: Boolean) {
        val t = _state.value.targets
        val cur = db.getMealsForDate(dateKey).fold(Macros()) { a, m -> a + m.macros }
        val text = if (isRemaining) {
            val remK = (t.kcal - cur.roundedKcal)
            val remP = (t.proteinG - cur.protein).roundToInt()
            val remC = (t.carbsG - cur.carbs).roundToInt()
            val remF = (t.fatG - cur.fat).roundToInt()
            val remFib = (t.fiberG - cur.fiber).roundToInt()
            "Remaining today:\n• Calories: ${remK} kcal ${if (remK < 0) "(over)" else "left"}\n• Protein: ${remP}g\n• Carbs: ${remC}g\n• Fat: ${remF}g\n• Fiber: ${remFib}g"
        } else {
            "Today's totals:\n• Calories: ${cur.roundedKcal} / ${t.kcal} kcal\n• Protein: ${LocalMealParser.fmt(cur.protein)} / ${t.proteinG}g\n• Carbs: ${LocalMealParser.fmt(cur.carbs)} / ${t.carbsG}g\n• Fat: ${LocalMealParser.fmt(cur.fat)} / ${t.fatG}g\n• Fiber: ${LocalMealParser.fmt(cur.fiber)} / ${t.fiberG}g"
        }
        db.insertMessage(
            ChatMessage(
                dateKey = dateKey,
                role = ChatRole.ASSISTANT,
                type = ChatMessageType.SUMMARY,
                text = text
            )
        )
        reloadDate(_state.value.selectedDate)
    }

    fun updateIngredientGrams(ingredientId: Long, grams: Double) {
        db.updateIngredientGrams(ingredientId, grams)
        reloadDate(_state.value.selectedDate)
        refreshHistory()
    }

    fun scaleMeal(meal: LoggedMeal, newServings: Double) {
        db.updateMealServings(meal, newServings)
        reloadDate(_state.value.selectedDate)
        refreshHistory()
    }

    fun updateMealSlot(mealId: Long, slot: MealSlot) {
        db.updateMealSlot(mealId, slot)
        reloadDate(_state.value.selectedDate)
    }

    fun deleteMeal(mealId: Long) {
        db.deleteMeal(mealId)
        reloadDate(_state.value.selectedDate)
        refreshHistory()
        _state.update { it.copy(toastMessage = "Meal removed") }
    }

    fun saveMealAsCustomFood(meal: LoggedMeal) {
        val normName = FoodCatalog.normalize(meal.name)
        if (normName in catalog.savedFoodNames()) {
            _state.update { it.copy(toastMessage = "\"${meal.name}\" is already saved to My Foods", savedFoodNames = catalog.savedFoodNames()) }
            return
        }
        val m = meal.macros
        val safeServings = meal.servings.coerceAtLeast(0.1)
        val totalGrams = meal.ingredients.sumOf { it.grams }.coerceAtLeast(10.0)
        val perUnitGrams = totalGrams / safeServings
        val per100Scale = 100.0 / totalGrams
        val id = "CUST_${System.currentTimeMillis()}"
        val hasOnlyDbIngs = meal.ingredients.all { it.source != FoodSource.AI_EST }
        val autoAliases = listOf(meal.name.trim().lowercase()).filter { it.isNotEmpty() }

        if (hasOnlyDbIngs && meal.ingredients.size > 1) {
            val recipe = RecipeDef(
                id = id,
                name = meal.name,
                category = "My Saved",
                defaultUnit = meal.unitLabel.replace(Regex("^[0-9.]+\\s*"), "").ifBlank { "serving" },
                unitAliases = listOf("serving", "pc", "piece", "katori", "plate"),
                aliases = autoAliases,
                ingredients = meal.ingredients.map {
                    RecipeIngredientDef(
                        foodId = it.foodId,
                        grams = FoodCatalog.round1(it.grams / safeServings),
                        isOil = it.isOil
                    )
                },
                source = FoodSource.CUSTOM
            )
            db.saveCustomRecipe(recipe)
        } else {
            val food = FoodItem(
                id = id,
                name = meal.name,
                group = "My Saved",
                source = FoodSource.CUSTOM,
                aliases = autoAliases,
                per100 = m.scaled(per100Scale),
                unitName = "serving",
                unitGrams = FoodCatalog.round1(perUnitGrams)
            )
            db.saveCustomFood(food)
        }
        val (cf, cr) = db.loadCustomEntries()
        catalog.replaceCustom(cf, cr)
        reloadDate(_state.value.selectedDate)
        _state.update { it.copy(toastMessage = "Saved \"${meal.name}\" to My Foods!", catalogStats = buildCatalogStats()) }
        refreshCatalog()
    }

    // --- Foods Catalog Tab ---
    fun setSearchQuery(q: String) {
        _state.update { it.copy(searchQuery = q) }
        refreshCatalog()
    }

    fun setFoodFilter(filter: String) {
        _state.update { it.copy(foodFilter = filter) }
        refreshCatalog()
    }

    private fun refreshCatalog() {
        val q = _state.value.searchQuery
        val f = _state.value.foodFilter
        val base = catalog.search(q, limit = 120)
        val filtered = when (f) {
            "Dishes" -> base.filterIsInstance<CatalogEntry.Recipe>()
            "IFCT Raw" -> base.filter { it is CatalogEntry.SingleFood && it.source == FoodSource.IFCT }
            "Pantry" -> base.filter { it is CatalogEntry.SingleFood && it.source == FoodSource.STD }
            "My Saved" -> base.filter { it.source == FoodSource.CUSTOM }
            else -> base
        }
        _state.update { it.copy(catalogResults = filtered.take(80)) }
    }

    fun logCatalogEntry(entry: CatalogEntry, amount: Double, slot: MealSlot) {
        val key = _state.value.dateKey
        val meal = when (entry) {
            is CatalogEntry.Recipe -> LoggedMeal(
                dateKey = key,
                name = entry.def.name,
                mealSlot = slot,
                servings = amount,
                unitLabel = "${LocalMealParser.fmt(amount)} ${LocalMealParser.pluralize(entry.def.defaultUnit, amount)}",
                originTag = if (entry.source == FoodSource.CUSTOM) "Custom" else "DB",
                ingredients = catalog.buildLoggedIngredients(entry.def, amount)
            )
            is CatalogEntry.SingleFood -> LoggedMeal(
                dateKey = key,
                name = entry.item.name,
                mealSlot = slot,
                servings = if (entry.item.unitGrams > 0) amount / entry.item.unitGrams else 1.0,
                unitLabel = "${amount.roundToInt()}g",
                originTag = if (entry.source == FoodSource.CUSTOM) "Custom" else "DB",
                ingredients = listOf(
                    LoggedIngredient(
                        foodId = entry.item.id,
                        name = entry.item.name,
                        source = entry.item.source,
                        grams = amount,
                        isOil = entry.item.group.contains("Oil", ignoreCase = true) || entry.item.name.contains("Ghee", ignoreCase = true),
                        per100 = entry.item.per100
                    )
                )
            )
        }
        val userMsg = ChatMessage(
            dateKey = key,
            role = ChatRole.USER,
            type = ChatMessageType.TEXT,
            text = "Added from Foods: ${meal.unitLabel} ${meal.name}"
        )
        db.insertMessage(userMsg)
        persistMealsWithMessage(key, listOf(meal))
        refreshHistory()
        _state.update { it.copy(toastMessage = "Added ${meal.name} (+${meal.macros.roundedKcal} kcal)") }
    }

    fun createCustomFood(
        name: String,
        unitName: String,
        unitGrams: Double,
        kcalPerUnit: Double,
        proteinPerUnit: Double,
        carbsPerUnit: Double,
        fatPerUnit: Double,
        fiberPerUnit: Double
    ) {
        val safeG = unitGrams.coerceAtLeast(1.0)
        val scale = 100.0 / safeG
        val item = FoodItem(
            id = "CUST_${System.currentTimeMillis()}",
            name = name.trim(),
            group = "My Saved",
            source = FoodSource.CUSTOM,
            aliases = listOf(name.trim().lowercase()),
            per100 = Macros(
                kcal = FoodCatalog.round1(kcalPerUnit * scale),
                protein = FoodCatalog.round1(proteinPerUnit * scale),
                carbs = FoodCatalog.round1(carbsPerUnit * scale),
                fat = FoodCatalog.round1(fatPerUnit * scale),
                fiber = FoodCatalog.round1(fiberPerUnit * scale)
            ),
            unitName = unitName.trim().ifBlank { "serving" },
            unitGrams = safeG
        )
        db.saveCustomFood(item)
        val (cf, cr) = db.loadCustomEntries()
        catalog.replaceCustom(cf, cr)
        reloadDate(_state.value.selectedDate)
        _state.update { it.copy(toastMessage = "Created \"${item.name}\"", catalogStats = buildCatalogStats(), savedFoodNames = catalog.savedFoodNames()) }
        refreshCatalog()
    }

    fun deleteCustomEntry(id: String) {
        db.deleteCustomEntry(id)
        val (cf, cr) = db.loadCustomEntries()
        catalog.replaceCustom(cf, cr)
        reloadDate(_state.value.selectedDate)
        _state.update { it.copy(toastMessage = "Deleted saved item", catalogStats = buildCatalogStats()) }
        refreshCatalog()
    }

    fun updateCustomAliases(entry: CatalogEntry, rawCommaSeparated: String) {
        val baseName = entry.name.trim().lowercase()
        val parsed = rawCommaSeparated
            .split(",")
            .map { it.trim().lowercase() }
            .filter { it.length >= 2 }
        val finalAliases = (listOf(baseName) + parsed).distinct()
        db.updateCustomAliases(entry.id, finalAliases)
        val (cf, cr) = db.loadCustomEntries()
        catalog.replaceCustom(cf, cr)
        reloadDate(_state.value.selectedDate)
        _state.update { it.copy(toastMessage = "Aliases updated for \"${entry.name}\"") }
        refreshCatalog()
    }

    // --- History & Export ---
    private fun refreshHistory() {
        val today = LocalDate.now()
        val last7 = (6 downTo 0).map { offset ->
            val d = today.minusDays(offset.toLong())
            db.getSummaryForDate(d.format(DateTimeFormatter.ISO_LOCAL_DATE))
        }
        val extraDates = db.getAllDatesWithData().filter { dk -> last7.none { it.dateKey == dk } }
        val extras = extraDates.map { db.getSummaryForDate(it) }
        _state.update { it.copy(historySummaries = last7 + extras) }
    }

    fun buildCsvExport(): String {
        val sb = StringBuilder()
        sb.appendLine("date,meal_slot,name,portion,origin,kcal,protein_g,carbs_g,fat_g,fiber_g")
        db.getAllMeals().forEach { m ->
            val mac = m.macros
            val cleanName = m.name.replace("\"", "'")
            sb.appendLine(
                String.format(
                    Locale.US,
                    "%s,%s,\"%s\",\"%s\",%s,%.1f,%.1f,%.1f,%.1f,%.1f",
                    m.dateKey, m.mealSlot.label, cleanName, m.unitLabel, m.originTag,
                    mac.kcal, mac.protein, mac.carbs, mac.fat, mac.fiber
                )
            )
        }
        return sb.toString()
    }

    fun buildJsonExport(): String {
        val arr = JSONArray()
        db.getAllMeals().forEach { m ->
            val mac = m.macros
            arr.put(JSONObject().apply {
                put("date", m.dateKey)
                put("slot", m.mealSlot.label)
                put("name", m.name)
                put("portion", m.unitLabel)
                put("origin", m.originTag)
                put("kcal", FoodCatalog.round1(mac.kcal))
                put("protein", FoodCatalog.round1(mac.protein))
                put("carbs", FoodCatalog.round1(mac.carbs))
                put("fat", FoodCatalog.round1(mac.fat))
                put("fiber", FoodCatalog.round1(mac.fiber))
            })
        }
        return arr.toString(2)
    }

    // --- Settings ---
    fun saveTargets(targets: DailyTargets) {
        store.saveTargets(targets)
        _state.update { it.copy(targets = targets, toastMessage = "Daily targets updated") }
    }

    fun saveAiSettings(settings: AiSettings) {
        store.saveAiSettings(settings)
        _state.update { it.copy(aiSettings = settings, aiTestStatus = null, toastMessage = "AI settings saved locally") }
    }

    fun selectAiModel(model: String) {
        val next = _state.value.aiSettings.copy(model = model)
        store.saveAiSettings(next)
        _state.update { it.copy(aiSettings = next, aiTestStatus = null) }
    }

    fun testAiKey(apiKey: String, model: String) {
        if (apiKey.isBlank()) {
            _state.update { it.copy(aiTestStatus = "Enter an API key first.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(aiTestStatus = "Testing...") }
            val res = geminiParser.testConnection(apiKey, model)
            _state.update {
                it.copy(
                    aiTestStatus = res.fold(
                        onSuccess = { msg -> "✓ $msg" },
                        onFailure = { e -> "✗ ${e.message}" }
                    )
                )
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        store.saveThemeMode(mode)
        _state.update { it.copy(themeMode = mode) }
    }

    fun setHapticSettings(settings: HapticSettings) {
        store.saveHapticSettings(settings)
        _state.update { it.copy(hapticSettings = settings) }
    }

    fun clearSelectedDate() {
        val key = _state.value.dateKey
        db.clearDateData(key)
        reloadDate(_state.value.selectedDate)
        refreshHistory()
        _state.update { it.copy(toastMessage = "Cleared chat & meals for $key") }
    }

    fun clearAllLogs() {
        db.clearAllData()
        reloadDate(_state.value.selectedDate)
        refreshHistory()
        _state.update { it.copy(toastMessage = "All meal logs cleared") }
    }

    // --- Auto-Updater (release builds only) ---
    fun setAutoCheckUpdates(enabled: Boolean) {
        if (!isUpdaterEnabled) return
        store.saveAutoCheckUpdates(enabled)
        _state.update { it.copy(updatePrefs = it.updatePrefs.copy(autoCheck = enabled)) }
    }

    fun checkForUpdates(manual: Boolean) {
        if (!isUpdaterEnabled) return
        val currentState = _state.value.updateState
        if (currentState is UpdateState.Checking ||
            currentState is UpdateState.Downloading ||
            currentState is UpdateState.Verifying
        ) {
            return
        }
        val prefs = store.loadUpdatePreferences()
        viewModelScope.launch {
            if (manual) {
                _state.update { it.copy(updateState = UpdateState.Checking) }
            }
            when (
                val outcome = updater.checkForUpdates(
                    currentVersionName = BuildConfig.VERSION_NAME,
                    manual = manual,
                    cachedEtag = prefs.etag,
                    cachedJson = prefs.cachedJson
                )
            ) {
                is UpdateCheckOutcome.NoRelease -> {
                    store.saveUpdateCheckCache(outcome.checkedAtMs, "", "")
                    _state.update {
                        it.copy(
                            updatePrefs = store.loadUpdatePreferences(),
                            updateState = if (manual) UpdateState.NoRelease(outcome.checkedAtMs) else it.updateState
                        )
                    }
                }
                is UpdateCheckOutcome.UpToDate -> {
                    store.saveUpdateCheckCache(outcome.checkedAtMs, outcome.etag, outcome.rawJson)
                    _state.update {
                        it.copy(
                            updatePrefs = store.loadUpdatePreferences(),
                            updateState = if (manual) UpdateState.UpToDate(outcome.checkedAtMs) else it.updateState
                        )
                    }
                }
                is UpdateCheckOutcome.UpdateAvailable -> {
                    store.saveUpdateCheckCache(outcome.checkedAtMs, outcome.etag, outcome.rawJson)
                    val refreshedPrefs = store.loadUpdatePreferences()
                    val shouldPopup = manual || outcome.release.tagName != refreshedPrefs.dismissedTag
                    _state.update {
                        it.copy(
                            updatePrefs = refreshedPrefs,
                            updateState = UpdateState.Available(outcome.release),
                            showUpdateDialog = it.showUpdateDialog || shouldPopup
                        )
                    }
                }
                is UpdateCheckOutcome.Failed -> {
                    if (manual) {
                        _state.update { it.copy(updateState = UpdateState.Error(outcome.message)) }
                    }
                }
            }
        }
    }

    fun openUpdateDialog() {
        if (!isUpdaterEnabled) return
        val s = _state.value.updateState
        if (s is UpdateState.Available ||
            s is UpdateState.Downloading ||
            s is UpdateState.Verifying ||
            s is UpdateState.ReadyToInstall ||
            s is UpdateState.Error
        ) {
            _state.update { it.copy(showUpdateDialog = true) }
        }
    }

    fun dismissUpdateDialog(skipVersion: Boolean) {
        if (!isUpdaterEnabled) return
        val s = _state.value.updateState
        if (skipVersion && s is UpdateState.Available) {
            store.saveDismissedUpdateTag(s.release.tagName)
            _state.update {
                it.copy(
                    updatePrefs = store.loadUpdatePreferences(),
                    showUpdateDialog = false
                )
            }
            return
        }
        if (s is UpdateState.Error && s.retryRelease == null) {
            _state.update { it.copy(showUpdateDialog = false, updateState = UpdateState.Idle) }
        } else {
            _state.update { it.copy(showUpdateDialog = false) }
        }
    }

    fun startUpdateDownload(release: ReleaseInfo) {
        if (!isUpdaterEnabled) return
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    showUpdateDialog = true,
                    updateState = UpdateState.Downloading(
                        release = release,
                        downloadedBytes = 0L,
                        totalBytes = release.apkSizeBytes,
                        progress = if (release.apkSizeBytes > 0L) 0f else null
                    )
                )
            }
            try {
                when (
                    val res = updater.downloadAndVerify(
                        context = app,
                        release = release,
                        onProgress = { downloaded, total, progress ->
                            _state.update { st ->
                                if (st.updateState is UpdateState.Downloading) {
                                    st.copy(updateState = UpdateState.Downloading(release, downloaded, total, progress))
                                } else st
                            }
                        },
                        onVerifying = {
                            _state.update { it.copy(updateState = UpdateState.Verifying(release)) }
                        }
                    )
                ) {
                    is DownloadVerifyResult.Ready -> {
                        val needsPerm = !updater.canInstallPackages(app)
                        _state.update {
                            it.copy(
                                showUpdateDialog = true,
                                updateState = UpdateState.ReadyToInstall(
                                    release = release,
                                    apkPath = res.apkFile.absolutePath,
                                    sha256Verified = res.sha256Verified,
                                    needsInstallPermission = needsPerm
                                )
                            )
                        }
                    }
                    is DownloadVerifyResult.Failed -> {
                        _state.update {
                            it.copy(
                                showUpdateDialog = true,
                                updateState = UpdateState.Error(res.message, retryRelease = release)
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Handled by cancelUpdateDownload
            }
        }
    }

    fun cancelUpdateDownload() {
        if (!isUpdaterEnabled) return
        val activeRelease = (_state.value.updateState as? UpdateState.Downloading)?.release
        downloadJob?.cancel()
        downloadJob = null
        if (activeRelease != null) {
            _state.update { it.copy(updateState = UpdateState.Available(activeRelease)) }
        }
    }

    fun requestInstallReadyApk() {
        if (!isUpdaterEnabled) return
        val ready = _state.value.updateState as? UpdateState.ReadyToInstall ?: return
        val file = java.io.File(ready.apkPath)
        if (!file.exists()) {
            _state.update {
                it.copy(
                    toastMessage = "Cached APK was cleared. Please download again.",
                    updateState = UpdateState.Available(ready.release)
                )
            }
            return
        }
        if (!updater.canInstallPackages(app)) {
            awaitingInstallPermission = true
            _state.update { it.copy(updateState = ready.copy(needsInstallPermission = true)) }
            _externalIntents.tryEmit(updater.buildUnknownSourcesIntent(app))
            return
        }
        awaitingInstallPermission = false
        _state.update { it.copy(updateState = ready.copy(needsInstallPermission = false)) }
        runCatching { updater.buildInstallIntent(app, file) }
            .onSuccess { intent -> _externalIntents.tryEmit(intent) }
            .onFailure { e ->
                _state.update {
                    it.copy(
                        updateState = UpdateState.Error(
                            e.message ?: "Couldn't open Android installer.",
                            retryRelease = ready.release
                        )
                    )
                }
            }
    }

    fun openReleasePage(url: String) {
        if (!isUpdaterEnabled) return
        if (!AppUpdater.isAllowedDownloadUrl(url)) return
        _externalIntents.tryEmit(updater.buildReleasePageIntent(url))
    }

    fun onAppResumed() {
        if (!isUpdaterEnabled) return
        val ready = _state.value.updateState as? UpdateState.ReadyToInstall ?: run {
            awaitingInstallPermission = false
            return
        }
        val canInstall = updater.canInstallPackages(app)
        if (awaitingInstallPermission && canInstall) {
            awaitingInstallPermission = false
            requestInstallReadyApk()
        } else if (ready.needsInstallPermission != !canInstall) {
            _state.update { it.copy(updateState = ready.copy(needsInstallPermission = !canInstall)) }
        }
    }
}
