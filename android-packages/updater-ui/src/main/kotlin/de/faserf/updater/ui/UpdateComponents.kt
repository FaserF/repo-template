package de.faserf.updater.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.m3.Markdown
import de.faserf.updater.AutoUpdatePolicy
import de.faserf.updater.InstallPhase
import de.faserf.updater.ProgressEvent
import de.faserf.updater.ReleaseInfo
import de.faserf.updater.UpdateChannel

@Composable
fun UpdateBanner(
    versionTag: String,
    stale: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.update_available_title, versionTag), style = MaterialTheme.typography.titleMedium)
                if (stale) {
                    Text(stringResource(R.string.update_cached_hint), style = MaterialTheme.typography.bodySmall)
                }
            }
            Button(onClick = onOpen) {
                Text(stringResource(R.string.update_action_view))
            }
        }
    }
}

@Composable
fun UpdateProgress(progress: ProgressEvent, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(progress.phase.name.lowercase().replace('_', ' '), style = MaterialTheme.typography.labelLarge)
        if (progress.phase == InstallPhase.DOWNLOADING && progress.bytesTotal > 0L) {
            LinearProgressIndicator(progress = { progress.pct / 100f }, modifier = Modifier.fillMaxWidth())
            Text("${progress.pct}%", style = MaterialTheme.typography.bodySmall)
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
fun UpdateDialog(
    target: ReleaseInfo,
    between: List<ReleaseInfo>,
    progress: ProgressEvent?,
    onInstall: () -> Unit,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
) {
    val entries = between.ifEmpty { listOf(target) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.update_available_title, target.tagName)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (progress != null && progress.phase != InstallPhase.IDLE) {
                    UpdateProgress(progress)
                }
                entries.forEach { rel ->
                    Text(rel.tagName, style = MaterialTheme.typography.titleSmall)
                    if (rel.body.isNotBlank()) {
                        Markdown(content = rel.body)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onInstall, enabled = progress == null || progress.phase == InstallPhase.AVAILABLE || progress.phase == InstallPhase.FAILED) {
                Text(stringResource(R.string.update_action_install))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onSkip) { Text(stringResource(R.string.update_action_skip)) }
                OutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.update_action_later)) }
            }
        },
    )
}

@Composable
fun WhatsNewDialog(versionTag: String, changelogMarkdown: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.update_whats_new_title, versionTag)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Markdown(content = changelogMarkdown)
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(stringResource(R.string.update_action_ok)) }
        },
    )
}

@Composable
fun UpdateSettingsSection(
    channel: UpdateChannel,
    policy: AutoUpdatePolicy,
    wifiOnly: Boolean,
    onChannelChange: (UpdateChannel) -> Unit,
    onPolicyChange: (AutoUpdatePolicy) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.update_settings_channel), style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            UpdateChannel.entries.forEach { ch ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = ch == channel, onClick = { onChannelChange(ch) })
                    Text(ch.wire)
                }
            }
        }
        Text(stringResource(R.string.update_settings_mode), style = MaterialTheme.typography.titleSmall)
        AutoUpdatePolicy.entries.forEach { mode ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = mode == policy, onClick = { onPolicyChange(mode) })
                Text(mode.wire.replace('_', ' '))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.update_settings_wifi_only))
            Switch(checked = wifiOnly, onCheckedChange = onWifiOnlyChange)
        }
    }
}
