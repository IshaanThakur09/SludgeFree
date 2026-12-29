package com.nofudge.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.RestaurantMenu
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nofudge.app.data.UpdateState
import com.nofudge.app.ui.components.UpdateDialog
import com.nofudge.app.ui.screens.ChatScreen
import com.nofudge.app.ui.screens.FoodsScreen
import com.nofudge.app.ui.screens.HistoryScreen
import com.nofudge.app.ui.screens.SettingsScreen
import com.nofudge.app.ui.theme.AppHaptics
import com.nofudge.app.ui.theme.LocalAppHaptics
import com.nofudge.app.ui.theme.NoFudgeTheme
import com.nofudge.app.ui.theme.LocalNoFudgeColors
import com.nofudge.app.viewmodel.AppTab
import com.nofudge.app.viewmodel.NoFudgeViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: NoFudgeViewModel = viewModel()
            NoFudgeRoot(vm)
        }
    }
}

@Composable
private fun NoFudgeRoot(vm: NoFudgeViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.toastMessage) {
        state.toastMessage?.let {
            snackbarHostState.showSnackbar(it)
            vm.clearToast()
        }
    }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    if (!BuildConfig.DEBUG) {
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    vm.onAppResumed()
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        LaunchedEffect(vm) {
            vm.externalIntents.collect { intent ->
                runCatching { context.startActivity(intent) }
                    .onFailure { snackbarHostState.showSnackbar("Couldn't launch installer or settings.") }
            }
        }
    }

    val hasUpdateBadge = !BuildConfig.DEBUG &&
        (state.updateState is UpdateState.Available || state.updateState is UpdateState.ReadyToInstall)
    val haptics = remember(context, state.hapticSettings) {
        AppHaptics(context, state.hapticSettings)
    }

    NoFudgeTheme(mode = state.themeMode) {
        CompositionLocalProvider(LocalAppHaptics provides haptics) {
        val c = LocalNoFudgeColors.current
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            containerColor = c.canvas,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.canvas)
                        .navigationBarsPadding()
                ) {
                    HorizontalDivider(thickness = 0.75.dp, color = c.border)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val items = listOf(
                            AppTab.CHAT to Icons.Outlined.ChatBubbleOutline,
                            AppTab.FOODS to Icons.Outlined.RestaurantMenu,
                            AppTab.HISTORY to Icons.Outlined.BarChart,
                            AppTab.SETTINGS to Icons.Outlined.Settings
                        )
                        items.forEach { (tab, icon) ->
                            val active = state.activeTab == tab
                            val tint = if (active) c.textPrimary else c.textSecondary.copy(alpha = 0.7f)
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        if (!active) haptics.tick()
                                        vm.selectTab(tab)
                                    }
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Box {
                                    Icon(icon, contentDescription = tab.label, tint = tint, modifier = Modifier.size(20.dp))
                                    if (tab == AppTab.SETTINGS && hasUpdateBadge) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .align(Alignment.TopEnd)
                                                .offset(x = 2.dp, y = (-1).dp)
                                                .background(c.accent, CircleShape)
                                        )
                                    }
                                }
                                Text(
                                    text = tab.label,
                                    fontSize = 10.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = tint
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (state.activeTab) {
                    AppTab.CHAT -> ChatScreen(
                        state = state,
                        onChangeDate = vm::changeDate,
                        onSelectDate = vm::jumpToDate,
                        onSend = vm::sendChatMessage,
                        onAttachPhoto = vm::attachPhoto,
                        onClearPhoto = vm::clearPendingPhoto,
                        onUpdateIngredientGrams = vm::updateIngredientGrams,
                        onScaleMeal = vm::scaleMeal,
                        onChangeSlot = vm::updateMealSlot,
                        onSaveCustom = vm::saveMealAsCustomFood,
                        onDeleteMeal = vm::deleteMeal,
                        onRetryAi = vm::retryUnmatchedWithAi,
                        onSearchFood = { q ->
                            vm.setSearchQuery(q)
                            vm.selectTab(AppTab.FOODS)
                        },
                        onSelectModel = vm::selectAiModel,
                        onOpenSettings = { vm.selectTab(AppTab.SETTINGS) },
                        onQuickLogTemplate = vm::logQuickTemplate,
                        onClearDay = vm::clearSelectedDate
                    )

                    AppTab.FOODS -> FoodsScreen(
                        state = state,
                        catalog = vm.catalog,
                        onSearchChange = vm::setSearchQuery,
                        onFilterChange = vm::setFoodFilter,
                        onLogEntry = vm::logCatalogEntry,
                        onCreateCustom = vm::createCustomFood,
                        onDeleteCustom = vm::deleteCustomEntry,
                        onUpdateCustomAliases = vm::updateCustomAliases
                    )

                    AppTab.HISTORY -> HistoryScreen(
                        state = state,
                        onJumpToDate = vm::jumpToDate,
                        onBuildCsv = vm::buildCsvExport,
                        onBuildJson = vm::buildJsonExport
                    )

                    AppTab.SETTINGS -> SettingsScreen(
                        state = state,
                        onSaveTargets = vm::saveTargets,
                        onSaveAi = vm::saveAiSettings,
                        onTestAiKey = vm::testAiKey,
                        onResetUsage = vm::resetAiUsageToday,
                        onSaveAiLimits = vm::saveAiLimits,
                        onThemeChange = vm::setThemeMode,
                        onHapticsChange = vm::setHapticSettings,
                        onAutoCheckUpdatesChange = vm::setAutoCheckUpdates,
                        onCheckUpdates = { vm.checkForUpdates(manual = true) },
                        onOpenUpdateDialog = vm::openUpdateDialog,
                        onClearAll = vm::clearAllLogs
                    )
                }
            }
        }

        if (!BuildConfig.DEBUG && state.showUpdateDialog) {
            UpdateDialog(
                state = state.updateState,
                onDownload = vm::startUpdateDownload,
                onCancelDownload = vm::cancelUpdateDownload,
                onInstall = vm::requestInstallReadyApk,
                onOpenReleasePage = vm::openReleasePage,
                onDismiss = vm::dismissUpdateDialog
            )
        }
        }
    }
}
