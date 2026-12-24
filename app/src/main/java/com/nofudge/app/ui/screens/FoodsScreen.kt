package com.nofudge.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nofudge.app.data.CatalogEntry
import com.nofudge.app.data.FoodCatalog
import com.nofudge.app.data.FoodSource
import com.nofudge.app.data.MealSlot
import com.nofudge.app.domain.LocalMealParser
import com.nofudge.app.ui.components.SourceLabel
import com.nofudge.app.ui.theme.LocalAppHaptics
import com.nofudge.app.ui.theme.LocalNoFudgeColors
import com.nofudge.app.viewmodel.NoFudgeUiState
import java.time.LocalTime
import kotlin.math.roundToInt

@Composable
fun FoodsScreen(
    state: NoFudgeUiState,
    catalog: FoodCatalog,
    onSearchChange: (String) -> Unit,
    onFilterChange: (String) -> Unit,
    onLogEntry: (CatalogEntry, Double, MealSlot) -> Unit,
    onCreateCustom: (String, String, Double, Double, Double, Double, Double, Double) -> Unit,
    onDeleteCustom: (String) -> Unit,
    onUpdateCustomAliases: (CatalogEntry, String) -> Unit
) {
    val c = LocalNoFudgeColors.current
    val haptics = LocalAppHaptics.current
    var selectedEntry by remember { mutableStateOf<CatalogEntry?>(null) }
    var editingAliasEntry by remember { mutableStateOf<CatalogEntry?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(c.canvas)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Foods", style = MaterialTheme.typography.headlineSmall, color = c.textPrimary)
                    Text(
                        "${catalog.ifctCount()} IFCT · ${catalog.recipesCount()} Dishes · ${catalog.pantryCount()} Pantry · ${catalog.customCount()} Saved",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textSecondary
                    )
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(c.cardMuted)
                        .clickable { showCreateDialog = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "Add custom food", tint = c.textPrimary, modifier = Modifier.size(19.dp))
                }
            }

            // Minimal flat search bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.card)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Search, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (state.searchQuery.isEmpty()) {
                        Text("Search besan, chilla, paneer, dal…", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                    }
                    BasicTextField(
                        value = state.searchQuery,
                        onValueChange = onSearchChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.textPrimary),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (state.searchQuery.isNotEmpty()) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = "Clear",
                        tint = c.textSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { onSearchChange("") }
                    )
                }
            }

            // Clean text-tab filter bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                listOf("All", "Dishes", "IFCT Raw", "Pantry", "My Saved").forEach { f ->
                    val active = state.foodFilter == f
                    Column(
                        modifier = Modifier.clickable {
                            if (!active) haptics.tick()
                            onFilterChange(f)
                        },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = f,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) c.textPrimary else c.textSecondary
                        )
                        Spacer(Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .height(2.dp)
                                .size(width = if (active) 20.dp else 0.dp, height = 2.dp)
                                .background(c.textPrimary)
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 0.75.dp, color = c.border)

            // Flat hairline-divided list (no floating box spam!)
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(state.catalogResults, key = { it.id }) { entry ->
                    val macros = when (entry) {
                        is CatalogEntry.Recipe -> catalog.macrosForRecipe(entry.def, 1.0)
                        is CatalogEntry.SingleFood -> entry.item.per100
                    }
                    val meta = when (entry) {
                        is CatalogEntry.Recipe -> "1 ${entry.def.defaultUnit}"
                        is CatalogEntry.SingleFood -> "100g"
                    }
                    val extraAliases = if (entry.source == FoodSource.CUSTOM) {
                        entry.aliases.filterNot { it.equals(entry.name, ignoreCase = true) }
                    } else emptyList()
                    val primaryTitle = if (extraAliases.isNotEmpty()) {
                        extraAliases.first().replaceFirstChar { it.titlecase() }
                    } else {
                        entry.name
                    }
                    val otherAliases = if (extraAliases.size > 1) extraAliases.drop(1) else emptyList()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedEntry = entry }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = primaryTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = c.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    SourceLabel(entry.source)
                                }
                                if (extraAliases.isNotEmpty()) {
                                    Text(
                                        text = entry.name,
                                        fontSize = 11.5.sp,
                                        color = c.textSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "$meta · P ${LocalMealParser.fmt(macros.protein)}  C ${LocalMealParser.fmt(macros.carbs)}  F ${LocalMealParser.fmt(macros.fat)}  Fib ${LocalMealParser.fmt(macros.fiber)}",
                                    fontSize = 12.sp,
                                    color = c.textSecondary
                                )
                                if (otherAliases.isNotEmpty()) {
                                    Text(
                                        text = "also: ${otherAliases.joinToString(", ")}",
                                        fontSize = 11.sp,
                                        color = c.accent,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Text(
                                text = "${macros.roundedKcal}",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = c.textPrimary,
                                modifier = Modifier.padding(start = 10.dp)
                            )
                            Text(
                                text = " kcal",
                                fontSize = 11.sp,
                                color = c.textSecondary
                            )
                            if (entry.source == FoodSource.CUSTOM) {
                                IconButton(
                                    onClick = {
                                        haptics.tick()
                                        editingAliasEntry = entry
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Outlined.Edit, contentDescription = "Edit aliases", tint = c.textSecondary, modifier = Modifier.size(15.dp))
                                }
                                IconButton(
                                    onClick = {
                                        haptics.warn()
                                        onDeleteCustom(entry.id)
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete", tint = c.textSecondary, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = c.border, modifier = Modifier.padding(start = 16.dp))
                    }
                }
            }
        }
    }

    selectedEntry?.let { entry ->
        LogFoodDialog(
            entry = entry,
            catalog = catalog,
            onDismiss = { selectedEntry = null },
            onConfirm = { amount, slot ->
                haptics.confirm()
                onLogEntry(entry, amount, slot)
                selectedEntry = null
            }
        )
    }

    editingAliasEntry?.let { entry ->
        EditAliasesDialog(
            entry = entry,
            onDismiss = { editingAliasEntry = null },
            onSave = { raw ->
                if (raw.isBlank()) haptics.warn() else haptics.confirm()
                onUpdateCustomAliases(entry, raw)
                editingAliasEntry = null
            }
        )
    }

    if (showCreateDialog) {
        CreateCustomFoodDialog(
            onDismiss = { showCreateDialog = false },
            onSave = { name, unit, g, kcal, p, carb, fat, fib ->
                haptics.confirm()
                onCreateCustom(name, unit, g, kcal, p, carb, fat, fib)
                showCreateDialog = false
            }
        )
    }
}

