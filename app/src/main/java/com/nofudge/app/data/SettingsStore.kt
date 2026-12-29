package com.nofudge.app.data

import android.content.Context
import org.json.JSONObject
import java.time.LocalDate

data class AiUsageSnapshot(
    val dateKey: String = LocalDate.now().toString(),
    val requestsToday: Int = 0,
    val dailyLimit: Int = 20,
    val tokensToday: Long = 0L,
    val rpmLastMinute: Int = 0,
    val rpmLimit: Int = 15,
    val rpmResetSeconds: Int = 0,
    val lastStatus: String = "No AI calls yet",
    val lastModel: String = "",
    val perModelToday: Map<String, Int> = emptyMap(),
    val hits429Today: Int = 0,
    val hits503Today: Int = 0
)

data class UpdatePreferences(
    val autoCheck: Boolean = true,
    val lastCheckMs: Long = 0L,
    val dismissedTag: String = "",
    val etag: String = "",
    val cachedJson: String = ""
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("nofudge_settings", Context.MODE_PRIVATE)

    fun loadTargets(): DailyTargets = DailyTargets(
        kcal = prefs.getInt("t_kcal", 2000),
        proteinG = prefs.getInt("t_protein", 120),
        carbsG = prefs.getInt("t_carbs", 220),
        fatG = prefs.getInt("t_fat", 65),
        fiberG = prefs.getInt("t_fiber", 30),
        waterMl = prefs.getInt("t_water", 3000),
        goal = CalorieGoal.entries.firstOrNull {
            it.name == prefs.getString("t_goal", CalorieGoal.MAINTAIN.name)
        } ?: CalorieGoal.MAINTAIN
    )

    fun saveTargets(targets: DailyTargets) {
        prefs.edit()
            .putInt("t_kcal", targets.kcal)
            .putInt("t_protein", targets.proteinG)
            .putInt("t_carbs", targets.carbsG)
            .putInt("t_fat", targets.fatG)
            .putInt("t_fiber", targets.fiberG)
            .putInt("t_water", targets.waterMl)
            .putString("t_goal", targets.goal.name)
            .apply()
    }

    fun loadAiSettings(): AiSettings {
        val rawModel = prefs.getString("ai_model", "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite"
        val cleanModel = if (rawModel == "gemini-helium" || rawModel.isBlank()) "gemini-3.5-flash-lite" else rawModel
        return AiSettings(
            apiKey = prefs.getString("ai_key", "") ?: "",
            model = cleanModel,
            autoFallback = prefs.getBoolean("ai_auto", true)
        )
    }

    fun saveAiSettings(settings: AiSettings) {
        prefs.edit()
            .putString("ai_key", settings.apiKey.trim())
            .putString("ai_model", settings.model.trim().ifEmpty { "gemini-3.5-flash-lite" })
            .putBoolean("ai_auto", settings.autoFallback)
            .apply()
    }

    fun loadThemeMode(): ThemeMode {
        val v = prefs.getString("theme_mode", ThemeMode.DARK.name) ?: ThemeMode.DARK.name
        return ThemeMode.entries.firstOrNull { it.name == v } ?: ThemeMode.DARK
    }

    fun saveThemeMode(mode: ThemeMode) {
        prefs.edit().putString("theme_mode", mode.name).apply()
    }

    fun loadHapticSettings(): HapticSettings {
        val enabled = prefs.getBoolean("haptics_enabled", true)
        val raw = prefs.getString("haptics_intensity", HapticIntensity.MEDIUM.name) ?: HapticIntensity.MEDIUM.name
        val intensity = HapticIntensity.entries.firstOrNull { it.name == raw } ?: HapticIntensity.MEDIUM
        return HapticSettings(enabled = enabled, intensity = intensity)
    }

    fun saveHapticSettings(settings: HapticSettings) {
        prefs.edit()
            .putBoolean("haptics_enabled", settings.enabled)
            .putString("haptics_intensity", settings.intensity.name)
            .apply()
    }

    fun loadUpdatePreferences(): UpdatePreferences = UpdatePreferences(
        autoCheck = prefs.getBoolean("upd_auto_check", true),
        lastCheckMs = prefs.getLong("upd_last_check_ms", 0L),
        dismissedTag = prefs.getString("upd_dismissed_tag", "") ?: "",
        etag = prefs.getString("upd_etag", "") ?: "",
        cachedJson = prefs.getString("upd_cached_json", "") ?: ""
    )

    fun saveAutoCheckUpdates(enabled: Boolean) {
        prefs.edit().putBoolean("upd_auto_check", enabled).apply()
    }

    fun saveUpdateCheckCache(checkedAtMs: Long, etag: String, rawJson: String) {
        prefs.edit()
            .putLong("upd_last_check_ms", checkedAtMs)
            .putString("upd_etag", etag)
            .putString("upd_cached_json", rawJson)
            .apply()
    }

    fun saveDismissedUpdateTag(tag: String) {
        prefs.edit().putString("upd_dismissed_tag", tag.trim()).apply()
    }

    fun recordAiCall(
        model: String,
        tokens: Long,
        status: String,
        was429: Boolean = false,
        was503: Boolean = false
    ) {
        val today = LocalDate.now().toString()
        val storedDay = prefs.getString("u_day", "")
        val sameDay = storedDay == today
        val reqs = (if (sameDay) prefs.getInt("u_reqs", 0) else 0) + 1
        val toks = (if (sameDay) prefs.getLong("u_tokens", 0L) else 0L) + tokens.coerceAtLeast(0L)
        val c429 = (if (sameDay) prefs.getInt("u_429", 0) else 0) + if (was429) 1 else 0
        val c503 = (if (sameDay) prefs.getInt("u_503", 0) else 0) + if (was503) 1 else 0

        val map = if (sameDay) parseModelMap(prefs.getString("u_models", "{}") ?: "{}").toMutableMap() else mutableMapOf()
        if (model.isNotBlank()) map[model] = (map[model] ?: 0) + 1

        val now = System.currentTimeMillis()
        val recent = loadRecentTimestamps().filter { now - it < 60_000L } + now

        prefs.edit()
            .putString("u_day", today)
            .putInt("u_reqs", reqs)
            .putLong("u_tokens", toks)
            .putInt("u_429", c429)
            .putInt("u_503", c503)
            .putString("u_models", JSONObject(map as Map<*, *>).toString())
            .putString("u_recent_ts", recent.joinToString(","))
            .putString("u_last_status", status)
            .putString("u_last_model", model)
            .apply()
    }

    fun saveAiLimits(dailyLimit: Int, rpmLimit: Int) {
        prefs.edit()
            .putInt("u_daily_limit", dailyLimit.coerceIn(5, 10_000))
            .putInt("u_rpm_limit", rpmLimit.coerceIn(1, 1_000))
            .apply()
    }

    fun loadAiUsage(): AiUsageSnapshot {
        val today = LocalDate.now().toString()
        val sameDay = prefs.getString("u_day", "") == today
        val now = System.currentTimeMillis()
        val recent = loadRecentTimestamps().filter { now - it < 60_000L }
        val resetSec = if (recent.isNotEmpty()) {
            val oldest = recent.minOrNull() ?: now
            ((60_000L - (now - oldest)) / 1000L).toInt().coerceIn(1, 60)
        } else 0
        return AiUsageSnapshot(
            dateKey = today,
            requestsToday = if (sameDay) prefs.getInt("u_reqs", 0) else 0,
            dailyLimit = prefs.getInt("u_daily_limit", 20),
            tokensToday = if (sameDay) prefs.getLong("u_tokens", 0L) else 0L,
            rpmLastMinute = recent.size,
            rpmLimit = prefs.getInt("u_rpm_limit", 15),
            rpmResetSeconds = resetSec,
            lastStatus = prefs.getString("u_last_status", "No AI calls yet") ?: "No AI calls yet",
            lastModel = prefs.getString("u_last_model", "") ?: "",
            perModelToday = if (sameDay) parseModelMap(prefs.getString("u_models", "{}") ?: "{}") else emptyMap(),
            hits429Today = if (sameDay) prefs.getInt("u_429", 0) else 0,
            hits503Today = if (sameDay) prefs.getInt("u_503", 0) else 0
        )
    }

    fun resetAiUsageToday() {
        prefs.edit()
            .putString("u_day", LocalDate.now().toString())
            .putInt("u_reqs", 0)
            .putLong("u_tokens", 0L)
            .putInt("u_429", 0)
            .putInt("u_503", 0)
            .putString("u_models", "{}")
            .putString("u_recent_ts", "")
            .putString("u_last_status", "Reset just now")
            .apply()
    }

    private fun loadRecentTimestamps(): List<Long> =
        (prefs.getString("u_recent_ts", "") ?: "")
            .split(",")
            .mapNotNull { it.toLongOrNull() }

    private fun parseModelMap(json: String): Map<String, Int> {
        return try {
            val o = JSONObject(json)
            val out = linkedMapOf<String, Int>()
            o.keys().forEach { k -> out[k] = o.optInt(k, 0) }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }
}
