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
import de.faserf.ecosystem.hermes.FleetServiceHealth
import de.faserf.ecosystem.hermes.HermesFleetStatus
import de.faserf.ecosystem.hermes.HermesMiniAppId
import de.faserf.ecosystem.hermes.cronJobAction
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Live fleet health cards (Komodo, MCPHub, OmniRoute, HA, Media Hub), cron schedules & outbox flush. */
@Composable
fun FleetMonitorApp(env: HermesVirtualAppEnv, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(env.client.peekFleetStatus() ?: HermesFleetStatus()) }
    var fromCache by remember { mutableStateOf(status.services.isNotEmpty()) }
    var isRefreshing by remember { mutableStateOf(false) }
    var selectedGroup by remember { mutableStateOf("All") }
    var feedback by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }

    val groups = listOf("All", "Komodo", "MCPHub", "OmniRoute", "HA", "Media")

    LaunchedEffect(refreshTick) {
        isRefreshing = true
        val res = env.client.getFleetStatus()
        fromCache = res.fromCache
        status = if (res.data.services.isNotEmpty()) {
            res.data
        } else {
            val fallbackServices = env.offlineHealthFallback?.invoke().orEmpty()
            if (fallbackServices.isNotEmpty()) {
                HermesFleetStatus(
                    services = fallbackServices,
                    containersRunning = fallbackServices.count { it.status.equals("healthy", ignoreCase = true) || it.status.equals("ok", ignoreCase = true) },
                    containersTotal = fallbackServices.size,
                )
            } else {
                defaultFleetPreview()
            }
        }
        isRefreshing = false
    }

    val filteredServices = remember(status, selectedGroup) {
        if (selectedGroup == "All") status.services
        else status.services.filter { it.group.contains(selectedGroup, ignoreCase = true) || it.name.contains(selectedGroup, ignoreCase = true) }
    }

    VirtualAppScaffold(
        title = "Monitor",
        subtitle = "Komodo, MCPHub, OmniRoute, HA & Media Hub",
        env = env,
        modifier = modifier,
        isRefreshing = isRefreshing,
        onRefresh = { refreshTick++ },
    ) {
        if (isRefreshing && status.services.isEmpty()) {
            VirtualAppSkeletonBody(isTv = env.isTv)
            return@VirtualAppScaffold
        }
        if (fromCache) {
            OfflineBanner("Showing cached or snapshot fleet state — pull refresh to probe live.")
            Spacer(Modifier.height(8.dp))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AdaptiveCard(modifier = Modifier.weight(1f), glassTier = env.glassTier) {
                Text(stringResource(R.string.hva_containers), color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                Text("${status.containersRunning} / ${status.containersTotal}", color = FaserfDarkColors.Ok, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            AdaptiveCard(modifier = Modifier.weight(1f), glassTier = env.glassTier) {
                Text(stringResource(R.string.hva_outbox_queue), color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                Text("${env.pendingOutboxCount}", color = if (env.pendingOutboxCount > 0) FaserfDarkColors.Warn else FaserfDarkColors.Text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(8.dp))
        AdaptiveCard(glassTier = env.glassTier) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.hva_offline_outbox), color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (env.canLiveSync()) "Foreground sync allowed" else "Paused by energy policy (0% idle drain)",
                        color = FaserfDarkColors.TextMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Button(
                    onClick = {
                        scope.launch {
                            val flushed = env.client.flushOutboxIfAllowed(env.isForeground, env.isScreenOn, env.powerSave)
                            env.refreshOutboxCount()
                            feedback = if (flushed > 0) "Flushed $flushed queued command(s)" else "Nothing flushed (empty or offline)"
                        }
                    },
                    modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                ) { Text(stringResource(R.string.hva_flush_outbox)) }
            }
        }
        if (feedback.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(feedback, color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(8.dp))
        AdaptiveChipRow(groups, selectedGroup, onSelect = { selectedGroup = it })
        Spacer(Modifier.height(8.dp))
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filteredServices, key = { it.id }) { svc ->
                AdaptiveCard(glassTier = env.glassTier) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(svc.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                            Text("${svc.group}${svc.latencyMs?.let { " · ${it}ms" }.orEmpty()}${if (svc.detail.isNotBlank()) " · ${svc.detail}" else ""}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        StatusBadge(svc.status.uppercase(), healthColor(svc.status))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val resp = env.client.hub.postJson("/api/v1/fleet/services/${svc.id}/restart", JSONObject().put("service", svc.id))
                                    if (resp == null) {
                                        env.client.enqueueMutation(HermesMiniAppId.MONITOR, JSONObject().put("service", svc.id).put("action", "restart"))
                                        env.refreshOutboxCount()
                                        feedback = "Restart queued for ${svc.name}"
                                    } else {
                                        feedback = "Restart triggered for ${svc.name}"
                                    }
                                }
                            },
                            modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                        ) { Text(stringResource(R.string.hva_restart)) }
                    }
                }
            }
            if (status.crons.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.hva_cron_schedules), color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                items(status.crons, key = { it.id }) { cron ->
                    AdaptiveCard(glassTier = env.glassTier) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(cron.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.Medium)
                                Text("${cron.schedule} · Next: ${cron.nextRun.ifBlank { "scheduled" }}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            StatusBadge(cron.lastStatus.uppercase(), healthColor(cron.lastStatus))
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val ok = env.client.cronJobAction(cron.id, "run")
                                        env.refreshOutboxCount()
                                        feedback = if (ok) "Triggered cron '${cron.name}'" else "Queued cron run for '${cron.name}'"
                                    }
                                },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) { Text(stringResource(R.string.hva_run_now)) }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val ok = env.client.cronJobAction(cron.id, "pause")
                                        env.refreshOutboxCount()
                                        feedback = if (ok) "Toggled pause for '${cron.name}'" else "Queued pause for '${cron.name}'"
                                    }
                                },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) { Text(stringResource(R.string.hva_pause)) }
                        }
                    }
                }
            }
        }
    }
}

private fun defaultFleetPreview(): HermesFleetStatus = HermesFleetStatus(
    services = listOf(
        FleetServiceHealth("komodo", "Komodo Stacks", "Komodo", "unknown", detail = "Tap refresh to connect"),
        FleetServiceHealth("mcphub", "MCPHub Gateway", "MCPHub", "unknown", detail = "Tool broker"),
        FleetServiceHealth("omniroute", "OmniRoute LLM", "OmniRoute", "unknown", detail = "Model router"),
        FleetServiceHealth("ha", "Home Assistant", "HA", "unknown", detail = "Scenes & devices"),
        FleetServiceHealth("media_hub", "Media Hub", "Media", "unknown", detail = "Streaming & requests"),
    ),
    containersRunning = 0,
    containersTotal = 5,
)
