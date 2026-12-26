// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PhonelinkSetup
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.glass.SkeletonListRows
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.tvremote.R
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

    LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = callbacks.onRescan,
                    shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                    modifier = Modifier.weight(1f).height(46.dp),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(if (state.isScanning) R.string.tvr_scanning else R.string.tvr_rescan_lan),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (isTv) {
                    OutlinedButton(
                        onClick = {
                            callbacks.onConnectEndpoint(
                                DiscoveredTvEndpoint("This TV", AdbDirectTransport.LOOPBACK_HOST, adbPort = 5555, isLoopback = true),
                            )
                        },
                        shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                        modifier = Modifier.weight(1f).height(46.dp),
                    ) { Text(stringResource(R.string.tvr_this_tv), maxLines = 1) }
                }
            }
        }

        if (state.savedDevices.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.tvr_saved_devices),
                    color = FaserfDarkColors.TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            items(state.savedDevices, key = { it.id }) { saved ->
                val isActive = state.activeDevice?.id == saved.id
                GlassSurface(
                    tier = tier,
                    shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius),
                    fill = FaserfDarkColors.Surface2,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .background(
                                    if (isActive) FaserfDarkColors.OkSoft else FaserfDarkColors.Surface3,
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Tv, contentDescription = null, tint = if (isActive) FaserfDarkColors.Ok else FaserfDarkColors.TextMuted, modifier = Modifier.size(20.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(saved.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${saved.host}:${saved.adbPort}", color = FaserfDarkColors.TextMuted, fontSize = 11.sp)
                        }
                        if (saved.macAddress.isNotBlank()) {
                            TextButton(onClick = { callbacks.onWakeDevice(saved) }) {
                                Text(stringResource(R.string.tvr_wol), fontSize = 11.sp, color = FaserfEcoAccents.App.accentTextDark)
                            }
                        }
                        TextButton(onClick = { callbacks.onForgetDevice(saved) }) {
                            Text(stringResource(R.string.tvr_forget), fontSize = 11.sp, color = FaserfDarkColors.Err)
                        }
                        TextButton(onClick = { callbacks.onConnectSaved(saved) }) {
                            Text(stringResource(if (isActive) R.string.tvr_conn_connected else R.string.tvr_action_connect), color = if (isActive) FaserfDarkColors.Ok else FaserfEcoAccents.App.accentTextDark)
                        }
                    }
                }
            }
        }

        if (state.isScanning && state.discoveredEndpoints.isEmpty()) {
            item { SkeletonListRows(count = 3, rowHeight = 58.dp) }
        }

        if (state.discoveredEndpoints.isNotEmpty()) {
            item {
                Text(stringResource(R.string.tvr_discovered_lan), color = FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            items(state.discoveredEndpoints, key = { "${it.host}:${it.adbPort}:${it.companionPort}" }) { ep ->
                GlassSurface(tier = tier, shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius), fill = FaserfDarkColors.Surface2) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Devices, contentDescription = null, tint = FaserfEcoAccents.App.accentTextDark, modifier = Modifier.size(20.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(ep.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${ep.host} (${ep.source})", color = FaserfDarkColors.TextMuted, fontSize = 11.sp)
                        }
                        TextButton(onClick = { callbacks.onConnectEndpoint(ep) }) { Text(stringResource(R.string.tvr_action_connect)) }
                    }
                }
            }
        }

        item {
            GlassSurface(tier = tier, shape = RoundedCornerShape(TvRemoteDesignTokens.CardRadius), fill = FaserfDarkColors.Surface2) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.PhonelinkSetup, contentDescription = null, tint = FaserfEcoAccents.App.accentTextDark, modifier = Modifier.size(20.dp))
                        Text(stringResource(R.string.tvr_wireless_pairing), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = pairHost,
                            onValueChange = { pairHost = it },
                            label = { Text(stringResource(R.string.tvr_host)) },
                            singleLine = true,
                            shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = pairPort,
                            onValueChange = { pairPort = it },
                            label = { Text(stringResource(R.string.tvr_port)) },
                            singleLine = true,
                            shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius),
                            modifier = Modifier.weight(0.6f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = pairCode,
                            onValueChange = { pairCode = it.take(6) },
                            label = { Text(stringResource(R.string.tvr_code)) },
                            singleLine = true,
                            shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                val p = pairPort.toIntOrNull() ?: return@Button
                                callbacks.onPairCode(pairHost.trim(), p, pairCode.trim())
                            },
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                            modifier = Modifier.height(50.dp),
                        ) { Text(stringResource(R.string.tvr_action_pair), fontWeight = FontWeight.SemiBold) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                val h = pairHost.trim()
                                val p = pairPort.toIntOrNull() ?: 5555
                                if (h.isNotBlank()) callbacks.onManualConnect(h, p)
                            },
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.tvr_connect_ip_port), fontSize = 11.sp) }
                        OutlinedButton(
                            onClick = {
                                val h = pairHost.trim()
                                val c = pairCode.trim()
                                if (h.isNotBlank() && c.isNotBlank()) callbacks.onPairCompanionPin(h, 8765, c)
                            },
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.tvr_pair_companion_pin), fontSize = 11.sp) }
                    }
                }
            }
        }

        item {
            GlassSurface(tier = tier, shape = RoundedCornerShape(TvRemoteDesignTokens.CardRadius), fill = FaserfDarkColors.Surface2) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Cast, contentDescription = null, tint = FaserfEcoAccents.Jellyfin.accent, modifier = Modifier.size(20.dp))
                        Text(stringResource(R.string.tvr_screen_audio_cast), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    val casting = state.castState.isCasting
                    Text(
                        text = if (casting) stringResource(R.string.tvr_cast_active, state.castState.framesSent) else stringResource(R.string.tvr_cast_hint),
                        color = FaserfDarkColors.TextMuted,
                        fontSize = 12.sp,
                    )
                    Button(
                        onClick = { callbacks.onToggleCast(!casting, true) },
                        shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                        colors = if (casting) {
                            ButtonDefaults.buttonColors(containerColor = FaserfDarkColors.ErrSoft, contentColor = FaserfDarkColors.Err)
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                    ) {
                        Text(stringResource(if (casting) R.string.tvr_cast_stop else R.string.tvr_cast_start), fontWeight = FontWeight.SemiBold)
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
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.Key, contentDescription = null, tint = FaserfDarkColors.TextMuted, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.tvr_who_has_access), color = FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = callbacks.onRevokeOthers) {
                        Text(stringResource(R.string.tvr_revoke_others), color = FaserfDarkColors.Err, fontSize = 12.sp)
                    }
                }
            }
            items(state.authorizedKeys, key = { it.fingerprintSha256 }) { key ->
                GlassSurface(tier = tier, shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius), fill = FaserfDarkColors.Surface2) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(key.label, color = FaserfDarkColors.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                if (key.isMine) {
                                    Box(modifier = Modifier.background(FaserfDarkColors.OkSoft, RoundedCornerShape(TvRemoteDesignTokens.PillRadius)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                                        Text(stringResource(R.string.tvr_key_mine_badge), color = FaserfDarkColors.Ok, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            Text(key.fingerprintSha256.take(23), color = FaserfDarkColors.TextMuted, fontSize = 10.sp)
                        }
                        if (!key.isMine) {
                            TextButton(onClick = { callbacks.onMarkKeyMine(key) }) { Text(stringResource(R.string.tvr_its_mine), fontSize = 12.sp) }
                        }
                    }
                }
            }
        }

        item {
            val guide = TvBrandSetupGuide.findForManufacturer(state.hardwareFacts.manufacturer)
            GlassSurface(tier = tier, shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius), fill = FaserfDarkColors.Surface) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.tvr_setup_guide, guide.brand), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(guide.menuPath, color = FaserfDarkColors.TextMuted, fontSize = 11.sp)
                    guide.steps.forEachIndexed { i, step ->
                        Text("${i + 1}. $step", color = FaserfDarkColors.TextMuted, fontSize = 12.sp)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}
