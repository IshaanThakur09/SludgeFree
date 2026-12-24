package com.nofudge.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nofudge.app.data.CalorieGoal
import com.nofudge.app.data.DailyTargets
import com.nofudge.app.data.FoodSource
import com.nofudge.app.data.LoggedIngredient
import com.nofudge.app.data.LoggedMeal
import com.nofudge.app.data.Macros
import com.nofudge.app.data.MealSlot
import com.nofudge.app.domain.LocalMealParser
import com.nofudge.app.ui.theme.LocalAppHaptics
import com.nofudge.app.ui.theme.LocalNoFudgeColors
import kotlin.math.roundToInt

@Composable
fun SourceLabel(source: FoodSource, modifier: Modifier = Modifier) {
    val c = LocalNoFudgeColors.current
    val color = when (source) {
        FoodSource.IFCT -> c.textSecondary
        FoodSource.STD -> c.textSecondary
        FoodSource.CUSTOM -> c.accent
        FoodSource.AI_EST -> c.aiEstColor
    }
    Text(
        text = source.badge,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        color = color,
        modifier = modifier
    )
}

@Composable
fun DailyMacroStrip(
    totals: Macros,
    targets: DailyTargets,
    modifier: Modifier = Modifier
) {
    val c = LocalNoFudgeColors.current
    val consumed = totals.roundedKcal
    val rem = targets.kcal - consumed
    val over = rem < 0
    val overColor = when (targets.goal) {
        CalorieGoal.BULK -> c.accent
        CalorieGoal.MAINTAIN -> c.aiEstColor
        CalorieGoal.CUT -> c.danger
    }
    val overLabel = if (targets.goal == CalorieGoal.BULK) "${-rem} kcal surplus" else "${-rem} kcal over"
    val calFrac = if (targets.kcal > 0) (consumed.toFloat() / targets.kcal).coerceIn(0f, 1f) else 0f
    val animCal by animateFloatAsState(calFrac, tween(320), label = "cal")

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(c.canvas)
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold, color = if (over) overColor else c.textPrimary)) {
                            append("$consumed")
                        }
                        withStyle(SpanStyle(fontSize = 14.sp, color = c.textSecondary)) {
                            append(" / ${targets.kcal} kcal")
                        }
                    }
                )
                Text(
                    text = if (over) overLabel else "$rem left",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (over) overColor else c.textSecondary
                )
            }

            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(c.border)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animCal)
                        .height(5.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(if (over) overColor else c.textPrimary)
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                InlineMacroStat("Protein", totals.protein, targets.proteinG, c.proteinColor, Modifier.weight(1f))
                InlineMacroStat("Carbs", totals.carbs, targets.carbsG, c.carbsColor, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                InlineMacroStat("Fat", totals.fat, targets.fatG, c.fatColor, Modifier.weight(1f))
                InlineMacroStat("Fiber", totals.fiber, targets.fiberG, c.fiberColor, Modifier.weight(1f))
            }
        }
        HorizontalDivider(thickness = 0.75.dp, color = c.border)
    }
}

@Composable
private fun InlineMacroStat(
    label: String,
    value: Double,
    target: Int,
    color: Color,
    modifier: Modifier = Modifier
) {
    val c = LocalNoFudgeColors.current
    val frac = if (target > 0) (value / target).toFloat().coerceIn(0f, 1f) else 0f
    val anim by animateFloatAsState(frac, tween(320), label = label)
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, fontSize = 13.sp, color = c.textSecondary)
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)) {
                        append("${value.roundToInt()}")
                    }
                    withStyle(SpanStyle(fontSize = 12.sp, color = c.textSecondary)) {
                        append("/${target}g")
                    }
                }
            )
        }
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.5.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(c.border)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(anim)
                    .height(4.5.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(color)
            )
        }
    }
}

