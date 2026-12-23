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
import de.faserf.ecosystem.hermes.ShopDraftItem
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale

/** Capability-gated (`shop_studio`) digital product drafts, status badges & publish queue. */
@Composable
fun ShopStudioApp(env: HermesVirtualAppEnv, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val filters = listOf("All", "Draft", "Queued", "Published")
    var selectedFilter by remember { mutableStateOf("All") }
    var newIdea by remember { mutableStateOf("") }
    val cached = remember { env.client.peekShopDrafts() }
    val drafts = remember { mutableStateListOf<ShopDraftItem>().apply { cached?.let(::addAll) } }
    var fromCache by remember { mutableStateOf(cached != null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }

    val unlocked = HermesVirtualAppId.SHOP_STUDIO.evaluateCapability(env.capabilities) == CapabilityGateState.AVAILABLE

    LaunchedEffect(refreshTick, unlocked) {
        if (!unlocked) return@LaunchedEffect
        isRefreshing = true
        val res = env.client.getShopDrafts()
        fromCache = res.fromCache
        drafts.clear(); drafts.addAll(res.data)
        isRefreshing = false
    }

    val visibleDrafts = remember(drafts.toList(), selectedFilter) {
        if (selectedFilter == "All") drafts.toList()
        else drafts.filter { it.status.equals(selectedFilter, ignoreCase = true) }
    }
    val queuedCount = drafts.count { it.status.equals("queued", ignoreCase = true) }

    VirtualAppScaffold(
        title = "Shop Studio",
        subtitle = "Digital product drafts & publish queue",
        env = env,
        modifier = modifier,
        isRefreshing = isRefreshing,
        onRefresh = { refreshTick++ },
    ) {
        if (!unlocked) {
            CapabilityLockedBanner(capability = "shop_studio", onRetry = { refreshTick++ })
            return@VirtualAppScaffold
        }
        if (isRefreshing && drafts.isEmpty()) {
            VirtualAppSkeletonBody(isTv = env.isTv)
            return@VirtualAppScaffold
        }
        if (fromCache) {
            OfflineBanner("Offline cache — publish actions queue safely into the outbox.")
            Spacer(Modifier.height(8.dp))
        }
        AdaptiveCard(glassTier = env.glassTier) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.hva_publish_queue), color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                StatusBadge("$queuedCount queued", if (queuedCount > 0) FaserfDarkColors.Warn else FaserfDarkColors.Ok)
            }
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = newIdea, onValueChange = { newIdea = it }, placeholder = { Text(stringResource(R.string.hva_gen_product_draft)) }, modifier = Modifier.weight(1f), singleLine = true)
                Button(
                    onClick = {
                        val clean = newIdea.trim()
                        if (clean.isEmpty()) return@Button
                        newIdea = ""
                        drafts.add(0, ShopDraftItem("draft_${System.currentTimeMillis()}", clean, "EN", 9.99, "draft", 85))
                        env.client.enqueueMutation(HermesMiniAppId.SHOP, JSONObject().put("action", "generate").put("topic", clean))
                        env.refreshOutboxCount()
                        feedback = "Draft idea '$clean' queued"
                    },
                    enabled = newIdea.isNotBlank(),
                    modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                ) { Text(stringResource(R.string.hva_draft)) }
            }
        }
        Spacer(Modifier.height(8.dp))
        AdaptiveChipRow(filters, selectedFilter, onSelect = { selectedFilter = it })
        if (feedback.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(feedback, color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (visibleDrafts.isEmpty()) {
                item { EmptyStateCard("No drafts in '$selectedFilter'", "Generate a product draft above or switch filter.") }
            } else {
                items(visibleDrafts, key = { it.id }) { draft ->
                    AdaptiveCard(glassTier = env.glassTier) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(draft.title, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                                Text(String.format(Locale.GERMANY, "%s · %.2f € · QA %d/100", draft.language, draft.priceEur, draft.qaScore), color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            StatusBadge(draft.status.uppercase(), healthColor(draft.status))
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        val ok = env.client.updateShopDraftStatus(draft.id, "publish")
                                        env.refreshOutboxCount()
                                        val idx = drafts.indexOfFirst { it.id == draft.id }
                                        if (idx >= 0) drafts[idx] = draft.copy(status = if (ok) "published" else "queued")
                                        feedback = if (ok) "Published '${draft.title}'" else "Queued '${draft.title}' for publish"
                                    }
                                },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) { Text(stringResource(R.string.hva_publish)) }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val ok = env.client.updateShopDraftStatus(draft.id, "reject")
                                        env.refreshOutboxCount()
                                        val idx = drafts.indexOfFirst { it.id == draft.id }
                                        if (idx >= 0) drafts[idx] = draft.copy(status = "rejected")
                                        feedback = if (ok) "Rejected '${draft.title}'" else "Reject queued offline"
                                    }
                                },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) { Text(stringResource(R.string.hva_reject)) }
                        }
                    }
                }
            }
        }
    }
}