@Composable
private fun EditAliasesDialog(
    entry: CatalogEntry,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    val c = LocalNoFudgeColors.current
    val initial = remember(entry.id) {
        entry.aliases.filterNot { it.equals(entry.name, ignoreCase = true) }.joinToString(", ")
    }
    var aliasesText by remember(entry.id) { mutableStateOf(initial) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text("Edit aliases", style = MaterialTheme.typography.titleMedium, color = c.textPrimary)
                    Text(
                        entry.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textSecondary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (initial.isNotEmpty() || aliasesText.isNotEmpty()) {
                    IconButton(
                        onClick = { onSave("") },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = "Clear aliases",
                            tint = c.danger,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Comma-separated shortcuts (e.g. shake, morning shake). Both AI and offline search use these.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary
                )
                OutlinedTextField(
                    value = aliasesText,
                    onValueChange = { aliasesText = it },
                    placeholder = { Text("shake, morning shake", color = c.textSecondary) },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(aliasesText) }) {
                Text("Save", color = c.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = c.textSecondary)
            }
        }
    )
}

@Composable
private fun LogFoodDialog(
    entry: CatalogEntry,
    catalog: FoodCatalog,
    onDismiss: () -> Unit,
    onConfirm: (Double, MealSlot) -> Unit
) {
    val c = LocalNoFudgeColors.current
    val isRecipe = entry is CatalogEntry.Recipe
    var amountText by remember(entry.id) { mutableStateOf(if (isRecipe) "1" else "100") }
    var selectedSlot by remember { mutableStateOf(MealSlot.guessFromHour(LocalTime.now().hour)) }
    val amount = amountText.toDoubleOrNull()?.coerceAtLeast(0.1) ?: if (isRecipe) 1.0 else 100.0
    val macros = when (entry) {
        is CatalogEntry.Recipe -> catalog.macrosForRecipe(entry.def, amount)
        is CatalogEntry.SingleFood -> entry.item.macrosForGrams(amount)
    }
    val unitLabel = if (entry is CatalogEntry.Recipe) entry.def.defaultUnit else "grams"

    val extraAliases = if (entry.source == FoodSource.CUSTOM) {
        entry.aliases.filterNot { it.equals(entry.name, ignoreCase = true) }
    } else emptyList()
    val dialogTitle = if (extraAliases.isNotEmpty()) {
        extraAliases.first().replaceFirstChar { it.titlecase() }
    } else entry.name

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(dialogTitle, style = MaterialTheme.typography.titleMedium, color = c.textPrimary)
                if (extraAliases.isNotEmpty()) {
                    Text(entry.name, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 2)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(entry.source.label, style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount ($unitLabel)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Surface(color = c.cardMuted, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("${macros.roundedKcal} kcal", fontWeight = FontWeight.SemiBold, color = c.textPrimary, fontSize = 18.sp)
                        Text(
                            "P ${LocalMealParser.fmt(macros.protein)}g · C ${LocalMealParser.fmt(macros.carbs)}g · F ${LocalMealParser.fmt(macros.fat)}g · Fib ${LocalMealParser.fmt(macros.fiber)}g",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textSecondary
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MealSlot.entries.forEach { slot ->
                        val active = selectedSlot == slot
                        Text(
                            text = slot.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) c.textPrimary else c.textSecondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (active) c.cardMuted else c.canvas)
                                .clickable { selectedSlot = slot }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }
                if (entry is CatalogEntry.Recipe) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Per 1 ${entry.def.defaultUnit}:", style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
                        entry.def.ingredients.forEach { ing ->
                            val nm = catalog.foodById(ing.foodId)?.name ?: ing.foodId
                            Text("· $nm (${LocalMealParser.fmt(ing.grams)}g)", fontSize = 11.sp, color = c.textSecondary)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(amount, selectedSlot) },
                colors = ButtonDefaults.buttonColors(containerColor = c.textPrimary, contentColor = c.canvas)
            ) { Text("Add") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = c.textSecondary) }
        }
    )
}

