package com.nofudge.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nofudge.app.BuildConfig
import com.nofudge.app.data.AppUpdater
import com.nofudge.app.data.ReleaseInfo
import com.nofudge.app.data.UpdateState
import com.nofudge.app.ui.theme.LocalAppHaptics
import com.nofudge.app.ui.theme.LocalNoFudgeColors
import kotlin.math.roundToInt

@Composable
fun UpdateDialog(
    state: UpdateState,
    onDownload: (ReleaseInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: () -> Unit,
    onOpenReleasePage: (String) -> Unit,
    onDismiss: (skipVersion: Boolean) -> Unit
) {
    val c = LocalNoFudgeColors.current
    val haptics = LocalAppHaptics.current

    when (state) {
        is UpdateState.Available -> {
            val r = state.release
            AlertDialog(
                onDismissRequest = { onDismiss(false) },
                containerColor = c.card,
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Update available", color = c.textPrimary, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "v${BuildConfig.VERSION_NAME} → ${r.tagName}  ·  ${AppUpdater.formatBytes(r.apkSizeBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = c.textSecondary
                        )
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            color = c.cardMuted,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (r.sha256Source != null) {
                                    "Integrity: SHA-256 (${r.sha256Source}) + signature check"
                                } else {
                                    "Integrity: Android signing certificate check"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = c.textSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                        if (r.notes.isNotBlank()) {
                            HorizontalDivider(thickness = 0.5.dp, color = c.border)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 220.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = formatReleaseNotes(r.notes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = c.textPrimary
                                )
                            }
                        }
                        Text(
                            text = "Skip ${r.tagName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = c.textSecondary,
                            modifier = Modifier
                                .clickable {
                                    haptics.tick()
                                    onDismiss(true)
                                }
                                .padding(top = 2.dp)
                        )
                    }
                },
                confirmButton = {
                    DialogPrimaryButton(label = "Download & install") {
                        haptics.confirm()
                        onDownload(r)
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        haptics.tick()
                        onDismiss(false)
                    }) {
                        Text("Later", color = c.textSecondary)
                    }
                }
            )
        }

        is UpdateState.Downloading -> {
            val pct = state.progress?.let { (it * 100f).roundToInt().coerceIn(0, 100) }
            val progressLine = if (state.totalBytes > 0L) {
                "${AppUpdater.formatBytes(state.downloadedBytes)} / ${AppUpdater.formatBytes(state.totalBytes)} · ${pct ?: 0}%"
            } else {
                AppUpdater.formatBytes(state.downloadedBytes)
            }
            AlertDialog(
                onDismissRequest = {},
                containerColor = c.card,
                title = {
                    Text("Downloading ${state.release.tagName}", color = c.textPrimary, style = MaterialTheme.typography.titleMedium)
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (state.progress != null) {
                            LinearProgressIndicator(
                                progress = { state.progress },
                                color = c.accent,
                                trackColor = c.border,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                            )
                        } else {
                            LinearProgressIndicator(
                                color = c.accent,
                                trackColor = c.border,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                            )
                        }
                        Text(progressLine, style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        haptics.tick()
                        onCancelDownload()
                    }) {
                        Text("Cancel", color = c.textPrimary)
                    }
                }
            )
        }

        is UpdateState.Verifying -> {
            AlertDialog(
                onDismissRequest = {},
                containerColor = c.card,
                title = {
                    Text("Verifying update", color = c.textPrimary, style = MaterialTheme.typography.titleMedium)
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        LinearProgressIndicator(
                            color = c.accent,
                            trackColor = c.border,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                        Text(
                            "Checking SHA-256 checksum & signing certificate…",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textSecondary
                        )
                    }
                },
                confirmButton = {}
            )
        }

        is UpdateState.ReadyToInstall -> {
            AlertDialog(
                onDismissRequest = { onDismiss(false) },
                containerColor = c.card,
                title = {
                    Text("Ready to install", color = c.textPrimary, style = MaterialTheme.typography.titleMedium)
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "${state.release.tagName} downloaded (${AppUpdater.formatBytes(state.release.apkSizeBytes)})",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textPrimary
                        )
                        Text(
                            text = if (state.sha256Verified) {
                                "✓ SHA-256 & signing certificate verified"
                            } else {
                                "✓ Signing certificate verified (no SHA-256 published)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = c.accent
                        )
                        if (state.needsInstallPermission) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Allow SludgeFree to install unknown apps in Android Settings to finish updating.",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.textSecondary
                            )
                        }
                    }
                },
                confirmButton = {
                    DialogPrimaryButton(
                        label = if (state.needsInstallPermission) "Allow & install" else "Install now"
                    ) {
                        haptics.confirm()
                        onInstall()
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        haptics.tick()
                        onDismiss(false)
                    }) {
                        Text("Later", color = c.textSecondary)
                    }
                }
            )
        }

        is UpdateState.Error -> {
            AlertDialog(
                onDismissRequest = { onDismiss(false) },
                containerColor = c.card,
                title = {
                    Text("Update failed", color = c.textPrimary, style = MaterialTheme.typography.titleMedium)
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(state.message, style = MaterialTheme.typography.bodySmall, color = c.danger)
                        state.retryRelease?.let { r ->
                            Text(
                                text = "Open ${r.tagName} on GitHub ↗",
                                style = MaterialTheme.typography.labelSmall,
                                color = c.accent,
                                modifier = Modifier.clickable {
                                    haptics.tick()
                                    onOpenReleasePage(r.htmlUrl)
                                }
                            )
                        }
                    }
                },
                confirmButton = {
                    val retry = state.retryRelease
                    if (retry != null) {
                        DialogPrimaryButton(label = "Retry") {
                            haptics.confirm()
                            onDownload(retry)
                        }
                    } else {
                        DialogPrimaryButton(label = "Close") {
                            haptics.tick()
                            onDismiss(false)
                        }
                    }
                },
                dismissButton = {
                    if (state.retryRelease != null) {
                        TextButton(onClick = {
                            haptics.tick()
                            onDismiss(false)
                        }) {
                            Text("Close", color = c.textSecondary)
                        }
                    }
                }
            )
        }

        UpdateState.Idle,
        UpdateState.Checking,
        is UpdateState.UpToDate,
        is UpdateState.NoRelease -> Unit
    }
}

@Composable
private fun DialogPrimaryButton(label: String, onClick: () -> Unit) {
    val c = LocalNoFudgeColors.current
    Surface(
        color = c.textPrimary,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .height(38.dp)
            .clickable(onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 16.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = c.canvas
            )
        }
    }
}

private fun formatReleaseNotes(raw: String): String {
    return raw.lineSequence()
        .map { line ->
            val trimmed = line.trimEnd()
            when {
                trimmed.startsWith("### ") -> trimmed.removePrefix("### ").trim()
                trimmed.startsWith("## ") -> trimmed.removePrefix("## ").trim()
                trimmed.startsWith("# ") -> trimmed.removePrefix("# ").trim()
                trimmed.startsWith("- ") -> "• " + trimmed.removePrefix("- ")
                trimmed.startsWith("* ") -> "• " + trimmed.removePrefix("* ")
                else -> trimmed
            }
        }
        .joinToString("\n")
        .replace("**", "")
        .trim()
}
