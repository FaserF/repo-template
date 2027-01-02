// SPDX-License-Identifier: MIT
package de.faserf.updater.ui.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.updater.UpdateCenterPhase
import de.faserf.updater.UpdateCenterState

/**
 * Calm, Google TV / Apple TV style hero card showing current state, version transition,
 * channel pill, progress bar, and a single prominent primary action.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdateHeroCard(
    state: UpdateCenterState,
    isTv: Boolean,
    primaryFocusRequester: FocusRequester,
    onCheck: () -> Unit,
    onDownloadOrInstall: () -> Unit,
    onInstallReady: () -> Unit,
    onCancel: () -> Unit,
    onRequestPermission: (() -> Unit)?,
    onSnooze: (() -> Unit)?,
    onSkip: (() -> Unit)?,
    onOpenSettings: () -> Unit,
    onCopySha256: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val de = state.isGerman
    val scheme = MaterialTheme.colorScheme
    val installedLabel = state.installedVersion.removePrefix("v").ifBlank { "0.0.0" }
    val targetLabel = state.availableVersion?.removePrefix("v").orEmpty()

    val headline = when (state.phase) {
        UpdateCenterPhase.CHECKING -> if (de) "Suche nach Updates…" else "Checking for updates…"
        UpdateCenterPhase.UP_TO_DATE -> if (de) "Alles auf dem neuesten Stand" else "You're up to date"
        UpdateCenterPhase.AVAILABLE -> if (de) "Update v$targetLabel verfügbar" else "Update v$targetLabel available"
        UpdateCenterPhase.DOWNLOADING -> if (de) "Lade v$targetLabel… ${state.progressPercent}%" else "Downloading v$targetLabel… ${state.progressPercent}%"
        UpdateCenterPhase.VERIFYING -> if (de) "Prüfe Download…" else "Verifying download…"
        UpdateCenterPhase.READY -> if (de) "v$targetLabel bereit zur Installation" else "v$targetLabel ready to install"
        UpdateCenterPhase.INSTALLING -> if (de) "Installation läuft…" else "Installing update…"
        UpdateCenterPhase.COUNTDOWN_INSTALL -> if (de) "Installiere in ${state.countdownSeconds}s…" else "Installing in ${state.countdownSeconds}s…"
        UpdateCenterPhase.ERROR -> if (de) "Update-Prüfung fehlgeschlagen" else "Update check failed"
        UpdateCenterPhase.IDLE -> if (de) "Installiert: v$installedLabel" else "Installed v$installedLabel"
    }

    val iconTint = when (state.phase) {
        UpdateCenterPhase.ERROR -> scheme.error
        UpdateCenterPhase.UP_TO_DATE -> scheme.primary
        UpdateCenterPhase.AVAILABLE, UpdateCenterPhase.READY, UpdateCenterPhase.COUNTDOWN_INSTALL -> scheme.primary
        else -> scheme.onPrimaryContainer
    }
    val iconBg = when (state.phase) {
        UpdateCenterPhase.ERROR -> scheme.errorContainer
        else -> scheme.primaryContainer
    }

    UpdateSectionSurface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        containerColor = scheme.surfaceContainerHigh.copy(alpha = 0.86f),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(if (isTv) 28.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Box(
                    modifier = Modifier.size(if (isTv) 64.dp else 52.dp).clip(CircleShape).background(iconBg),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.phase == UpdateCenterPhase.CHECKING || state.phase == UpdateCenterPhase.VERIFYING || state.phase == UpdateCenterPhase.INSTALLING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(if (isTv) 30.dp else 24.dp),
                            strokeWidth = 3.dp,
                            color = iconTint,
                        )
                    } else {
                        Icon(
                            imageVector = when (state.phase) {
                                UpdateCenterPhase.ERROR -> Icons.Rounded.ErrorOutline
                                UpdateCenterPhase.UP_TO_DATE -> Icons.Rounded.CheckCircle
                                UpdateCenterPhase.READY, UpdateCenterPhase.COUNTDOWN_INSTALL -> Icons.Rounded.SystemUpdate
                                UpdateCenterPhase.AVAILABLE, UpdateCenterPhase.DOWNLOADING -> Icons.Rounded.Download
                                else -> Icons.Rounded.Refresh
                            },
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(if (isTv) 32.dp else 26.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = headline,
                        style = if (isTv) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val versionPill = if (targetLabel.isNotBlank() && state.phase in setOf(
                                UpdateCenterPhase.AVAILABLE,
                                UpdateCenterPhase.DOWNLOADING,
                                UpdateCenterPhase.VERIFYING,
                                UpdateCenterPhase.READY,
                                UpdateCenterPhase.INSTALLING,
                                UpdateCenterPhase.COUNTDOWN_INSTALL,
                            )
                        ) {
                            "v$installedLabel → v$targetLabel"
                        } else {
                            "v$installedLabel"
                        }
                        UpdatePillBadge(versionPill, scheme.surfaceContainerHighest, scheme.onSurface)
                        ChannelPillBadge(state.channel, isGerman = de)
                        state.buildLabel.takeIf { it.isNotBlank() }?.let {
                            UpdatePillBadge(it, scheme.surfaceContainerHighest, scheme.onSurfaceVariant)
                        }
                        state.downloadSizeLabel?.takeIf { it.isNotBlank() }?.let {
                            UpdatePillBadge(it, scheme.surfaceContainerHighest, scheme.onSurfaceVariant)
                        }
                        state.availableReleaseDate?.take(10)?.takeIf { it.isNotBlank() }?.let {
                            UpdatePillBadge(it, scheme.surfaceContainerHighest, scheme.onSurfaceVariant)
                        }
                        if (state.stale) {
                            UpdatePillBadge(
                                if (de) "Zwischengespeichert" else "Cached",
                                scheme.secondaryContainer,
                                scheme.onSecondaryContainer,
                            )
                        }
                    }
                }
            }

            if (!state.statusMessage.isNullOrBlank()) {
                Text(
                    text = state.statusMessage.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state.phase == UpdateCenterPhase.ERROR) scheme.error else scheme.onSurfaceVariant,
                )
            }

            if (state.phase == UpdateCenterPhase.DOWNLOADING) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        progress = { (state.progressPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        val sizeLine = if (state.waitingForNetwork) {
                            if (de) "Warte auf Netzwerk…" else "Waiting for network…"
                        } else {
                            "${formatUpdateBytes(state.downloadedBytes)} / ${formatUpdateBytes(state.totalBytes)}"
                        }
                        Text(sizeLine, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                        val speedParts = buildList {
                            if (state.speedBytesPerSec > 0L) add("${formatUpdateBytes(state.speedBytesPerSec)}/s")
                            formatEtaSeconds(state.etaSeconds, de)?.let(::add)
                        }.joinToString(" · ")
                        if (speedParts.isNotBlank()) {
                            Text(speedParts, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                        }
                    }
                }
            }

            if (state.permissionNeeded && onRequestPermission != null) {
                OutlinedButton(
                    onClick = onRequestPermission,
                    modifier = Modifier.fillMaxWidth().updateFocusRing(isTv, CircleShape),
                ) { Text(if (de) "App-Installationen erlauben" else "Allow app installs") }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val primaryMod = Modifier
                    .focusRequester(primaryFocusRequester)
                    .updateFocusRing(isTv, CircleShape)
                    .height(if (isTv) 52.dp else 46.dp)
                when (state.phase) {
                    UpdateCenterPhase.IDLE, UpdateCenterPhase.UP_TO_DATE, UpdateCenterPhase.ERROR -> {
                        Button(onClick = onCheck, modifier = primaryMod) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text(if (de) "Nach Updates suchen" else "Check for updates", maxLines = 1, softWrap = false)
                        }
                    }
                    UpdateCenterPhase.AVAILABLE -> {
                        Button(onClick = onDownloadOrInstall, modifier = primaryMod) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            val sz = state.downloadSizeLabel?.let { " ($it)" }.orEmpty()
                            Text(if (de) "Laden & installieren$sz" else "Download & install$sz", maxLines = 1, softWrap = false)
                        }
                        if (onSnooze != null) {
                            OutlinedButton(
                                onClick = onSnooze,
                                modifier = Modifier.updateFocusRing(isTv, CircleShape).height(if (isTv) 52.dp else 46.dp),
                            ) { Text(if (de) "24h später" else "Snooze 24h", maxLines = 1, softWrap = false) }
                        }
                        if (onSkip != null) {
                            TextButton(
                                onClick = onSkip,
                                modifier = Modifier.updateFocusRing(isTv, CircleShape),
                            ) { Text(if (de) "Überspringen" else "Skip", maxLines = 1, softWrap = false) }
                        }
                    }
                    UpdateCenterPhase.READY -> {
                        Button(onClick = onInstallReady, modifier = primaryMod) {
                            Icon(Icons.Rounded.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text(if (de) "Jetzt installieren" else "Install now", maxLines = 1, softWrap = false)
                        }
                    }
                    UpdateCenterPhase.CHECKING, UpdateCenterPhase.DOWNLOADING, UpdateCenterPhase.VERIFYING,
                    UpdateCenterPhase.INSTALLING, UpdateCenterPhase.COUNTDOWN_INSTALL -> {
                        OutlinedButton(onClick = onCancel, modifier = primaryMod) {
                            val cancelText = if (state.phase == UpdateCenterPhase.COUNTDOWN_INSTALL) {
                                if (de) "Abbrechen (${state.countdownSeconds}s)" else "Cancel (${state.countdownSeconds}s)"
                            } else {
                                if (de) "Abbrechen" else "Cancel"
                            }
                            Text(cancelText, maxLines = 1, softWrap = false)
                        }
                    }
                }
                val sha = state.sha256Short
                if (!sha.isNullOrBlank() && onCopySha256 != null && !isTv) {
                    TextButton(onClick = { onCopySha256(state.sha256Full ?: sha) }) {
                        Text("SHA-256 ${sha.take(8)}…", maxLines = 1, softWrap = false)
                    }
                }
                OutlinedButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.updateFocusRing(isTv, CircleShape).height(if (isTv) 52.dp else 46.dp),
                ) {
                    Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(if (de) "Einstellungen" else "Settings", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}
