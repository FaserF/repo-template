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
import de.faserf.ecosystem.hermes.GameDiscoverItem
import kotlinx.coroutines.launch

/** Capability-gated (`gameseerr`) PC/Switch discovery cards, filters & 1-tap request. */
@Composable
fun GameSeerrApp(env: HermesVirtualAppEnv, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val platforms = listOf("All", "PC", "Switch")
    var selectedPlatform by remember { mutableStateOf("All") }
    var search by remember { mutableStateOf("") }
    val cached = remember { env.client.peekGames("all") }
    val games = remember { mutableStateListOf<GameDiscoverItem>().apply { cached?.let(::addAll) } }
    var fromCache by remember { mutableStateOf(cached != null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }

    val unlocked = HermesVirtualAppId.GAMESEERR.evaluateCapability(env.capabilities) == CapabilityGateState.AVAILABLE

    LaunchedEffect(selectedPlatform, refreshTick, unlocked) {
        if (!unlocked) return@LaunchedEffect
        isRefreshing = true
        val res = env.client.discoverGames(selectedPlatform.lowercase(), search.trim())
        fromCache = res.fromCache
        games.clear(); games.addAll(res.data)
        isRefreshing = false
    }

    VirtualAppScaffold(
        title = "GameSeerr",
        subtitle = "Discover & request PC / Switch releases",
        env = env,
        modifier = modifier,
        isRefreshing = isRefreshing,
        onRefresh = { refreshTick++ },
    ) {
        if (!unlocked) {
            CapabilityLockedBanner(capability = "gameseerr", onRetry = { refreshTick++ })
            return@VirtualAppScaffold
        }
        if (isRefreshing && games.isEmpty()) {
            VirtualAppSkeletonBody(isTv = env.isTv)
            return@VirtualAppScaffold
        }
        if (fromCache) {
            OfflineBanner("Offline cache — requests queue in the outbox until reconnected.")
            Spacer(Modifier.height(8.dp))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = search, onValueChange = { search = it }, placeholder = { Text(stringResource(R.string.hva_search_games_hint)) }, modifier = Modifier.weight(1f), singleLine = true)
            Button(onClick = { refreshTick++ }, modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp))) { Text(stringResource(R.string.hva_find)) }
        }
        Spacer(Modifier.height(8.dp))
        AdaptiveChipRow(platforms, selectedPlatform, onSelect = { selectedPlatform = it })
        if (feedback.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(feedback, color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (games.isEmpty()) {
                item { EmptyStateCard("No games found", "Search for a PC or Switch title and tap Find.") }
            } else {
                items(games, key = { it.id }) { game ->
                    AdaptiveCard(glassTier = env.glassTier) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(game.title, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                                val meta = listOfNotNull(
                                    game.platform.uppercase(),
                                    game.genre.takeIf(String::isNotBlank),
                                    game.releaseYear.takeIf { it > 0 }?.toString(),
                                    game.rating.takeIf { it > 0 }?.let { "★ $it" },
                                ).joinToString(" · ")
                                Text(meta, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            StatusBadge(game.status.uppercase(), healthColor(game.status))
                        }
                        if (game.status.equals("available", ignoreCase = true)) {
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    scope.launch {
                                        val ok = env.client.requestGame(game)
                                        env.refreshOutboxCount()
                                        val idx = games.indexOfFirst { it.id == game.id }
                                        if (idx >= 0) games[idx] = game.copy(status = "requested")
                                        feedback = if (ok) "Requested '${game.title}'" else "Request queued offline for '${game.title}'"
                                    }
                                },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) { Text(stringResource(R.string.hva_one_tap_request)) }
                        }
                    }
                }
            }
        }
    }
}
