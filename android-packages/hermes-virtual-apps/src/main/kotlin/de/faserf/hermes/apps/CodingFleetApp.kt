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
import de.faserf.ecosystem.hermes.CodingFleetSnapshot
import kotlinx.coroutines.launch

/** Capability-gated (`paseo`) coding sessions, PR checks & prompt dispatch. */
@Composable
fun CodingFleetApp(env: HermesVirtualAppEnv, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf(env.client.peekPaseoSessions() ?: CodingFleetSnapshot()) }
    var selectedSessionId by remember { mutableStateOf(snapshot.sessions.firstOrNull()?.id ?: "new") }
    var promptDraft by remember { mutableStateOf("") }
    var fromCache by remember { mutableStateOf(snapshot.sessions.isNotEmpty()) }
    var isRefreshing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }

    val unlocked = HermesVirtualAppId.CODING_FLEET.evaluateCapability(env.capabilities) == CapabilityGateState.AVAILABLE

    LaunchedEffect(refreshTick, unlocked) {
        if (!unlocked) return@LaunchedEffect
        isRefreshing = true
        val res = env.client.getPaseoSessions()
        fromCache = res.fromCache
        snapshot = res.data
        if (snapshot.sessions.isNotEmpty() && selectedSessionId == "new") {
            selectedSessionId = snapshot.sessions.first().id
        }
        isRefreshing = false
    }

    VirtualAppScaffold(
        title = "Code Agents",
        subtitle = "Paseo sessions, open PRs & CI checks",
        env = env,
        modifier = modifier,
        isRefreshing = isRefreshing,
        onRefresh = { refreshTick++ },
    ) {
        if (!unlocked) {
            CapabilityLockedBanner(capability = "paseo", onRetry = { refreshTick++ })
            return@VirtualAppScaffold
        }
        if (isRefreshing && snapshot.sessions.isEmpty() && snapshot.pullRequests.isEmpty()) {
            VirtualAppSkeletonBody(isTv = env.isTv)
            return@VirtualAppScaffold
        }
        if (fromCache) {
            OfflineBanner("Offline cache — dispatched prompts will queue in the outbox.")
            Spacer(Modifier.height(8.dp))
        }
        AdaptiveCard(glassTier = env.glassTier) {
            Text("Dispatch Prompt (${if (selectedSessionId == "new") "New Session" else selectedSessionId})", color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = promptDraft,
                    onValueChange = { promptDraft = it },
                    placeholder = { Text(stringResource(R.string.hva_coding_task_hint)) },
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                )
                Button(
                    onClick = {
                        val clean = promptDraft.trim()
                        if (clean.isEmpty()) return@Button
                        promptDraft = ""
                        scope.launch {
                            val ok = env.client.dispatchPaseoPrompt(selectedSessionId, clean)
                            env.refreshOutboxCount()
                            feedback = if (ok) "Prompt dispatched to $selectedSessionId" else "Prompt queued offline"
                        }
                    },
                    enabled = promptDraft.isNotBlank(),
                    modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                ) { Text(stringResource(R.string.hva_dispatch)) }
            }
            if (feedback.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(feedback, color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelSmall)
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text("Worker Sessions (${snapshot.sessions.size})", color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            if (snapshot.sessions.isEmpty()) {
                item { EmptyStateCard("No active Paseo sessions", "Dispatch a prompt above to start a coding worker.") }
            } else {
                items(snapshot.sessions, key = { it.id }) { session ->
                    AdaptiveCard(glassTier = env.glassTier, onClick = { selectedSessionId = session.id }) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(session.title, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                                Text("${session.node}${if (session.repo.isNotBlank()) " · ${session.repo}" else ""}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            StatusBadge(session.status.uppercase(), healthColor(session.status))
                        }
                        if (session.lastOutput.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(session.lastOutput, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(4.dp))
                Text("Open PRs & Checks (${snapshot.pullRequests.size})", color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            if (snapshot.pullRequests.isEmpty()) {
                item { EmptyStateCard("No open PRs tracked", "Pull requests reported by workers appear here.") }
            } else {
                items(snapshot.pullRequests, key = { it.id }) { pr ->
                    AdaptiveCard(glassTier = env.glassTier, onClick = if (pr.url.isNotBlank()) ({ env.onOpenExternalUrl(pr.url, pr.title) }) else null) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pr.title, color = FaserfDarkColors.Text, fontWeight = FontWeight.Medium)
                                Text(pr.repo, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                            }
                            StatusBadge(pr.checkStatus.uppercase(), healthColor(pr.checkStatus))
                        }
                    }
                }
            }
        }
    }
}
