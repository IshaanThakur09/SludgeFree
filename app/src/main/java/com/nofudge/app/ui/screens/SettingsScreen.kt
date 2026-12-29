package com.nofudge.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nofudge.app.BuildConfig
import com.nofudge.app.data.AiSettings
import com.nofudge.app.data.AppUpdater
import com.nofudge.app.data.CalorieGoal
import com.nofudge.app.data.DailyTargets
import com.nofudge.app.data.HapticIntensity
import com.nofudge.app.data.HapticSettings
import com.nofudge.app.data.ThemeMode
import com.nofudge.app.data.UpdateState
import com.nofudge.app.ui.theme.LocalAppHaptics
import com.nofudge.app.ui.theme.LocalNoFudgeColors
import com.nofudge.app.viewmodel.NoFudgeUiState
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    state: NoFudgeUiState,
    onSaveTargets: (DailyTargets) -> Unit,
    onSaveAi: (AiSettings) -> Unit,
    onTestAiKey: (String, String) -> Unit,
    onResetUsage: () -> Unit,
    onSaveAiLimits: (Int, Int) -> Unit,
    onThemeChange: (ThemeMode) -> Unit,
    onHapticsChange: (HapticSettings) -> Unit,
    onAutoCheckUpdatesChange: (Boolean) -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenUpdateDialog: () -> Unit,
    onClearAll: () -> Unit
) {
    val c = LocalNoFudgeColors.current
    val haptics = LocalAppHaptics.current
    val context = LocalContext.current
    var showLimitsDialog by remember { mutableStateOf(false) }

    var kcal by remember(state.targets) { mutableStateOf(state.targets.kcal.toString()) }
    var protein by remember(state.targets) { mutableStateOf(state.targets.proteinG.toString()) }
    var carbs by remember(state.targets) { mutableStateOf(state.targets.carbsG.toString()) }
    var fat by remember(state.targets) { mutableStateOf(state.targets.fatG.toString()) }
    var fiber by remember(state.targets) { mutableStateOf(state.targets.fiberG.toString()) }
    var selectedGoal by remember(state.targets) { mutableStateOf(state.targets.goal) }

    var apiKey by remember(state.aiSettings) { mutableStateOf(state.aiSettings.apiKey) }
    var model by remember(state.aiSettings) { mutableStateOf(state.aiSettings.model) }
    var aiFirst by remember(state.aiSettings) { mutableStateOf(state.aiSettings.autoFallback) }
    var confirmClear by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(c.canvas),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text("Settings", style = MaterialTheme.typography.headlineSmall, color = c.textPrimary)
        }

        // First card: exact minimal Usage / Gemini Models card
        item {
            val u = state.aiUsage
            val dailyLeft = (u.dailyLimit - u.requestsToday).coerceAtLeast(0)
            val dailyPct = if (u.dailyLimit > 0) ((dailyLeft.toFloat() / u.dailyLimit) * 100f).roundToInt().coerceIn(0, 100) else 0
            val rpmLeft = (u.rpmLimit - u.rpmLastMinute).coerceAtLeast(0)
            val rpmPct = if (u.rpmLimit > 0) ((rpmLeft.toFloat() / u.rpmLimit) * 100f).roundToInt().coerceIn(0, 100) else 0

            val dur = Duration.between(LocalDateTime.now(), LocalDate.now().plusDays(1).atStartOfDay())
            val dailyReset = "Resets in ${dur.toHours().coerceAtLeast(0)}h ${(dur.toMinutes() % 60).coerceAtLeast(0)}m"
            val rpmReset = if (u.rpmResetSeconds > 0) "Resets in ${u.rpmResetSeconds}s" else "Rolling 60s"

            GroupCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Usage", style = MaterialTheme.typography.labelMedium, color = c.textSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Limits", style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.clickable { showLimitsDialog = true })
                        Text("Reset", style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.clickable(onClick = onResetUsage))
                        Text(
                            "AI Studio ↗",
                            style = MaterialTheme.typography.labelSmall,
                            color = c.accent,
                            modifier = Modifier.clickable {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com")))
                            }
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("Gemini Models", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = c.textPrimary)
                Spacer(Modifier.height(14.dp))
                UsageRingRow("Daily limit", "$dailyReset · ${u.requestsToday}/${u.dailyLimit}", dailyPct)
                Spacer(Modifier.height(14.dp))
                UsageRingRow("Minute limit", "$rpmReset · ${u.rpmLastMinute}/${u.rpmLimit}", rpmPct)
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(thickness = 0.5.dp, color = c.border)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "${formatTokens(u.tokensToday)} tokens · ${u.hits429Today} quota · ${u.hits503Today} busy · ${u.lastStatus}",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.textSecondary
                )
            }
        }

        // Daily Targets
        item {
            GroupCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Targets", style = MaterialTheme.typography.titleMedium, color = c.textPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextPreset("Cut", selectedGoal == CalorieGoal.CUT) {
                            haptics.tick(); selectedGoal = CalorieGoal.CUT; kcal = "1700"; protein = "130"; carbs = "165"; fat = "55"; fiber = "30"
                        }
                        TextPreset("Maintain", selectedGoal == CalorieGoal.MAINTAIN) {
                            haptics.tick(); selectedGoal = CalorieGoal.MAINTAIN; kcal = "2100"; protein = "130"; carbs = "240"; fat = "68"; fiber = "30"
                        }
                        TextPreset("Bulk", selectedGoal == CalorieGoal.BULK) {
                            haptics.tick(); selectedGoal = CalorieGoal.BULK; kcal = "2600"; protein = "150"; carbs = "320"; fat = "78"; fiber = "35"
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactNumField("Calories", kcal, { kcal = it }, Modifier.weight(1f))
                    CompactNumField("Protein g", protein, { protein = it }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactNumField("Carbs g", carbs, { carbs = it }, Modifier.weight(1f))
                    CompactNumField("Fat g", fat, { fat = it }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                CompactNumField("Fiber g", fiber, { fiber = it }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Save targets", Modifier.fillMaxWidth()) {
                    haptics.confirm()
                    onSaveTargets(
                        DailyTargets(
                            kcal = kcal.toIntOrNull()?.coerceIn(800, 6000) ?: 2000,
                            proteinG = protein.toIntOrNull()?.coerceIn(20, 400) ?: 120,
                            carbsG = carbs.toIntOrNull()?.coerceIn(20, 800) ?: 220,
                            fatG = fat.toIntOrNull()?.coerceIn(15, 250) ?: 65,
                            fiberG = fiber.toIntOrNull()?.coerceIn(5, 120) ?: 30,
                            goal = selectedGoal
                        )
                    )
                }
            }
        }

        // Gemini AI Setup
        item {
            GroupCard {
                Text("AI", style = MaterialTheme.typography.titleMedium, color = c.textPrimary)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("Gemini API key", fontSize = 12.sp) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = c.textPrimary,
                        unfocusedBorderColor = c.border,
                        focusedTextColor = c.textPrimary,
                        unfocusedTextColor = c.textPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                // Clean 2-segment model toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(c.cardMuted)
                        .padding(3.dp)
                ) {
                    listOf(
                        "gemini-3.5-flash-lite" to "3.5 Flash-Lite",
                        "gemini-3.1-flash-lite" to "3.1 Flash-Lite"
                    ).forEach { (id, label) ->
                        val active = model == id
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (active) c.card else Color.Transparent)
                                .clickable { model = id }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) c.textPrimary else c.textSecondary
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Always route chat through AI first (DB recipes locked)", style = MaterialTheme.typography.bodySmall, color = c.textPrimary, modifier = Modifier.weight(1f).padding(end = 8.dp))
                    Switch(checked = aiFirst, onCheckedChange = { aiFirst = it })
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    PrimaryButton("Save", Modifier.weight(1f)) {
                        onSaveAi(AiSettings(apiKey, model, aiFirst))
                    }
                    Surface(
                        color = c.cardMuted,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clickable { onTestAiKey(apiKey, model) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("Test key", style = MaterialTheme.typography.labelMedium, color = c.textPrimary)
                        }
                    }
                }
                state.aiTestStatus?.let { st ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = st,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (st.startsWith("✓")) c.accent else if (st.startsWith("✗")) c.danger else c.textSecondary
                    )
                }
            }
        }

        // Appearance
        item {
            GroupCard {
                Text("Appearance", style = MaterialTheme.typography.titleMedium, color = c.textPrimary)
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(c.cardMuted)
                        .padding(3.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        val active = state.themeMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (active) c.card else Color.Transparent)
                                .clickable {
                                    if (!active) haptics.tick()
                                    onThemeChange(mode)
                                }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) c.textPrimary else c.textSecondary
                            )
                        }
                    }
                }
            }
        }

        // Haptics
        item {
            val hs = state.hapticSettings
            GroupCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Haptics", style = MaterialTheme.typography.titleMedium, color = c.textPrimary)
                        Text(
                            "Subtle pulses on actions (silent while typing)",
                            style = MaterialTheme.typography.labelSmall,
                            color = c.textSecondary
                        )
                    }
                    Switch(
                        checked = hs.enabled,
                        onCheckedChange = { enabled ->
                            onHapticsChange(hs.copy(enabled = enabled))
                            if (enabled) haptics.confirm(hs.intensity)
                        },
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = c.accent,
                            checkedThumbColor = c.canvas
                        )
                    )
                }
                if (hs.enabled) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(c.cardMuted)
                            .padding(3.dp)
                    ) {
                        HapticIntensity.entries.forEach { lvl ->
                            val active = hs.intensity == lvl
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (active) c.card else Color.Transparent)
                                    .clickable {
                                        onHapticsChange(hs.copy(intensity = lvl))
                                        haptics.confirm(lvl)
                                    }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = lvl.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) c.accent else c.textSecondary,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }
            }
        }

        // Updates (release builds only)
        if (!BuildConfig.DEBUG) {
            item {
                val uState = state.updateState
                val statusText = when (uState) {
                    UpdateState.Idle -> AppUpdater.formatRelativeTime(state.updatePrefs.lastCheckMs)
                    UpdateState.Checking -> "Checking GitHub Releases…"
                    is UpdateState.UpToDate -> "Up to date · ${AppUpdater.formatRelativeTime(uState.checkedAtMs)}"
                    is UpdateState.NoRelease -> "No releases published yet · ${AppUpdater.formatRelativeTime(uState.checkedAtMs)}"
                    is UpdateState.Available -> "Update available: ${uState.release.tagName} (${AppUpdater.formatBytes(uState.release.apkSizeBytes)})"
                    is UpdateState.Downloading -> "Downloading ${uState.release.tagName}…"
                    is UpdateState.Verifying -> "Verifying ${uState.release.tagName}…"
                    is UpdateState.ReadyToInstall -> "${uState.release.tagName} verified and ready to install"
                    is UpdateState.Error -> uState.message
                }
                val statusColor = when (uState) {
                    is UpdateState.Available, is UpdateState.ReadyToInstall -> c.accent
                    is UpdateState.Error -> c.danger
                    else -> c.textSecondary
                }
                val isBusy = uState is UpdateState.Checking || uState is UpdateState.Downloading || uState is UpdateState.Verifying
                val hasActionableUpdate = uState is UpdateState.Available ||
                    uState is UpdateState.Downloading ||
                    uState is UpdateState.Verifying ||
                    uState is UpdateState.ReadyToInstall

                GroupCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Updates", style = MaterialTheme.typography.titleMedium, color = c.textPrimary)
                        Text("v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(statusText, style = MaterialTheme.typography.bodySmall, color = statusColor)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Auto-check on launch",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textPrimary,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Switch(
                            checked = state.updatePrefs.autoCheck,
                            onCheckedChange = { enabled ->
                                haptics.tick()
                                onAutoCheckUpdatesChange(enabled)
                            },
                            colors = SwitchDefaults.colors(
                                checkedTrackColor = c.accent,
                                checkedThumbColor = c.canvas
                            )
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    if (hasActionableUpdate) {
                        val actionLabel = when (uState) {
                            is UpdateState.Available -> "View ${uState.release.tagName}"
                            is UpdateState.Downloading -> "View download (${uState.release.tagName})"
                            is UpdateState.Verifying -> "Verifying…"
                            is UpdateState.ReadyToInstall -> "Install ${uState.release.tagName}"
                            else -> "View update"
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PrimaryButton(actionLabel, Modifier.weight(1f)) {
                                haptics.confirm()
                                onOpenUpdateDialog()
                            }
                            if (!isBusy) {
                                Text(
                                    text = "Recheck",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = c.textSecondary,
                                    modifier = Modifier
                                        .clickable {
                                            haptics.tick()
                                            onCheckUpdates()
                                        }
                                        .padding(horizontal = 8.dp, vertical = 10.dp)
                                )
                            }
                        }
                    } else {
                        Surface(
                            color = c.cardMuted,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(42.dp)
                                .clickable(enabled = !isBusy) {
                                    haptics.tick()
                                    onCheckUpdates()
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (uState is UpdateState.Checking) "Checking…" else "Check for updates",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isBusy) c.textSecondary else c.textPrimary
                                )
                            }
                        }
                    }
                }
            }
        }

        // Data & Reset
        item {
            GroupCard {
                Text("Data", style = MaterialTheme.typography.titleMedium, color = c.textPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Local-only SQLite DB (cloud backup disabled). Macros grounded in ICMR-NIN IFCT 2017 tables with oil/ghee & N001 Atwater audit fixes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary
                )
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(thickness = 0.5.dp, color = c.border)
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Clear all meal & chat logs",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.danger,
                    modifier = Modifier.clickable {
                        haptics.warn()
                        confirmClear = true
                    }
                )
            }
        }
    }

    if (showLimitsDialog) {
        var dLimit by remember { mutableStateOf(state.aiUsage.dailyLimit.toString()) }
        var rLimit by remember { mutableStateOf(state.aiUsage.rpmLimit.toString()) }
        AlertDialog(
            onDismissRequest = { showLimitsDialog = false },
            containerColor = c.card,
            title = { Text("Local Quota Caps", color = c.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Match these to your Google AI Studio limits.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                    CompactNumField("Daily requests (RPD)", dLimit, { dLimit = it }, Modifier.fillMaxWidth())
                    CompactNumField("Per-minute (RPM)", rLimit, { rLimit = it }, Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveAiLimits(dLimit.toIntOrNull() ?: 20, rLimit.toIntOrNull() ?: 15)
                        showLimitsDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = c.textPrimary, contentColor = c.canvas)
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showLimitsDialog = false }) { Text("Cancel", color = c.textSecondary) }
            }
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = c.card,
            title = { Text("Clear all logs?", color = c.textPrimary) },
            text = { Text("Deletes meals and chat history. Saved custom foods remain.", color = c.textSecondary) },
            confirmButton = {
                Button(
                    onClick = { onClearAll(); confirmClear = false },
                    colors = ButtonDefaults.buttonColors(containerColor = c.danger)
                ) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel", color = c.textSecondary) }
            }
        )
    }
}

