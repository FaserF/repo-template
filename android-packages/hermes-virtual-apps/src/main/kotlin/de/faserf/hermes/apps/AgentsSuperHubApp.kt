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
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.ecosystem.hermes.AgoraKanbanTask
import de.faserf.ecosystem.hermes.AgoraThread
import de.faserf.ecosystem.hermes.AgyOverview
import de.faserf.ecosystem.hermes.UnifiedCodingSession
import de.faserf.ecosystem.hermes.cancelCodingSession
import de.faserf.ecosystem.hermes.dispatchCodingTask
import de.faserf.ecosystem.hermes.getUnifiedCodingSessions
import de.faserf.ecosystem.hermes.triggerAgoraCycle
import de.faserf.ecosystem.hermes.updateAgoraKanbanTask
import kotlinx.coroutines.launch

/**
 * Unified 4-tab Agents Super-Hub consolidating:
 * 0) Fleet & Quotas (Antigravity + AVF)
 * 1) Coding (Paseo & Jules unified dispatch, live status, cancel, PR/CI)
 * 2) Agora & Kanban (multi-agent Council debates & interactive 3-column board)
 * 3) Zero-G (embedded companion surface / native agents slot)
 */
@Composable
fun AgentsSuperHubApp(
    env: HermesVirtualAppEnv,
    modifier: Modifier = Modifier,
    initialTab: Int = 0,
) {
    val scope = rememberCoroutineScope()
    val tabs = listOf("Fleet & Quotas", "Coding", "Agora & Kanban", "Zero-G")
    var tab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, tabs.lastIndex)) }
    var agy by remember { mutableStateOf(env.client.peekAgyOverview() ?: AgyOverview()) }
    val codingSessions = remember { mutableStateListOf<UnifiedCodingSession>() }
    val agoraThreads = remember { mutableStateListOf<AgoraThread>() }
    val kanbanTasks = remember { mutableStateListOf<AgoraKanbanTask>() }
    var codingPrompt by remember { mutableStateOf("") }
    var codingRepo by remember { mutableStateOf("") }
    var agoraTopic by remember { mutableStateOf("") }
    var fromCache by remember { mutableStateOf(false) }
    var isRefreshing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var refreshTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshTick) {
        isRefreshing = true
        val agyRes = env.client.getAgyOverview()
        val codingRes = env.client.getUnifiedCodingSessions()
        val agoraRes = env.client.getAgoraThreads()
        agy = agyRes.data
        codingSessions.clear(); codingSessions.addAll(codingRes.data)
        agoraThreads.clear(); agoraThreads.addAll(agoraRes.data.threads)
        kanbanTasks.clear(); kanbanTasks.addAll(agoraRes.data.tasks)
        fromCache = agyRes.fromCache && codingRes.fromCache && agoraRes.fromCache
        isRefreshing = false
    }

    VirtualAppScaffold(
        title = "Agents",
        subtitle = "Fleet, Coding (Paseo & Jules), Agora & Zero-G",
        env = env,
        modifier = modifier,
        isRefreshing = isRefreshing,
        onRefresh = { refreshTick++ },
    ) {
        if (fromCache || !env.isOnline) {
            OfflineBanner("Offline cache — dispatches and Kanban moves queue safely.")
            Spacer(Modifier.height(6.dp))
        }
        ScrollableTabRow(
            selectedTabIndex = tab,
            edgePadding = 8.dp,
            containerColor = Color(0xFF0E131B),
            contentColor = Color.White,
        ) {
            tabs.forEachIndexed { idx, label ->
                Tab(
                    selected = tab == idx,
                    onClick = { tab = idx },
                    text = { Text(label, maxLines = 1, softWrap = false) },
                )
            }
        }
        if (feedback.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(feedback, color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(8.dp))
        when (tab) {
            0 -> LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    AdaptiveCard(glassTier = env.glassTier) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("CLI ${agy.cliVersion.ifBlank { "ready" }}", color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                            StatusBadge("${agy.nodes.size} nodes", FaserfDarkColors.Info)
                        }
                    }
                }
                if (agy.nodes.isEmpty()) {
                    item { EmptyStateCard("No fleet nodes reported", "Connect to Hermes Hub or pull refresh.") }
                } else {
                    items(agy.nodes, key = { it.node }) { node ->
                        AdaptiveCard(glassTier = env.glassTier) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(node.node, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                                    Text(node.activeAccount.ifBlank { "default" }, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                                }
                                StatusBadge(if (node.running) "RUNNING" else "IDLE", if (node.running) FaserfDarkColors.Ok else FaserfDarkColors.TextMuted)
                            }
                            Spacer(Modifier.height(6.dp))
                            MetricGaugeBar("Weekly Quota", node.geminiWeeklyRem, "${node.geminiWeeklyRem}%", FaserfDarkColors.Ok)
                            Spacer(Modifier.height(4.dp))
                            MetricGaugeBar("5h Window", node.gemini5hRem, "${node.gemini5hRem}%", FaserfDarkColors.Info)
                        }
                    }
                }
            }
            1 -> LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    AdaptiveCard(glassTier = env.glassTier) {
                        Text(stringResource(R.string.hva_dispatch_coding_task), color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(value = codingRepo, onValueChange = { codingRepo = it }, placeholder = { Text(stringResource(R.string.hva_repo_optional)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = codingPrompt, onValueChange = { codingPrompt = it }, placeholder = { Text(stringResource(R.string.hva_describe_task_hint)) }, modifier = Modifier.weight(1f), maxLines = 2)
                            Button(
                                onClick = {
                                    val prompt = codingPrompt.trim()
                                    if (prompt.isEmpty()) return@Button
                                    codingPrompt = ""
                                    scope.launch {
                                        val ok = env.client.dispatchCodingTask(prompt = prompt, repo = codingRepo.trim())
                                        env.refreshOutboxCount()
                                        feedback = if (ok) "Coding task dispatched" else "Coding task queued offline"
                                        refreshTick++
                                    }
                                },
                                enabled = codingPrompt.isNotBlank(),
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) { Text(stringResource(R.string.hva_dispatch)) }
                        }
                    }
                }
                if (codingSessions.isEmpty()) {
                    item { EmptyStateCard("No coding sessions", "Paseo and Jules sessions appear here.") }
                } else {
                    items(codingSessions, key = { it.id }) { session ->
                        AdaptiveCard(glassTier = env.glassTier) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(session.title, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                                    Text("${session.provider.uppercase()} · ${session.repo.ifBlank { session.node }} · ${session.branch}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                                }
                                StatusBadge(session.status.uppercase(), healthColor(session.status))
                            }
                            if (session.lastOutput.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(session.lastOutput, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (session.prUrl.isNotBlank()) {
                                    OutlinedButton(onClick = { env.onOpenExternalUrl(session.prUrl, session.title) }) { Text(stringResource(R.string.hva_pr_ci)) }
                                }
                                if (session.status.lowercase() !in setOf("done", "cancelled", "failed")) {
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                val ok = env.client.cancelCodingSession(session.id)
                                                env.refreshOutboxCount()
                                                feedback = if (ok) "Cancelled ${session.id}" else "Cancel queued for ${session.id}"
                                            }
                                        },
                                    ) { Text(stringResource(R.string.hva_cancel)) }
                                }
                            }
                        }
                    }
                }
            }
            2 -> LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    AdaptiveCard(glassTier = env.glassTier) {
                        Text(stringResource(R.string.hva_start_council_cycle), color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = agoraTopic, onValueChange = { agoraTopic = it }, placeholder = { Text(stringResource(R.string.hva_council_topic_hint)) }, modifier = Modifier.weight(1f), singleLine = true)
                            Button(
                                onClick = {
                                    val t = agoraTopic.trim()
                                    if (t.isEmpty()) return@Button
                                    agoraTopic = ""
                                    scope.launch {
                                        val ok = env.client.triggerAgoraCycle(t)
                                        env.refreshOutboxCount()
                                        feedback = if (ok) "Started Council cycle '$t'" else "Council cycle queued"
                                    }
                                },
                                enabled = agoraTopic.isNotBlank(),
                            ) { Text(stringResource(R.string.hva_start)) }
                        }
                    }
                }
                val columns = listOf("todo" to "To Do", "in_progress" to "In Progress", "done" to "Done")
                columns.forEach { (colKey, colTitle) ->
                    val colTasks = kanbanTasks.filter { it.column.lowercase() == colKey }
                    item(key = "col_$colKey") {
                        Text("$colTitle (${colTasks.size})", color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    items(colTasks, key = { it.id }) { task ->
                        val nextCol = when (colKey) {
                            "todo" -> "in_progress"
                            "in_progress" -> "done"
                            else -> "todo"
                        }
                        AdaptiveCard(glassTier = env.glassTier) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(task.title, color = FaserfDarkColors.Text, fontWeight = FontWeight.Medium)
                                    if (task.assignee.isNotBlank()) Text("Owner: ${task.assignee}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                                }
                                OutlinedButton(
                                    onClick = {
                                        val idx = kanbanTasks.indexOfFirst { it.id == task.id }
                                        if (idx >= 0) kanbanTasks[idx] = task.copy(column = nextCol)
                                        scope.launch {
                                            val ok = env.client.updateAgoraKanbanTask(task.id, nextCol)
                                            env.refreshOutboxCount()
                                            feedback = if (ok) "Moved '${task.title}' to $nextCol" else "Queued move for '${task.title}'"
                                        }
                                    },
                                ) { Text(stringResource(R.string.hva_move)) }
                            }
                        }
                    }
                }
            }
            else -> {
                val slot = env.nativeAgentsContent
                if (slot != null) {
                    slot()
                } else {
                    AgyHeadlessApp(env = env, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
