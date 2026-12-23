package com.nofudge.app.ui.screens

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nofudge.app.data.ChatMessage
import com.nofudge.app.data.ChatMessageType
import com.nofudge.app.data.ChatRole
import com.nofudge.app.data.LoggedMeal
import com.nofudge.app.data.MealSlot
import com.nofudge.app.ui.components.DailyMacroStrip
import com.nofudge.app.ui.components.MealLogCard
import com.nofudge.app.ui.theme.LocalNoFudgeColors
import com.nofudge.app.viewmodel.NoFudgeUiState
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun ChatScreen(
    state: NoFudgeUiState,
    onChangeDate: (Long) -> Unit,
    onSend: (String, Boolean) -> Unit,
    onAttachPhoto: (Uri) -> Unit,
    onClearPhoto: () -> Unit,
    onUpdateIngredientGrams: (Long, Double) -> Unit,
    onScaleMeal: (LoggedMeal, Double) -> Unit,
    onChangeSlot: (Long, MealSlot) -> Unit,
    onSaveCustom: (LoggedMeal) -> Unit,
    onDeleteMeal: (Long) -> Unit,
    onRetryAi: (String) -> Unit,
    onSearchFood: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    val c = LocalNoFudgeColors.current
    var input by remember { mutableStateOf("") }
    var showModelMenu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAttachPhoto(uri)
    }

    LaunchedEffect(state.messages.size, state.isAiBusy) {
        val total = state.messages.size + if (state.isAiBusy) 1 else 0
        if (total > 0) listState.animateScrollToItem(total)
    }

    val today = LocalDate.now()
    val dateLabel = when (state.selectedDate) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> state.selectedDate.format(DateTimeFormatter.ofPattern("d MMM"))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.canvas)
    ) {
        // Minimal top header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "SludgeFree",
                    style = MaterialTheme.typography.headlineSmall,
                    color = c.textPrimary
                )
                if (state.aiSettings.isConfigured) {
                    val modelChoices = listOf(
                        Triple("gemini-3.5-flash-lite", "3.5 Lite", "Default"),
                        Triple("gemini-3.1-flash-lite", "3.1 Lite", "Fastest")
                    )
                    val activeLabel = modelChoices.firstOrNull { it.first == state.aiSettings.model }?.second
                        ?: state.aiSettings.model.removePrefix("gemini-")
                    Box {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { showModelMenu = true }
                                .padding(horizontal = 4.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = activeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = c.textSecondary
                            )
                            Icon(
                                Icons.Outlined.KeyboardArrowDown,
                                contentDescription = "Switch model",
                                tint = c.textSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showModelMenu,
                            onDismissRequest = { showModelMenu = false },
                            containerColor = c.card
                        ) {
                            modelChoices.forEach { (id, title, hint) ->
                                val selected = state.aiSettings.model == id
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = title,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = if (selected) c.accent else c.textPrimary,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                            )
                                            Text(hint, style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
                                        }
                                    },
                                    trailingIcon = if (selected) {
                                        { Icon(Icons.Outlined.Check, contentDescription = null, tint = c.accent, modifier = Modifier.size(15.dp)) }
                                    } else null,
                                    onClick = {
                                        onSelectModel(id)
                                        showModelMenu = false
                                    }
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Offline",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textSecondary,
                        modifier = Modifier.clickable(onClick = onOpenSettings)
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onChangeDate(-1) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Outlined.ChevronLeft, contentDescription = "Previous day", tint = c.textSecondary, modifier = Modifier.size(18.dp))
                }
                Text(
                    text = dateLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = c.textPrimary
                )
                IconButton(
                    onClick = { onChangeDate(1) },
                    enabled = state.selectedDate.isBefore(today),
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        Icons.Outlined.ChevronRight,
                        contentDescription = "Next day",
                        tint = if (state.selectedDate.isBefore(today)) c.textSecondary else c.border,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // Flat compact daily summary strip
        DailyMacroStrip(
            totals = state.todayTotals,
            targets = state.targets
        )

        // Chat stream
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.messages.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 88.dp, start = 20.dp, end = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "What did you eat?",
                            style = MaterialTheme.typography.titleMedium,
                            color = c.textPrimary
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Type a meal, send a photo, or ask anything.\nMacros come from IFCT 2017 tables.",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textSecondary,
                            textAlign = TextAlign.Center
                        )
                        if (!state.aiSettings.isConfigured) {
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = "Add Gemini API key in Settings →",
                                style = MaterialTheme.typography.labelMedium,
                                color = c.accent,
                                modifier = Modifier.clickable(onClick = onOpenSettings)
                            )
                        }
                    }
                }
            } else {
                item { Spacer(Modifier.height(1.dp)) }
            }

            items(state.messages, key = { it.id }) { msg ->
                ChatMessageRow(
                    msg = msg,
                    state = state,
                    onUpdateIngredientGrams = onUpdateIngredientGrams,
                    onScaleMeal = onScaleMeal,
                    onChangeSlot = onChangeSlot,
                    onSaveCustom = onSaveCustom,
                    onDeleteMeal = onDeleteMeal,
                    onRetryAi = onRetryAi,
                    onSearchFood = onSearchFood
                )
            }

            if (state.isAiBusy) {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(vertical = 2.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 1.8.dp,
                            color = c.textSecondary
                        )
                        Text(
                            text = "Thinking…",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textSecondary
                        )
                    }
                }
            }
        }

        // Pending photo strip
        if (state.pendingPhotoPath != null) {
            val thumb = remember(state.pendingPhotoPath) { BitmapFactory.decodeFile(state.pendingPhotoPath) }
            Row(
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.card)
                    .padding(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (thumb != null) {
                    Image(
                        bitmap = thumb.asImageBitmap(),
                        contentDescription = "Attached photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(7.dp))
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = if (state.aiSettings.isConfigured) "Photo attached" else "Add API key in Settings for photos",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.textSecondary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onClearPhoto, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Outlined.Close, contentDescription = "Remove photo", tint = c.textSecondary, modifier = Modifier.size(15.dp))
                }
            }
        }

        // Clean minimal single-capsule composer
        HorizontalDivider(thickness = 0.75.dp, color = c.border)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.canvas)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = c.card,
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(0.75.dp, c.border)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 6.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            Icons.Outlined.PhotoCamera,
                            contentDescription = "Attach photo",
                            tint = c.textSecondary,
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (input.isEmpty()) {
                            Text(
                                text = "Log a meal or ask…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = c.textSecondary.copy(alpha = 0.75f)
                            )
                        }
                        BasicTextField(
                            value = input,
                            onValueChange = { input = it },
                            maxLines = 4,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.textPrimary),
                            cursorBrush = SolidColor(c.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (!state.isAiBusy && (input.isNotBlank() || state.pendingPhotoPath != null)) {
                                        onSend(input, false)
                                        input = ""
                                    }
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    val canSend = !state.isAiBusy && (input.isNotBlank() || state.pendingPhotoPath != null)
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(if (canSend) c.textPrimary else c.cardMuted)
                            .clickable(enabled = canSend) {
                                onSend(input, false)
                                input = ""
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.Send,
                            contentDescription = "Send",
                            tint = if (canSend) c.canvas else c.textSecondary.copy(alpha = 0.5f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatMessageRow(
    msg: ChatMessage,
    state: NoFudgeUiState,
    onUpdateIngredientGrams: (Long, Double) -> Unit,
    onScaleMeal: (LoggedMeal, Double) -> Unit,
    onChangeSlot: (Long, MealSlot) -> Unit,
    onSaveCustom: (LoggedMeal) -> Unit,
    onDeleteMeal: (Long) -> Unit,
    onRetryAi: (String) -> Unit,
    onSearchFood: (String) -> Unit
) {
    val c = LocalNoFudgeColors.current
    if (msg.role == ChatRole.USER) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Surface(
                color = c.userBubble,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 4.dp),
                modifier = Modifier.widthIn(max = 285.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
                    if (!msg.photoPath.isNullOrBlank()) {
                        val bmp = remember(msg.photoPath) { BitmapFactory.decodeFile(msg.photoPath) }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Meal photo",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(140.dp)
                                    .clip(RoundedCornerShape(10.dp))
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                    Text(
                        text = msg.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.userBubbleText
                    )
                }
            }
        }
        return
    }

    when (msg.type) {
        ChatMessageType.MEAL_LOG -> {
            val attached = msg.mealIds.mapNotNull { state.mealsById[it] }
            if (attached.isEmpty()) {
                Text(
                    text = "Removed",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.textSecondary
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (msg.text.isNotBlank() && !msg.text.startsWith("Logged ")) {
                        Text(
                            text = msg.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textSecondary,
                            modifier = Modifier.widthIn(max = 310.dp)
                        )
                    }
                    attached.forEach { meal ->
                        MealLogCard(
                            meal = meal,
                            onUpdateIngredientGrams = onUpdateIngredientGrams,
                            onScaleMeal = onScaleMeal,
                            onChangeSlot = onChangeSlot,
                            onSaveCustom = onSaveCustom,
                            onDelete = onDeleteMeal
                        )
                    }
                }
            }
        }

        ChatMessageType.UNMATCHED -> {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = msg.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val q = msg.unmatchedQuery.orEmpty()
                    Text(
                        text = "Try AI",
                        style = MaterialTheme.typography.labelMedium,
                        color = c.accent,
                        modifier = Modifier.clickable { onRetryAi(q) }
                    )
                    Text(
                        text = "Search Foods",
                        style = MaterialTheme.typography.labelMedium,
                        color = c.textPrimary,
                        modifier = Modifier.clickable { onSearchFood(q) }
                    )
                }
            }
        }

        ChatMessageType.ERROR -> {
            Text(
                text = msg.text,
                style = MaterialTheme.typography.bodySmall,
                color = c.danger,
                modifier = Modifier.widthIn(max = 320.dp)
            )
        }

        else -> {
            Text(
                text = msg.text,
                style = MaterialTheme.typography.bodyMedium,
                color = c.textPrimary,
                modifier = Modifier.widthIn(max = 320.dp)
            )
        }
    }
}
