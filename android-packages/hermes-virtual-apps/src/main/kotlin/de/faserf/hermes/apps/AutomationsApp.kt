// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.ecosystem.hermes.HermesMiniAppId
import de.faserf.ecosystem.hermes.HermesRoutine
import de.faserf.ecosystem.hermes.HermesTimerItem
import kotlinx.coroutines.launch
import org.json.JSONObject

/** HA scenes, cross-device routines with expandable step cards, timers & offline queue execution. */
@Composable
fun AutomationsApp(env: HermesVirtualAppEnv, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    val routines = remember { mutableStateListOf<HermesRoutine>() }
    val timers = remember { mutableStateListOf<HermesTimerItem>() }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var fromCache by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }

    LaunchedEffect(refreshTick) {
        val res = env.client.getRoutines()
        fromCache = res.fromCache
        routines.clear()
        routines.addAll(res.data.first)
        timers.clear()
        timers.addAll(res.data.second)
    }

    VirtualAppScaffold(
        title = "Automations",
        subtitle = "Scenes, routines & timers across devices",
        env = env,
        modifier = modifier,
        onRefresh = { refreshTick++ },
    ) {
        if (fromCache) {
            OfflineBanner("Offline mode — routine runs queue safely into the outbox.")
            Spacer(Modifier.height(8.dp))
        }
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Routines (${routines.size})") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Timers (${timers.size})") })
        }
        if (feedback.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(feedback, color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(8.dp))
        if (tab == 0) {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (routines.isEmpty()) {
                    item { EmptyStateCard("No routines loaded", "Add HA scenes or routines in Hermes Hub, then refresh.") }
                } else {
                    items(routines, key = { it.id }) { routine ->
                        val isExpanded = expandedId == routine.id
                        AdaptiveCard(glassTier = env.glassTier, onClick = { expandedId = if (isExpanded) null else routine.id }) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(routine.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                                    Text("${routine.category} · ${routine.schedule} · ${routine.steps.size} steps", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                                }
                                StatusBadge(if (routine.enabled) "ON" else "PAUSED", if (routine.enabled) FaserfDarkColors.Ok else FaserfDarkColors.TextSubtle)
                            }
                            if (isExpanded && routine.steps.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                routine.steps.forEachIndexed { idx, step ->
                                    Text("${idx + 1}. ${step.label}${if (step.target.isNotBlank()) " → ${step.target}" else ""}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            val ok = env.client.runRoutine(routine.id)
                                            env.refreshOutboxCount()
                                            feedback = if (ok) "Triggered '${routine.name}'" else "Queued '${routine.name}' offline"
                                        }
                                    },
                                    modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                                ) { Text("Run") }
                                OutlinedButton(
                                    onClick = { expandedId = if (isExpanded) null else routine.id },
                                    modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                                ) { Text(if (isExpanded) "Hide Steps" else "Steps") }
                            }
                        }
                    }
                }
            }
        } else {
            AdaptiveChipRow(
                options = listOf("+ 5m", "+ 15m", "+ 30m"),
                selected = "",
                onSelect = { preset ->
                    val mins = preset.filter(Char::isDigit).toIntOrNull() ?: 5
                    val newTimer = HermesTimerItem("timer_${System.currentTimeMillis()}", "${mins}m Quick Timer", mins * 60, "running")
                    timers.add(0, newTimer)
                    env.client.enqueueMutation(
                        HermesMiniAppId.AUTOMATIONS,
                        JSONObject().put("action", "start_timer").put("minutes", mins).put("label", newTimer.label),
                    )
                    env.refreshOutboxCount()
                    feedback = "Scheduled ${mins}m timer"
                },
            )
            Spacer(Modifier.height(8.dp))
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (timers.isEmpty()) {
                    item { EmptyStateCard("No active timers", "Tap a quick preset above to start a timer.") }
                } else {
                    items(timers, key = { it.id }) { timer ->
                        val mins = timer.remainingSeconds / 60
                        val secs = timer.remainingSeconds % 60
                        AdaptiveCard(glassTier = env.glassTier) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(timer.label, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                                    Text(String.format("%02d:%02d remaining", mins, secs), color = FaserfDarkColors.Info, style = MaterialTheme.typography.titleMedium)
                                }
                                OutlinedButton(
                                    onClick = {
                                        timers.removeAll { it.id == timer.id }
                                        env.client.enqueueMutation(HermesMiniAppId.AUTOMATIONS, JSONObject().put("action", "cancel_timer").put("timer_id", timer.id))
                                        env.refreshOutboxCount()
                                        feedback = "Cancelled '${timer.label}'"
                                    },
                                    modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                                ) { Text("Cancel") }
                            }
                        }
                    }
                }
            }
        }
    }
}
