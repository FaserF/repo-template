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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import de.faserf.ecosystem.hermes.HaAutomationEntity
import de.faserf.ecosystem.hermes.HermesMiniAppId
import de.faserf.ecosystem.hermes.haAutomationAction
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Tab 2: Launcher automations (Ambilight, Notification Mirror, Wallpaper/Seerr, OLED, Updaters). */
@Composable
fun AutomationsLauncherTab(
    env: HermesVirtualAppEnv,
    onFeedback: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val toggleStates = remember(env.launcherToggleBridge) {
        val loaded = env.launcherToggleBridge?.loadToggles().orEmpty()
        mutableStateMapOf(
            "ambilight" to (loaded["ambilight"] ?: true),
            "notif_mirror" to (loaded["notif_mirror"] ?: true),
            "seerr_wallpaper" to (loaded["seerr_wallpaper"] ?: true),
            "oled_dream" to (loaded["oled_dream"] ?: false),
            "apps_only_night" to (loaded["apps_only_night"] ?: false),
            "auto_update_launcher" to (loaded["auto_update_launcher"] ?: true),
            "auto_update_media" to (loaded["auto_update_media"] ?: true),
            "auto_update_remote" to (loaded["auto_update_remote"] ?: true),
            "auto_update_hermes" to (loaded["auto_update_hermes"] ?: true),
        )
    }

    val entries = listOf(
        Triple("ambilight", "Ambilight Zone Sync", "Sync TV/Desk edges with active playback"),
        Triple("notif_mirror", "Notification Mirror", "Softly forward selected phone alerts to TV"),
        Triple("seerr_wallpaper", "Seerr / Wallpaper Rotation", "Rotate curated backdrops when idle"),
        Triple("oled_dream", "DreamService / OLED Blackout", "True #000000 sleep guard on idle OLED"),
        Triple("apps_only_night", "Apps-Only / Night Mode", "Hide media shelves after quiet hours"),
        Triple("auto_update_launcher", "Auto-Updater: Launcher", "Check signed releases for Launcher"),
        Triple("auto_update_media", "Auto-Updater: Media Hub", "Keep Media Hub components updated"),
        Triple("auto_update_remote", "Auto-Updater: Remote Control", "Keep debloat catalog & APK fresh"),
        Triple("auto_update_hermes", "Auto-Updater: Hermes Hub", "Sync Hermes virtual apps bundle"),
    )

    LazyColumn(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(entries, key = { it.first }) { (key, title, summary) ->
            val enabled = toggleStates[key] ?: false
            AdaptiveCard(glassTier = env.glassTier) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                        Text(summary, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = { next ->
                            toggleStates[key] = next
                            env.launcherToggleBridge?.setToggle(key, next)
                            env.client.enqueueMutation(
                                HermesMiniAppId.AUTOMATIONS,
                                JSONObject().put("scope", "launcher").put("key", key).put("enabled", next),
                            )
                            env.refreshOutboxCount()
                            onFeedback("$title ${if (next) "enabled" else "paused"}")
                        },
                        modifier = Modifier.faserfFocus(RoundedCornerShape(16.dp)),
                    )
                }
            }
        }
    }
}

/** Tab 3: Live Home Assistant `automation.*` / `scene.*` / `script.*` browser & trigger console. */
@Composable
fun AutomationsHomeAssistantTab(
    env: HermesVirtualAppEnv,
    entities: List<HaAutomationEntity>,
    onUpdateEntity: (String, Boolean) -> Unit,
    onFeedback: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var domainFilter by remember { mutableStateOf("All") }
    val domains = listOf("All", "automation", "scene", "script")

    val filtered = remember(entities, query, domainFilter) {
        val q = query.trim().lowercase()
        entities.filter { item ->
            (domainFilter == "All" || item.domain.equals(domainFilter, ignoreCase = true)) &&
                (q.isEmpty() || item.name.lowercase().contains(q) || item.entityId.lowercase().contains(q))
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(R.string.hva_filter_ha_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        AdaptiveChipRow(domains, domainFilter, onSelect = { domainFilter = it })
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (filtered.isEmpty()) {
                item { EmptyStateCard("No HA automations matched", "Refresh online to load automation.*, scene.*, and script.* entities.") }
            } else {
                items(filtered, key = { it.entityId }) { entity ->
                    AdaptiveCard(glassTier = env.glassTier) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entity.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                                Text("${entity.entityId}${if (entity.lastTriggered.isNotBlank()) " · Last: ${entity.lastTriggered}" else ""}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            if (entity.activeOverride.isNotBlank()) {
                                StatusBadge(entity.activeOverride, FaserfDarkColors.Warn)
                            } else {
                                StatusBadge(entity.domain.uppercase(), FaserfDarkColors.Info)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            val ok = env.client.haAutomationAction(entity.entityId, "trigger")
                                            env.refreshOutboxCount()
                                            onFeedback(if (ok) "Triggered ${entity.entityId}" else "Queued trigger for ${entity.entityId}")
                                        }
                                    },
                                    modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                                ) { Text(stringResource(R.string.hva_trigger_now)) }
                                if (entity.domain == "automation") {
                                    OutlinedButton(
                                        onClick = {
                                            val next = !entity.enabled
                                            onUpdateEntity(entity.entityId, next)
                                            scope.launch {
                                                env.client.haAutomationAction(entity.entityId, "toggle", enabled = next)
                                                env.refreshOutboxCount()
                                                onFeedback("${entity.name} ${if (next) "enabled" else "disabled"}")
                                            }
                                        },
                                        modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                                    ) { Text(if (entity.enabled) "Disable" else "Enable") }
                                }
                            }
                            StatusBadge(if (entity.enabled) "ON" else "OFF", if (entity.enabled) FaserfDarkColors.Ok else FaserfDarkColors.TextSubtle)
                        }
                    }
                }
            }
        }
    }
}
