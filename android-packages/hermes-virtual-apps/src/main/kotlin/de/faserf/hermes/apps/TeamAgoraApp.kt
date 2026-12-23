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
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.ecosystem.hermes.AgoraKanbanTask
import de.faserf.ecosystem.hermes.AgoraSpecialist
import de.faserf.ecosystem.hermes.AgoraThread
import de.faserf.ecosystem.hermes.HermesMiniAppId
import org.json.JSONObject

/** Specialist roster, multi-agent Council threads & Kanban columns. */
@Composable
fun TeamAgoraApp(env: HermesVirtualAppEnv, modifier: Modifier = Modifier) {
    var tab by remember { mutableIntStateOf(0) }
    val cached = remember { env.client.peekAgoraThreads() }
    val specialists = remember { mutableStateListOf<AgoraSpecialist>().apply { cached?.specialists?.let(::addAll) } }
    val threads = remember { mutableStateListOf<AgoraThread>().apply { cached?.threads?.let(::addAll) } }
    val tasks = remember { mutableStateListOf<AgoraKanbanTask>().apply { cached?.tasks?.let(::addAll) } }
    var fromCache by remember { mutableStateOf(cached != null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }

    LaunchedEffect(refreshTick) {
        isRefreshing = true
        val res = env.client.getAgoraThreads()
        fromCache = res.fromCache
        specialists.clear(); specialists.addAll(res.data.specialists)
        threads.clear(); threads.addAll(res.data.threads)
        tasks.clear(); tasks.addAll(res.data.tasks)
        isRefreshing = false
    }

    VirtualAppScaffold(
        title = "Team Agora",
        subtitle = "Specialists, Council debates & Kanban board",
        env = env,
        modifier = modifier,
        isRefreshing = isRefreshing,
        onRefresh = { refreshTick++ },
    ) {
        if (isRefreshing && threads.isEmpty() && specialists.isEmpty() && tasks.isEmpty()) {
            VirtualAppSkeletonBody(isTv = env.isTv)
            return@VirtualAppScaffold
        }
        if (fromCache) {
            OfflineBanner("Offline cache — Council triggers & Kanban moves queue locally.")
            Spacer(Modifier.height(8.dp))
        }
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.hva_council)) })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.hva_team)) })
            Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text(stringResource(R.string.hva_kanban)) })
        }
        if (feedback.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(feedback, color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(8.dp))
        when (tab) {
            0 -> LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (threads.isEmpty()) {
                    item { EmptyStateCard("No Council threads", "Active multi-agent projects and motions appear here.") }
                } else {
                    items(threads, key = { it.id }) { thread ->
                        AdaptiveCard(glassTier = env.glassTier) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(thread.title, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                StatusBadge(thread.status.uppercase(), healthColor(thread.status))
                            }
                            if (thread.topic.isNotBlank()) Text(thread.topic, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            if (thread.participants.isNotEmpty()) Text("Members: ${thread.participants.joinToString(", ")}", color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelSmall)
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    env.client.enqueueMutation(HermesMiniAppId.AGORA, JSONObject().put("thread_id", thread.id).put("action", "trigger_cycle"))
                                    env.refreshOutboxCount()
                                    feedback = "Triggered Council cycle for '${thread.title}'"
                                },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) { Text(stringResource(R.string.hva_trigger_cycle)) }
                        }
                    }
                }
            }
            1 -> LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (specialists.isEmpty()) {
                    item { EmptyStateCard("No specialists reported", "Connect to Hermes Hub to view the active roster.") }
                } else {
                    items(specialists, key = { it.id }) { agent ->
                        AdaptiveCard(glassTier = env.glassTier) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column {
                                    Text(agent.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                                    Text(agent.role.ifBlank { "Specialist" }, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                                }
                                StatusBadge(agent.status.uppercase(), healthColor(agent.status))
                            }
                        }
                    }
                }
            }
            else -> {
                val columns = listOf("todo" to "To Do", "in_progress" to "In Progress", "done" to "Done")
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    columns.forEach { (colKey, colTitle) ->
                        val colTasks = tasks.filter { it.column.lowercase() == colKey }
                        item(key = "header_$colKey") {
                            Text("$colTitle (${colTasks.size})", color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        }
                        if (colTasks.isEmpty()) {
                            item(key = "empty_$colKey") { EmptyStateCard("Empty column", "No tasks in $colTitle.") }
                        } else {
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
                                                val idx = tasks.indexOfFirst { it.id == task.id }
                                                if (idx >= 0) tasks[idx] = task.copy(column = nextCol)
                                                env.client.enqueueMutation(HermesMiniAppId.AGORA, JSONObject().put("task_id", task.id).put("column", nextCol))
                                                env.refreshOutboxCount()
                                                feedback = "Moved '${task.title}' → $nextCol"
                                            },
                                            modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                                        ) { Text(stringResource(R.string.hva_advance)) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
