package com.nofudge.app.ui.screens

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nofudge.app.data.DailySummary
import com.nofudge.app.domain.LocalMealParser
import com.nofudge.app.ui.theme.LocalAppHaptics
import com.nofudge.app.ui.theme.LocalNoFudgeColors
import com.nofudge.app.viewmodel.NoFudgeUiState
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@Composable
fun HistoryScreen(
    state: NoFudgeUiState,
    onJumpToDate: (LocalDate) -> Unit,
    onBuildCsv: () -> String,
    onBuildJson: () -> String
) {
    val c = LocalNoFudgeColors.current
    val haptics = LocalAppHaptics.current
    val context = LocalContext.current
    val last7 = state.historySummaries.take(7)
    val activeDays = last7.filter { it.mealCount > 0 }
    val avgKcal = if (activeDays.isNotEmpty()) activeDays.map { it.macros.kcal }.average().roundToInt() else 0
    val avgProtein = if (activeDays.isNotEmpty()) activeDays.map { it.macros.protein }.average() else 0.0

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(c.canvas),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("History", style = MaterialTheme.typography.headlineSmall, color = c.textPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        text = "CSV",
                        style = MaterialTheme.typography.labelMedium,
                        color = c.textSecondary,
                        modifier = Modifier.clickable {
                            haptics.confirm()
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                type = "text/csv"
                                putExtra(Intent.EXTRA_SUBJECT, "SludgeFree Export CSV")
                                putExtra(Intent.EXTRA_TEXT, onBuildCsv())
                            }, "Export CSV"))
                        }
                    )
                    Text(
                        text = "JSON",
                        style = MaterialTheme.typography.labelMedium,
                        color = c.textSecondary,
                        modifier = Modifier.clickable {
                            haptics.confirm()
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                type = "application/json"
                                putExtra(Intent.EXTRA_SUBJECT, "SludgeFree Export JSON")
                                putExtra(Intent.EXTRA_TEXT, onBuildJson())
                            }, "Export JSON"))
                        }
                    )
                }
            }
        }

        // Clean inline averages strip
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("Avg kcal", style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
                    Text("$avgKcal", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Avg protein", style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
                    Text("${LocalMealParser.fmt(avgProtein)}g", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = c.proteinColor)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Active", style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
                    Text("${activeDays.size}/7 days", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MinimalBarChart(
                    title = "Calories",
                    summaries = last7,
                    target = state.targets.kcal.toFloat(),
                    barColor = c.textPrimary,
                    valueSelector = { it.macros.kcal.toFloat() }
                )
                MinimalBarChart(
                    title = "Protein",
                    summaries = last7,
                    target = state.targets.proteinG.toFloat(),
                    barColor = c.proteinColor,
                    valueSelector = { it.macros.protein.toFloat() }
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = "Daily logs",
                style = MaterialTheme.typography.labelMedium,
                color = c.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
            HorizontalDivider(thickness = 0.75.dp, color = c.border)
        }

        items(state.historySummaries.reversed(), key = { it.dateKey }) { sum ->
            val date = runCatching { LocalDate.parse(sum.dateKey) }.getOrNull()
            val label = date?.format(DateTimeFormatter.ofPattern("EEE, d MMM")) ?: sum.dateKey
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = date != null) {
                        haptics.tick()
                        date?.let(onJumpToDate)
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(label, style = MaterialTheme.typography.titleSmall, color = c.textPrimary)
                        Text(
                            text = if (sum.mealCount == 0) "No logs"
                            else "P ${LocalMealParser.fmt(sum.macros.protein)}  C ${LocalMealParser.fmt(sum.macros.carbs)}  F ${LocalMealParser.fmt(sum.macros.fat)}  ·  ${sum.mealCount} meals",
                            fontSize = 12.sp,
                            color = c.textSecondary
                        )
                    }
                    Text(
                        text = if (sum.macros.roundedKcal > 0) "${sum.macros.roundedKcal} kcal" else "—",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (sum.macros.roundedKcal > 0) c.textPrimary else c.textSecondary
                    )
                }
                HorizontalDivider(thickness = 0.5.dp, color = c.border, modifier = Modifier.padding(start = 16.dp))
            }
        }
    }
}

@Composable
private fun MinimalBarChart(
    title: String,
    summaries: List<DailySummary>,
    target: Float,
    barColor: Color,
    valueSelector: (DailySummary) -> Float
) {
    val c = LocalNoFudgeColors.current
    val maxVal = maxOf(target * 1.15f, summaries.maxOfOrNull(valueSelector) ?: 1f, 1f)
    Surface(
        color = c.card,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(0.75.dp, c.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = c.textPrimary)
                Text("Target ${target.roundToInt()}", style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
            }
            Spacer(Modifier.height(12.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
            ) {
                val count = summaries.size.coerceAtLeast(1)
                val slotW = size.width / count
                val barW = slotW * 0.42f
                val targetY = size.height - (target / maxVal) * size.height
                drawLine(color = c.border, start = Offset(0f, targetY), end = Offset(size.width, targetY), strokeWidth = 1.5f)
                summaries.forEachIndexed { idx, sum ->
                    val v = valueSelector(sum)
                    val h = ((v / maxVal) * size.height).coerceAtLeast(if (v > 0) 6f else 2f)
                    val x = idx * slotW + (slotW - barW) / 2f
                    drawRoundRect(
                        color = if (v > 0) barColor else c.border,
                        topLeft = Offset(x, size.height - h),
                        size = Size(barW, h),
                        cornerRadius = CornerRadius(6f, 6f)
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                summaries.forEach { sum ->
                    val dayShort = runCatching {
                        LocalDate.parse(sum.dateKey).format(DateTimeFormatter.ofPattern("EEE")).first().toString()
                    }.getOrDefault("·")
                    Text(dayShort, fontSize = 11.sp, color = c.textSecondary)
                }
            }
        }
    }
}