@Composable
fun MealLogCard(
    meal: LoggedMeal,
    isSaved: Boolean = false,
    onUpdateIngredientGrams: (Long, Double) -> Unit,
    onScaleMeal: (LoggedMeal, Double) -> Unit,
    onChangeSlot: (Long, MealSlot) -> Unit,
    onSaveCustom: (LoggedMeal) -> Unit,
    onDelete: (Long) -> Unit
) {
    val c = LocalNoFudgeColors.current
    val haptics = LocalAppHaptics.current
    val mac = meal.macros
    var expanded by remember(meal.id) { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                haptics.tick()
                expanded = !expanded
            },
        color = c.card,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(0.75.dp, c.border)
    ) {
        Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = meal.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = c.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (meal.originTag == "Saved" || meal.originTag == "Repeated") {
                        Text(
                            text = if (meal.originTag == "Saved") "Saved" else "Repeat",
                            fontSize = 10.sp,
                            color = c.accent,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (meal.hasAiEstimate) {
                        Text("Est.", fontSize = 10.sp, color = c.aiEstColor, fontWeight = FontWeight.Medium)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${mac.roundedKcal} kcal",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary
                )
            }

            Spacer(Modifier.height(3.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${meal.unitLabel} · P ${LocalMealParser.fmt(mac.protein)}  C ${LocalMealParser.fmt(mac.carbs)}  F ${LocalMealParser.fmt(mac.fat)}  Fib ${LocalMealParser.fmt(mac.fiber)}",
                    fontSize = 12.sp,
                    color = c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (expanded) "Hide" else "Edit",
                    fontSize = 11.sp,
                    color = c.textSecondary,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    HorizontalDivider(thickness = 0.75.dp, color = c.border)
                    Spacer(Modifier.height(10.dp))

                    // Meal slot + quick portion scale row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            MealSlot.entries.forEach { slot ->
                                val active = meal.mealSlot == slot
                                Text(
                                    text = slot.shortLabel,
                                    fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (active) c.textPrimary else c.textSecondary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (active) c.cardMuted else Color.Transparent)
                                        .clickable {
                                            haptics.tick()
                                            onChangeSlot(meal.id, slot)
                                        }
                                        .padding(horizontal = 7.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(0.5, 1.5, 2.0).forEach { mult ->
                                Text(
                                    text = "${LocalMealParser.fmt(mult)}×",
                                    fontSize = 11.sp,
                                    color = c.textPrimary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(c.cardMuted)
                                        .clickable {
                                            haptics.tick()
                                            onScaleMeal(meal, meal.servings * mult)
                                        }
                                        .padding(horizontal = 7.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    // Clean oil/ghee stepper (replaces chunky M3 slider!)
                    val oilIng = meal.primaryOilIngredient
                    if (oilIng != null) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(c.cardMuted)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Oil / Ghee · ${LocalMealParser.fmt(oilIng.grams)}g (${LocalMealParser.fmt(oilIng.grams / 5.0)} tsp)",
                                fontSize = 12.sp,
                                color = c.textPrimary
                            )
                            StepperControls(
                                onMinus = { onUpdateIngredientGrams(oilIng.id, (oilIng.grams - 2.5).coerceAtLeast(0.0)) },
                                onPlus = { onUpdateIngredientGrams(oilIng.id, oilIng.grams + 2.5) }
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    meal.ingredients.forEach { ing ->
                        IngredientEditorRow(
                            ing = ing,
                            onChange = { next -> onUpdateIngredientGrams(ing.id, next) }
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(thickness = 0.75.dp, color = c.border)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        if (isSaved) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = c.accent,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Saved to Foods",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = c.accent
                                )
                            }
                        } else {
                            Text(
                                text = "Save to Foods",
                                style = MaterialTheme.typography.labelMedium,
                                color = c.textPrimary,
                                modifier = Modifier.clickable {
                                    haptics.confirm()
                                    onSaveCustom(meal)
                                }
                            )
                        }
                        Text(
                            text = "Delete",
                            style = MaterialTheme.typography.labelMedium,
                            color = c.danger,
                            modifier = Modifier.clickable {
                                haptics.warn()
                                onDelete(meal.id)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepperControls(onMinus: () -> Unit, onPlus: () -> Unit) {
    val c = LocalNoFudgeColors.current
    val haptics = LocalAppHaptics.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(c.card)
                .clickable {
                    haptics.tick()
                    onMinus()
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Outlined.Remove, contentDescription = "Less", modifier = Modifier.size(13.dp), tint = c.textPrimary)
        }
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(c.card)
                .clickable {
                    haptics.tick()
                    onPlus()
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Outlined.Add, contentDescription = "More", modifier = Modifier.size(13.dp), tint = c.textPrimary)
        }
    }
}

@Composable
private fun IngredientEditorRow(
    ing: LoggedIngredient,
    onChange: (Double) -> Unit
) {
    val c = LocalNoFudgeColors.current
    val step = if (ing.isOil) 2.5 else 10.0
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = ing.name,
                    fontSize = 12.sp,
                    color = c.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                SourceLabel(ing.source)
            }
            Text(
                text = "${LocalMealParser.fmt(ing.grams)}g · ${ing.macros.roundedKcal} kcal",
                fontSize = 11.sp,
                color = c.textSecondary
            )
        }
        StepperControls(
            onMinus = { onChange((ing.grams - step).coerceAtLeast(0.0)) },
            onPlus = { onChange(ing.grams + step) }
        )
    }
}
