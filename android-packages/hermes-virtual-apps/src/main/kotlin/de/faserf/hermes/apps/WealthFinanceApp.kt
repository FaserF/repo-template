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
import de.faserf.ecosystem.hermes.FinanceSummary
import de.faserf.ecosystem.hermes.HermesMiniAppId
import de.faserf.ecosystem.hermes.TradingAlertItem
import de.faserf.ecosystem.hermes.getTradingAlerts
import de.faserf.ecosystem.hermes.ingestBelegOcr
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale

/** Net worth, asset allocation, X-Ray breakdown, Beleg-OCR ingest & trading alerts. */
@Composable
fun WealthFinanceApp(env: HermesVirtualAppEnv, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val cached = remember { env.client.peekFinanceSummary() }
    var summary by remember { mutableStateOf(cached ?: FinanceSummary()) }
    val tradingAlerts = remember { mutableStateListOf<TradingAlertItem>() }
    var ocrDocId by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") }
    var fromCache by remember { mutableStateOf(cached != null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }

    val categories = listOf("All", "ETFs", "Equities", "Cash", "Crypto")

    LaunchedEffect(refreshTick) {
        isRefreshing = true
        val res = env.client.getFinanceSummary()
        val alertsRes = env.client.getTradingAlerts()
        tradingAlerts.clear(); tradingAlerts.addAll(alertsRes.data)
        if (res.fromCache && res.data.accounts.isEmpty() && res.data.netWorthEur == 0.0) {
            val fallback = env.offlineFinanceFallback?.invoke()
            summary = fallback ?: res.data
        } else {
            summary = res.data
        }
        fromCache = res.fromCache
        isRefreshing = false
    }

    val visibleAllocations = remember(summary, filter) {
        if (filter == "All") summary.allocations
        else summary.allocations.filter { it.category.contains(filter, ignoreCase = true) }
    }

    VirtualAppScaffold(
        title = "Wealth & Finance",
        subtitle = "Portfolio net worth, X-Ray & cashflow",
        env = env,
        modifier = modifier,
        isRefreshing = isRefreshing,
        onRefresh = { refreshTick++ },
    ) {
        if (isRefreshing && summary.allocations.isEmpty() && summary.netWorthEur == 0.0) {
            VirtualAppSkeletonBody(isTv = env.isTv)
            return@VirtualAppScaffold
        }
        if (fromCache) {
            OfflineBanner("Offline cache — balances reflect your last synced snapshot.")
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                AdaptiveCard(glassTier = env.glassTier) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text(stringResource(R.string.hva_net_worth), color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelMedium)
                            Text(formatEur(summary.netWorthEur), color = FaserfDarkColors.Text, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        }
                        val positive = summary.monthlyDeltaPercent >= 0
                        StatusBadge(
                            String.format(Locale.US, "%+.1f%% / mo", summary.monthlyDeltaPercent),
                            if (positive) FaserfDarkColors.Ok else FaserfDarkColors.Err,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.hva_monthly_cashflow), color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                            Text(formatEur(summary.monthlyCashflowEur), color = FaserfDarkColors.Info, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.hva_savings_rate), color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                            Text(String.format(Locale.US, "%.1f%%", summary.savingsRatePercent), color = FaserfDarkColors.Ok, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                val resp = env.client.hub.postJson("/api/v1/finance/sync", JSONObject().put("action", "sync"))
                                if (resp == null) {
                                    env.client.enqueueMutation(HermesMiniAppId.FINANCE, JSONObject().put("action", "sync"))
                                    env.refreshOutboxCount()
                                    feedback = "FinTS/market sync queued offline"
                                } else {
                                    refreshTick++
                                    feedback = "Portfolio synced"
                                }
                            }
                        },
                        modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                    ) { Text(stringResource(R.string.hva_sync_balances)) }
                    if (feedback.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(feedback, color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            item {
                Text(stringResource(R.string.hva_xray_allocation), color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                AdaptiveChipRow(categories, filter, onSelect = { filter = it })
            }
            if (visibleAllocations.isEmpty()) {
                item { EmptyStateCard("No allocation slices", "Sync your connected accounts to view the X-Ray breakdown.") }
            } else {
                items(visibleAllocations, key = { it.category }) { slice ->
                    AdaptiveCard(glassTier = env.glassTier) {
                        MetricGaugeBar(
                            label = slice.category,
                            percent = slice.sharePercent.toInt(),
                            detail = formatEur(slice.valueEur),
                            color = FaserfDarkColors.Info,
                        )
                    }
                }
            }
            if (summary.accounts.isNotEmpty()) {
                item {
                    Text(stringResource(R.string.hva_connected_accounts), color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                items(summary.accounts, key = { it.id }) { acc ->
                    AdaptiveCard(glassTier = env.glassTier) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column {
                                Text(acc.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.Medium)
                                Text(acc.type.uppercase(), color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                            }
                            Text(formatEur(acc.balanceEur), color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            item {
                AdaptiveCard(glassTier = env.glassTier) {
                    Text(stringResource(R.string.hva_receipt_ocr_classifier), color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = ocrDocId, onValueChange = { ocrDocId = it }, placeholder = { Text(stringResource(R.string.hva_paperless_doc_id_hint)) }, modifier = Modifier.weight(1f), singleLine = true)
                        OutlinedButton(
                            onClick = {
                                val docId = ocrDocId.trim()
                                if (docId.isEmpty()) return@OutlinedButton
                                ocrDocId = ""
                                scope.launch {
                                    val res = env.client.ingestBelegOcr(docId)
                                    feedback = if (res != null) {
                                        "OCR ${res.docType.ifBlank { res.action }}: ${res.vendor} ${res.amountEur?.let { formatEur(it) }.orEmpty()} (${res.taxCategory})"
                                    } else {
                                        env.client.enqueueMutation(HermesMiniAppId.FINANCE, JSONObject().put("action", "ocr_ingest").put("document_id", docId))
                                        env.refreshOutboxCount()
                                        "Beleg-OCR queued offline for doc #$docId"
                                    }
                                }
                            },
                            enabled = ocrDocId.isNotBlank(),
                        ) { Text(stringResource(R.string.hva_classify)) }
                    }
                }
            }
            if (tradingAlerts.isNotEmpty()) {
                item {
                    Text(stringResource(R.string.hva_trading_sentinel_alerts), color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                items(tradingAlerts, key = { it.id }) { alert ->
                    AdaptiveCard(glassTier = env.glassTier) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${alert.symbol} · ${alert.signal.uppercase()}", color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                                Text(alert.message, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            StatusBadge(String.format(Locale.US, "%+.2f%%", alert.changePct), if (alert.changePct >= 0) FaserfDarkColors.Ok else FaserfDarkColors.Err)
                        }
                    }
                }
            }
        }
    }
}

private fun formatEur(amount: Double): String = String.format(Locale.GERMANY, "%,.2f €", amount)
