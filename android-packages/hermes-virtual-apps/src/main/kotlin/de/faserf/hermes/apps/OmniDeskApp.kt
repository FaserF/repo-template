// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import de.faserf.hermes.apps.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.ecosystem.hermes.HermesMiniAppId
import de.faserf.ecosystem.hermes.OmniDeskState
import org.json.JSONObject

/** Capability-gated (`omnidesk`) 8000 Hz keyboard profile switcher, Desk Glow & GPU Ambilight controls. */
@Composable
fun OmniDeskApp(env: HermesVirtualAppEnv, modifier: Modifier = Modifier) {
    var state by remember { mutableStateOf(OmniDeskState()) }
    var feedback by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }

    val unlocked = HermesVirtualAppId.OMNIDESK.evaluateCapability(env.capabilities) == CapabilityGateState.AVAILABLE
    val profiles = listOf("FPS 0.1mm", "Gaming", "Typing", "Silent")
    val pollingRates = listOf("1000 Hz", "2000 Hz", "4000 Hz", "8000 Hz")
    val glowScenes = listOf("Focus", "Warm", "Cyber", "Night")
    val ambilightModes = listOf("Screen Sync", "Warm Static", "Breathing", "Off")

    fun pushState(next: OmniDeskState, reason: String) {
        state = next
        env.client.enqueueMutation(
            HermesMiniAppId.OMNIDESK,
            JSONObject()
                .put("keyboard_profile", next.keyboardProfile)
                .put("polling_rate_hz", next.pollingRateHz)
                .put("desk_glow_enabled", next.deskGlowEnabled)
                .put("desk_glow_brightness", next.deskGlowBrightness.toDouble())
                .put("desk_glow_scene", next.deskGlowScene)
                .put("ambilight_enabled", next.ambilightEnabled)
                .put("ambilight_mode", next.ambilightMode),
        )
        env.refreshOutboxCount()
        feedback = reason
    }

    VirtualAppScaffold(
        title = "OmniDesk",
        subtitle = "8000 Hz keyboard, Desk Glow & GPU Ambilight",
        env = env,
        modifier = modifier,
        onRefresh = { refreshTick++ },
    ) {
        if (!unlocked) {
            CapabilityLockedBanner(capability = "omnidesk", onRetry = { refreshTick++ })
            return@VirtualAppScaffold
        }
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                AdaptiveCard(glassTier = env.glassTier) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.hva_hall_effect_kbd), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                        StatusBadge("${state.pollingRateHz} Hz", FaserfDarkColors.Ok)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.hva_profile), color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(4.dp))
                    AdaptiveChipRow(profiles, state.keyboardProfile, onSelect = { p ->
                        val trigger = if (p.startsWith("FPS")) 0.1f else if (p == "Typing") 1.2f else 0.3f
                        pushState(state.copy(keyboardProfile = p, rapidTriggerMm = trigger), "Switched keyboard to $p (${trigger}mm)")
                    })
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.hva_polling_rate), color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(4.dp))
                    AdaptiveChipRow(pollingRates, "${state.pollingRateHz} Hz", onSelect = { label ->
                        val hz = label.filter(Char::isDigit).toIntOrNull() ?: 8000
                        pushState(state.copy(pollingRateHz = hz), "Polling rate set to $hz Hz")
                    })
                }
            }
            item {
                AdaptiveCard(glassTier = env.glassTier) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.hva_desk_glow), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                        Switch(
                            checked = state.deskGlowEnabled,
                            onCheckedChange = { enabled -> pushState(state.copy(deskGlowEnabled = enabled), "Desk Glow ${if (enabled) "enabled" else "muted"}") },
                            modifier = Modifier.faserfFocus(RoundedCornerShape(16.dp)),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("Brightness ${(state.deskGlowBrightness * 100).toInt()}%", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = state.deskGlowBrightness,
                        onValueChange = { state = state.copy(deskGlowBrightness = it) },
                        onValueChangeFinished = { pushState(state, "Desk Glow brightness ${(state.deskGlowBrightness * 100).toInt()}%") },
                        enabled = state.deskGlowEnabled,
                    )
                    AdaptiveChipRow(glowScenes, state.deskGlowScene, onSelect = { scene ->
                        pushState(state.copy(deskGlowScene = scene, deskGlowEnabled = true), "Desk Glow scene: $scene")
                    })
                }
            }
            item {
                AdaptiveCard(glassTier = env.glassTier) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.hva_gpu_ambilight), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                        Switch(
                            checked = state.ambilightEnabled,
                            onCheckedChange = { enabled -> pushState(state.copy(ambilightEnabled = enabled), "Ambilight ${if (enabled) "active" else "paused"}") },
                            modifier = Modifier.faserfFocus(RoundedCornerShape(16.dp)),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    AdaptiveChipRow(ambilightModes, state.ambilightMode, onSelect = { mode ->
                        pushState(state.copy(ambilightMode = mode, ambilightEnabled = mode != "Off"), "Ambilight mode: $mode")
                    })
                }
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(feedback.ifBlank { "Changes sync to OmniDesk via MQTT / Outbox." }, color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                    Button(
                        onClick = { pushState(state, "Synced OmniDesk profile & lighting") },
                        modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                    ) { Text(stringResource(R.string.hva_sync_now)) }
                }
            }
        }
    }
}