@Composable
private fun CreateCustomFoodDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, Double, Double, Double, Double, Double, Double) -> Unit
) {
    val c = LocalNoFudgeColors.current
    var name by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("serving") }
    var grams by remember { mutableStateOf("100") }
    var kcal by remember { mutableStateOf("") }
    var protein by remember { mutableStateOf("") }
    var carbs by remember { mutableStateOf("") }
    var fat by remember { mutableStateOf("") }
    var fiber by remember { mutableStateOf("0") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        title = { Text("New Custom Food", style = MaterialTheme.typography.titleMedium, color = c.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = unit, onValueChange = { unit = it }, label = { Text("Unit") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = grams, onValueChange = { grams = it }, label = { Text("Grams") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = kcal, onValueChange = { kcal = it }, label = { Text("Calories (per unit)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = protein, onValueChange = { protein = it }, label = { Text("Protein g") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = carbs, onValueChange = { carbs = it }, label = { Text("Carbs g") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = fat, onValueChange = { fat = it }, label = { Text("Fat g") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = fiber, onValueChange = { fiber = it }, label = { Text("Fiber g") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = c.textPrimary, contentColor = c.canvas),
                onClick = {
                    val p = protein.toDoubleOrNull() ?: 0.0
                    val cb = carbs.toDoubleOrNull() ?: 0.0
                    val f = fat.toDoubleOrNull() ?: 0.0
                    val k = kcal.toDoubleOrNull() ?: (p * 4 + cb * 4 + f * 9)
                    onSave(name, unit, grams.toDoubleOrNull() ?: 100.0, k, p, cb, f, fiber.toDoubleOrNull() ?: 0.0)
                }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = c.textSecondary) }
        }
    )
}
