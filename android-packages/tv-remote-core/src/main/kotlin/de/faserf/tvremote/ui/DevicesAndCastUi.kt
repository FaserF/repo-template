// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import de.faserf.tvremote.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.tvremote.devices.TvBrandSetupGuide
import de.faserf.tvremote.transport.AdbDirectTransport
import de.faserf.tvremote.transport.DiscoveredTvEndpoint

@Composable
internal fun DevicesAndCastTabUi(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
    isTv: Boolean,
) {
    var pairHost by remember { mutableStateOf("") }
    var pairPort by remember { mutableStateOf("") }
    var pairCode by remember { mutableStateOf("") }

    LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            GlassSurface(tier = tier, shape = RoundedCornerShape(16.dp), fill = FaserfDarkColors.Surface) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = callbacks.onRescan, modifier = Modifier.weight(1f)) {
                        Text(if (state.isScanning) "Scanning..." else "Rescan LAN")
                    }
                    if (isTv) {
                        OutlinedButton(
                            onClick = {
                                callbacks.onConnectEndpoint(
                                    DiscoveredTvEndpoint("This TV", AdbDirectTransport.LOOPBACK_HOST, adbPort = 5555, isLoopback = true),
                                )
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.tvr_this_tv)) }
                    }
                }
            }
        }

        if (state.isScanning && state.discoveredEndpoints.isEmpty()) {
            item {
                de.faserf.designsystem.glass.SkeletonListRows(count = 3, rowHeight = 58.dp)
            }
        }
        if (state.discoveredEndpoints.isNotEmpty()) {
            item { Text(stringResource(R.string.tvr_discovered_lan), color = FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            items(state.discoveredEndpoints, key = { "${it.host}:${it.adbPort}:${it.companionPort}" }) { ep ->
                GlassSurface(tier = tier, shape = RoundedCornerShape(14.dp), fill = FaserfDarkColors.Surface2) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(ep.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text("${ep.host} (${ep.source})", color = FaserfDarkColors.TextMuted, fontSize = 11.sp)
                        }
                        TextButton(onClick = { callbacks.onConnectEndpoint(ep) }) { Text(stringResource(R.string.tvr_action_connect)) }
                    }
                }
            }
        }

        item {
            GlassSurface(tier = tier, shape = RoundedCornerShape(16.dp), fill = FaserfDarkColors.Surface) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.tvr_wireless_pairing), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(pairHost, { pairHost = it }, label = { Text(stringResource(R.string.tvr_host)) }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(pairPort, { pairPort = it }, label = { Text(stringResource(R.string.tvr_port)) }, singleLine = true, modifier = Modifier.weight(0.6f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(pairCode, { pairCode = it.take(6) }, label = { Text(stringResource(R.string.tvr_code)) }, singleLine = true, modifier = Modifier.weight(1f))
                        Button(onClick = {
                            val p = pairPort.toIntOrNull() ?: return@Button
                            callbacks.onPairCode(pairHost.trim(), p, pairCode.trim())
                        }) { Text(stringResource(R.string.tvr_action_pair)) }
                    }
                }
            }
        }

        item {
            GlassSurface(tier = tier, shape = RoundedCornerShape(16.dp), fill = FaserfDarkColors.Surface) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.tvr_screen_audio_cast), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                    val casting = state.castState.isCasting
                    Text(
                        if (casting) "Casting active (${state.castState.framesSent} frames sent)" else "Mirror phone screen + audio to TV (auto-mutes phone).",
                        color = FaserfDarkColors.TextMuted,
                        fontSize = 12.sp,
                    )
                    Button(onClick = { callbacks.onToggleCast(!casting, true) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (casting) "Stop Cast" else "Start Cast")
                    }
                }
            }
        }

        if (state.authorizedKeys.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.tvr_who_has_access), color = FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = callbacks.onRevokeOthers) { Text(stringResource(R.string.tvr_revoke_others), color = FaserfDarkColors.Err) }
                }
            }
            items(state.authorizedKeys, key = { it.fingerprintSha256 }) { key ->
                GlassSurface(tier = tier, shape = RoundedCornerShape(12.dp), fill = FaserfDarkColors.Surface2) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(key.label + if (key.isMine) " (Mine)" else "", color = FaserfDarkColors.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(key.fingerprintSha256.take(23), color = FaserfDarkColors.TextMuted, fontSize = 10.sp)
                        }
                        if (!key.isMine) {
                            TextButton(onClick = { callbacks.onMarkKeyMine(key) }) { Text(stringResource(R.string.tvr_its_mine)) }
                        }
                    }
                }
            }
        }

        item {
            val guide = TvBrandSetupGuide.findForManufacturer(state.hardwareFacts.manufacturer)
            GlassSurface(tier = tier, shape = RoundedCornerShape(16.dp), fill = FaserfDarkColors.Surface) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Setup Guide: ${guide.brand}", color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                    Text(guide.menuPath, color = FaserfDarkColors.TextMuted, fontSize = 11.sp)
                    guide.steps.forEachIndexed { i, step ->
                        Text("${i + 1}. $step", color = FaserfDarkColors.TextMuted, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
