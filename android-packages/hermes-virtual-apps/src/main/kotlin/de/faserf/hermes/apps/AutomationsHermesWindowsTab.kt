// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import de.faserf.hermes.apps.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.ecosystem.hermes.AutomationFlow
import de.faserf.ecosystem.hermes.HermesCronJobItem
import de.faserf.ecosystem.hermes.WindowsAutomationsSnapshot
import de.faserf.ecosystem.hermes.cronJobAction
import de.faserf.ecosystem.hermes.runAutomationFlow
import de.faserf.ecosystem.hermes.windowsAutomationAction
import kotlinx.coroutines.launch

/** Tab 4: Hermes Cron/Watchdogs, Hub Hybrid Node-Graph Flows, and paired Windows/OmniDesk rules. */
@Composable
fun AutomationsHermesWindowsTab(
    env: HermesVirtualAppEnv,
    cronJobs: List<HermesCronJobItem>,
    flows: List<AutomationFlow>,
    windows: WindowsAutomationsSnapshot,
    onToggleCronPaused: (String, Boolean) -> Unit,
    onToggleWindowsRule: (String, Boolean) -> Unit,
    onFeedback: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()

    LazyColumn(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            AdaptiveCard(glassTier = env.glassTier) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.hva_paired_windows), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                        Text(
                            if (windows.telegramApprovalRequired) "Telegram session gate ACTIVE for destructive/privacy actions"
                            else "Session approved",
                            color = FaserfDarkColors.TextMuted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    StatusBadge(
                        if (windows.hostOnline) "ONLINE" else "STANDBY",
                        if (windows.hostOnline) FaserfDarkColors.Ok else FaserfDarkColors.Warn,
                    )
                }
                if (windows.permissions.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    windows.permissions.forEach { perm ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(perm.label, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            StatusBadge(if (perm.granted) "OK" else "ACTION", if (perm.granted) FaserfDarkColors.Ok else FaserfDarkColors.Warn)
                        }
                    }
                }
            }
        }
        items(windows.rules, key = { "win_${it.id}" }) { rule ->
            AdaptiveCard(glassTier = env.glassTier) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(rule.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                        Text("Windows · ${rule.trigger.ifBlank { "event" }}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    StatusBadge(if (rule.enabled) "ON" else "OFF", if (rule.enabled) FaserfDarkColors.Ok else FaserfDarkColors.TextSubtle)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            scope.launch {
                                val ok = env.client.windowsAutomationAction(rule.id, "run")
                                env.refreshOutboxCount()
                                onFeedback(if (ok) "Ran Windows rule '${rule.name}'" else "Queued '${rule.name}' offline")
                            }
                        },
                        modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                    ) { Text(stringResource(R.string.hva_run)) }
                    OutlinedButton(
                        onClick = {
                            val next = !rule.enabled
                            onToggleWindowsRule(rule.id, next)
                            scope.launch {
                                env.client.windowsAutomationAction(rule.id, "toggle", enabled = next)
                                env.refreshOutboxCount()
                                onFeedback("Windows rule '${rule.name}' ${if (next) "enabled" else "paused"}")
                            }
                        },
                        modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                    ) { Text(if (rule.enabled) "Pause" else "Enable") }
                }
            }
        }
        item {
            Text("Hermes Cron & Watchdogs (${cronJobs.size})", color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        if (cronJobs.isEmpty()) {
            item { EmptyStateCard("No cron jobs loaded", "Refresh online to manage Hermes cron schedules & watchdogs.") }
        } else {
            items(cronJobs, key = { "cron_${it.id}" }) { job ->
                AdaptiveCard(glassTier = env.glassTier) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(job.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                            Text("${job.schedule}${if (job.nextRun.isNotBlank()) " · Next: ${job.nextRun}" else ""}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        StatusBadge(if (job.paused) "PAUSED" else job.lastStatus.uppercase(), if (job.paused) FaserfDarkColors.Warn else healthColor(job.lastStatus))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    val ok = env.client.cronJobAction(job.id, "run")
                                    env.refreshOutboxCount()
                                    onFeedback(if (ok) "Triggered '${job.name}'" else "Queued '${job.name}' offline")
                                }
                            },
                            modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                        ) { Text(stringResource(R.string.hva_run)) }
                        OutlinedButton(
                            onClick = {
                                val nextPaused = !job.paused
                                onToggleCronPaused(job.id, nextPaused)
                                scope.launch {
                                    env.client.cronJobAction(job.id, if (nextPaused) "pause" else "resume")
                                    env.refreshOutboxCount()
                                    onFeedback("${job.name} ${if (nextPaused) "paused" else "resumed"}")
                                }
                            },
                            modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                        ) { Text(if (job.paused) "Resume" else "Pause") }
                    }
                }
            }
        }
        item {
            Text("Hub Hybrid Node-Graph Flows (${flows.size})", color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        if (flows.isEmpty()) {
            item { EmptyStateCard("No Hub flows loaded", "Import Automation XML or sync Hub flows to execute here.") }
        } else {
            items(flows, key = { "flow_${it.id}" }) { flow ->
                AdaptiveCard(glassTier = env.glassTier) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(flow.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                            Text("${flow.trigger} · ${flow.nodeCount} nodes", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    val ok = env.client.runAutomationFlow(flow.id)
                                    env.refreshOutboxCount()
                                    onFeedback(if (ok) "Ran flow '${flow.name}'" else "Queued flow '${flow.name}' offline")
                                }
                            },
                            modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                        ) { Text(stringResource(R.string.hva_run)) }
                    }
                }
            }
        }
    }
}