@Composable
private fun GroupCard(content: @Composable () -> Unit) {
    val c = LocalNoFudgeColors.current
    Surface(
        color = c.card,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(0.75.dp, c.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(15.dp)) {
            content()
        }
    }
}

@Composable
private fun PrimaryButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalNoFudgeColors.current
    Surface(
        color = c.textPrimary,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
            .height(42.dp)
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = c.canvas)
        }
    }
}

@Composable
private fun UsageRingRow(title: String, subtitle: String, percentLeft: Int) {
    val c = LocalNoFudgeColors.current
    val ringColor = when {
        percentLeft <= 15 -> c.danger
        percentLeft <= 35 -> c.carbsColor
        else -> Color(0xFF5FA83F)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.textSecondary.copy(alpha = 0.8f))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$percentLeft% left", style = MaterialTheme.typography.bodyMedium, color = c.textPrimary)
            Spacer(Modifier.width(10.dp))
            Canvas(modifier = Modifier.size(22.dp)) {
                val stroke = 2.6.dp.toPx()
                drawArc(
                    color = c.border,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = (percentLeft / 100f).coerceIn(0f, 1f) * 360f,
                    useCenter = false,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
        }
    }
}

private fun formatTokens(tokens: Long): String = when {
    tokens >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", tokens / 1_000_000.0)
    tokens >= 1_000 -> String.format(java.util.Locale.US, "%.1fk", tokens / 1_000.0)
    else -> tokens.toString()
}

@Composable
private fun TextPreset(label: String, selected: Boolean = false, onClick: () -> Unit) {
    val c = LocalNoFudgeColors.current
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) c.accent else c.textSecondary,
        modifier = Modifier.clickable(onClick = onClick)
    )
}

@Composable
private fun CompactNumField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalNoFudgeColors.current
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= 5 && it.all { ch -> ch.isDigit() }) onChange(it) },
        label = { Text(label, fontSize = 11.sp) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = c.textPrimary,
            unfocusedBorderColor = c.border,
            focusedTextColor = c.textPrimary,
            unfocusedTextColor = c.textPrimary
        ),
        modifier = modifier
    )
}
