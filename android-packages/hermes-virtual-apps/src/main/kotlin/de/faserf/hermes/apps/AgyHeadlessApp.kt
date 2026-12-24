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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.ecosystem.hermes.AgyNodeQuota
import de.faserf.ecosystem.hermes.AgyOverview
import de.faserf.ecosystem.hermes.AgyTaskItem
import kotlinx.coroutines.launch

/** AGY Headless quota gauges (`gemini_weekly_rem`, `gemini_5h_rem`), active tasks & start/reply/cancel. */
@Composable
fun AgyHeadlessApp(env: HermesVirtualAppEnv, modifier: Modifier = Modifier) {
    // Delegate directly to the unified HA-backed Agents Control Center when provided by the host.
    val nativeContent = env.nativeAgentsContent
    if (nativeContent != null) {
        nativeContent()
        return
    }
    val openNative = env.openNativeAgentsCenter
    if (openNative != null) {
        LaunchedEffect(Unit) { openNative() }
        return
    }

    val scope = rememberCoroutineScope()
    var overview by remember { mutableStateOf(env.client.peekAgyOverview() ?: AgyOverview()) }
    var selectedNode by remember { mutableStateOf(overview.nodes.firstOrNull()?.node ?: "primary") }
    var taskPrompt by remember { mutableStateOf("") }
    var replyTargetId by remember { mutableStateOf<String?>(null) }
    var replyText by remember { mutableStateOf("") }
    var fromCache by remember { mutableStateOf(overview.nodes.isNotEmpty()) }
    var isRefreshing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }

    LaunchedEffect(refreshTick) {
        isRefreshing = true
        val res = env.client.getAgyOverview()
        fromCache = res.fromCache
        overview = res.data
        if (overview.nodes.isNotEmpty() && overview.nodes.none { it.node == selectedNode }) {
            selectedNode = overview.nodes.first().node
        }
        isRefreshing = false
    }

    val activeNodeQuota: AgyNodeQuota? = overview.nodes.firstOrNull { it.node == selectedNode }

    VirtualAppScaffold(
        title = "AGY Headless",
        subtitle = "Quota gauges & autonomous task control",
        env = env,
        modifier = modifier,
        isRefreshing = isRefreshing,
        onRefresh = { refreshTick++ },
    ) {
        if (isRefreshing && overview.nodes.isEmpty() && overview.tasks.isEmpty()) {
            VirtualAppSkeletonBody(isTv = env.isTv)
            return@VirtualAppScaffold
        }
        if (fromCache) {
            OfflineBanner("Offline cache — actions queue in the outbox until reconnected.")
            Spacer(Modifier.height(8.dp))
        }
        if (overview.nodes.isNotEmpty()) {
            AdaptiveChipRow(overview.nodes.map { it.node }, selectedNode, onSelect = { selectedNode = it })
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                AdaptiveCard(glassTier = env.glassTier) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("Node: ${activeNodeQuota?.node ?: selectedNode}", color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                            Text("Account: ${activeNodeQuota?.activeAccount?.ifBlank { "default" } ?: "—"} · CLI ${overview.cliVersion.ifBlank { "unknown" }}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        StatusBadge(
                            if (activeNodeQuota?.running == true) "RUNNING" else "IDLE",
                            if (activeNodeQuota?.running == true) FaserfDarkColors.Ok else FaserfDarkColors.Info,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    MetricGaugeBar(
                        label = "Gemini Weekly Remaining (gemini_weekly_rem)",
                        percent = activeNodeQuota?.geminiWeeklyRem ?: 0,
                        detail = activeNodeQuota?.geminiWeeklyReset?.let { if (it.isNotBlank()) "Resets: $it" else "" }.orEmpty(),
                        color = FaserfDarkColors.Ok,
                    )
                    Spacer(Modifier.height(10.dp))
                    MetricGaugeBar(
                        label = "Gemini 5h Remaining (gemini_5h_rem)",
                        percent = activeNodeQuota?.gemini5hRem ?: 0,
                        detail = activeNodeQuota?.gemini5hReset?.let { if (it.isNotBlank()) "Resets: $it" else "" }.orEmpty(),
                        color = FaserfDarkColors.Info,
                    )
                    if ((activeNodeQuota?.claudeWeeklyRem ?: 0) > 0 || (activeNodeQuota?.claude5hRem ?: 0) > 0) {
                        Spacer(Modifier.height(10.dp))
                        MetricGaugeBar("Claude Weekly Remaining", activeNodeQuota?.claudeWeeklyRem ?: 0, "", FaserfDarkColors.Warn)
                    }
                }
            }
            item {
                AdaptiveCard(glassTier = env.glassTier) {
                    Text(stringResource(R.string.hva_start_new_task), color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = taskPrompt,
                        onValueChange = { taskPrompt = it },
                        placeholder = { Text(stringResource(R.string.hva_describe_agy_task)) },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 3,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            val prompt = taskPrompt.trim()
                            if (prompt.isEmpty()) return@Button
                            taskPrompt = ""
                            scope.launch {
                                val ok = env.client.agyAction(selectedNode, "start", prompt)
                                env.refreshOutboxCount()
                                feedback = if (ok) "Started task on $selectedNode" else "Task queued offline for $selectedNode"
                                overview = overview.copy(tasks = listOf(AgyTaskItem("local_${System.currentTimeMillis()}", selectedNode, prompt, if (ok) "running" else "queued")) + overview.tasks)
                            }
                        },
                        enabled = taskPrompt.isNotBlank(),
                        modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                    ) { Text(stringResource(R.string.hva_start_task)) }
                }
            }
            if (feedback.isNotBlank()) {
                item { Text(feedback, color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelMedium) }
            }
            item {
                Text("Active Tasks (${overview.tasks.size})", color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            if (overview.tasks.isEmpty()) {
                item { EmptyStateCard("No active AGY tasks", "Start a task above to dispatch work to '$selectedNode'.") }
            } else {
                items(overview.tasks, key = { it.id }) { task ->
                    AdaptiveCard(glassTier = env.glassTier) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(task.title, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                                Text("Node: ${task.node}${if (task.summary.isNotBlank()) " · ${task.summary}" else ""}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            StatusBadge(task.status.uppercase(), healthColor(task.status))
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { replyTargetId = if (replyTargetId == task.id) null else task.id },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) { Text(stringResource(R.string.hva_reply)) }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val ok = env.client.agyAction(task.node, "cancel", task.id)
                                        env.refreshOutboxCount()
                                        overview = overview.copy(tasks = overview.tasks.map { if (it.id == task.id) it.copy(status = "cancelled") else it })
                                        feedback = if (ok) "Cancelled ${task.id}" else "Cancel queued offline"
                                    }
                                },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) { Text(stringResource(R.string.hva_cancel)) }
                        }
                        if (replyTargetId == task.id) {
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = replyText,
                                    onValueChange = { replyText = it },
                                    placeholder = { Text(stringResource(R.string.hva_send_reply_hint)) },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                )
                                Button(
                                    onClick = {
                                        val clean = replyText.trim()
                                        if (clean.isEmpty()) return@Button
                                        replyText = ""
                                        replyTargetId = null
                                        scope.launch {
                                            val ok = env.client.agyAction(task.node, "reply", clean)
                                            env.refreshOutboxCount()
                                            feedback = if (ok) "Reply sent to ${task.id}" else "Reply queued offline"
                                        }
                                    },
                                    modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                                ) { Text(stringResource(R.string.hva_send)) }
                            }
                        }
                    }
                }
            }
        }
    }
}
