// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.NightlightRound
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.components.LocalBottomBarInsetDp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.tvremote.R
import de.faserf.tvremote.tweaks.PrivateDnsPreset
import de.faserf.tvremote.tweaks.TclAudioOutput
import de.faserf.tvremote.tweaks.TvTweaksAndShell

@Composable
internal fun HomeLauncherSwitcherCard(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
) {
    GlassSurface(tier = tier, shape = RoundedCornerShape(TvRemoteDesignTokens.CardRadius), fill = FaserfDarkColors.Surface) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Home, contentDescription = null, tint = FaserfEcoAccents.App.accentTextDark, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.tvr_home_launcher_switcher), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            state.launcherPresets.forEach { preset ->
                val isCurrent = !preset.isBuiltInRestore &&
                    state.currentHomePackage.isNotBlank() &&
                    state.currentHomePackage.equals(preset.packageName, ignoreCase = true)
                GlassSurface(tier = tier, shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius), fill = FaserfDarkColors.Surface2) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(preset.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (isCurrent) {
                                    Box(modifier = Modifier.background(FaserfDarkColors.OkSoft, RoundedCornerShape(TvRemoteDesignTokens.PillRadius)).padding(horizontal = 7.dp, vertical = 2.dp)) {
                                        Text(stringResource(R.string.tvr_current_launcher), color = FaserfDarkColors.Ok, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            Text(preset.description, color = FaserfDarkColors.TextMuted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { callbacks.onSwitchLauncher(preset) },
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                        ) {
                            Text(stringResource(if (preset.isBuiltInRestore) R.string.tvr_action_restore else R.string.tvr_action_swap), fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            Button(
                onClick = callbacks.onInstallSmartHomeDefault,
                shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.tvr_install_set_default_home), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
internal fun TweaksAndShellTabUi(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
    selectedSegment: Int = 0,
    onSegmentChange: (Int) -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(FaserfDarkColors.Surface, RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(
                0 to Pair("System & Vitals", Icons.Rounded.Tune),
                1 to Pair("Debloat & Restore", Icons.Rounded.Shield),
            ).forEach { (idx, pair) ->
                val active = selectedSegment == idx
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                        .background(if (active) FaserfEcoAccents.App.accent else Color.Transparent)
                        .faserfFocus(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                        .clickable { onSegmentChange(idx) }
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = pair.second,
                        contentDescription = null,
                        tint = if (active) FaserfDarkColors.Text else FaserfDarkColors.TextMuted,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = pair.first,
                        color = if (active) FaserfDarkColors.Text else FaserfDarkColors.TextMuted,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            if (selectedSegment == 1) {
                DebloatTabUi(state, callbacks, tier)
            } else {
                SystemAndVitalsContent(state, callbacks, tier)
            }
        }
    }
}

@Composable
private fun SystemAndVitalsContent(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
) {
    var shellInput by remember { mutableStateOf("") }
    var activeScale by remember { mutableFloatStateOf(1f) }
    var confirmRestart by remember { mutableStateOf(false) }
    var pendingShellCmd by remember { mutableStateOf<String?>(null) }
    val helper = remember { TvTweaksAndShell() }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        TvVitalsExpressiveCard(state = state, tier = tier)

        if (state.tclState.supported) {
            GlassSurface(tier = tier, shape = RoundedCornerShape(TvRemoteDesignTokens.CardRadius), fill = FaserfDarkColors.Surface) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Tune, contentDescription = null, tint = FaserfEcoAccents.App.accentTextDark, modifier = Modifier.size(20.dp))
                            Text(stringResource(R.string.tvr_tcl_controls_title), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                        if (state.tclState.audioOnly) {
                            Box(
                                modifier = Modifier
                                    .background(FaserfEcoAccents.App.accent.copy(alpha = 0.25f), RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(state.tclState.audioOnlyMode, color = FaserfEcoAccents.App.accentTextDark, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = callbacks.onToggleTclAudioOnly,
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.NightlightRound, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                stringResource(if (state.tclState.audioOnly) R.string.tvr_tcl_audio_only_on else R.string.tvr_tcl_audio_only),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        OutlinedButton(
                            onClick = { callbacks.onOpenTclSettings("main") },
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.tvr_tcl_settings), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Text(stringResource(R.string.tvr_tcl_audio_output), color = FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        TclAudioOutput.entries.forEach { out ->
                            val selected = state.tclState.audioOutput == out.id
                            OutlinedButton(
                                onClick = { callbacks.onSetTclAudioOutput(out.id) },
                                shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                                colors = if (selected) ButtonDefaults.outlinedButtonColors(containerColor = FaserfEcoAccents.App.accent.copy(alpha = 0.22f)) else ButtonDefaults.outlinedButtonColors(),
                            ) { Text(out.label, fontSize = 11.sp, maxLines = 1, softWrap = false) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        listOf("quick" to "Quick", "picture" to "Picture", "sound" to "Sound", "live_tv" to "Live TV").forEach { (sec, lbl) ->
                            OutlinedButton(
                                onClick = { callbacks.onOpenTclSettings(sec) },
                                shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                            ) { Text(lbl, fontSize = 11.sp, maxLines = 1, softWrap = false) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = callbacks.onRunTclAudit,
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                            modifier = Modifier.weight(1f),
                        ) { Text(if (state.tclAuditLoading) "Scanning…" else "Scan TV Settings", fontSize = 11.sp, maxLines = 1) }
                        if (state.tclAuditItems.any { !it.isOptimal && it.canAutoApply }) {
                            Button(
                                onClick = callbacks.onApplyAllTclOptimizations,
                                shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                                modifier = Modifier.weight(1f),
                            ) { Text(stringResource(R.string.tvr_tcl_optimize_all), fontSize = 11.sp, maxLines = 1) }
                        }
                    }
                    state.tclAuditItems.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(FaserfDarkColors.Surface2, RoundedCornerShape(TvRemoteDesignTokens.GroupRadius))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.title, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${item.currentValue} → ${item.recommendedValue}", color = FaserfDarkColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (item.isOptimal) {
                                Text("OK", color = FaserfDarkColors.Ok, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            } else if (item.canAutoApply) {
                                OutlinedButton(
                                    onClick = { callbacks.onApplyTclOptimization(item.id) },
                                    shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                                ) { Text(stringResource(R.string.tvr_tcl_fix), fontSize = 11.sp, maxLines = 1) }
                            } else {
                                Text(stringResource(R.string.tvr_tcl_manual), color = FaserfDarkColors.Warn, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        GlassSurface(tier = tier, shape = RoundedCornerShape(TvRemoteDesignTokens.CardRadius), fill = FaserfDarkColors.Surface) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Dns, contentDescription = null, tint = FaserfEcoAccents.Infra.accent, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.tvr_dns_card_title), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    PrivateDnsPreset.entries.forEach { p ->
                        OutlinedButton(
                            onClick = { callbacks.onApplyDns(p.name) },
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                        ) { Text(p.label.substringBefore(" "), fontSize = 12.sp, maxLines = 1, softWrap = false) }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Speed, contentDescription = null, tint = FaserfEcoAccents.Jellyfin.accent, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.tvr_animation_scale), color = FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().background(FaserfDarkColors.Surface2, RoundedCornerShape(TvRemoteDesignTokens.PillRadius)).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(0f, 0.5f, 1f).forEach { scale ->
                        val active = activeScale == scale
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                                .background(if (active) FaserfEcoAccents.App.accent else Color.Transparent)
                                .clickable {
                                    activeScale = scale
                                    callbacks.onSetAnimationScale(scale)
                                }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${scale}x", color = if (active) FaserfDarkColors.Text else FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Text(stringResource(R.string.tvr_maintenance_title), color = FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = callbacks.onTrimCaches, shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.tvr_action_clear_cache), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(onClick = callbacks.onScreenOffAudio, shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.NightlightRound, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.tvr_screen_off), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = callbacks.onScreenshot, shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.ScreenshotMonitor, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.tvr_screenshot), fontSize = 12.sp, maxLines = 1)
                    }
                    Button(
                        onClick = { confirmRestart = true },
                        shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                        colors = ButtonDefaults.buttonColors(containerColor = FaserfDarkColors.ErrSoft, contentColor = FaserfDarkColors.Err),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.tvr_restart_tv), fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }

        GlassSurface(tier = tier, shape = RoundedCornerShape(TvRemoteDesignTokens.CardRadius), fill = FaserfDarkColors.Surface) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Terminal, contentDescription = null, tint = FaserfEcoAccents.App.accentTextDark, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.tvr_adb_shell), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("getprop ro.product.model", "df -h /data", "uptime", "pm list packages -3").forEach { chip ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                                .background(FaserfDarkColors.Surface2)
                                .clickable { shellInput = chip }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(chip, color = FaserfDarkColors.TextMuted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = shellInput,
                        onValueChange = { shellInput = it },
                        placeholder = { Text(stringResource(R.string.tvr_adb_shell_hint), fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            val cmd = shellInput.trim()
                            if (cmd.isEmpty()) return@Button
                            if (helper.isMutatingCommand(cmd)) pendingShellCmd = cmd else callbacks.onRunShell(cmd, false)
                        },
                        shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                    ) { Text(stringResource(R.string.tvr_action_run)) }
                }
                if (state.shellOutput.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(FaserfDarkColors.Bg, RoundedCornerShape(TvRemoteDesignTokens.GroupRadius))
                            .padding(12.dp),
                    ) {
                        Text(state.shellOutput, color = FaserfDarkColors.Ok, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = callbacks.onStopShell, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.tvr_stop), fontSize = 11.sp) }
                    OutlinedButton(onClick = { callbacks.onCopyShell(state.shellOutput) }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.tvr_copy), fontSize = 11.sp) }
                    OutlinedButton(onClick = callbacks.onReportIssue, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.tvr_report_issue), fontSize = 11.sp) }
                }
            }
        }
        Spacer(Modifier.height(LocalBottomBarInsetDp.current + 12.dp))
    }

    if (confirmRestart) {
        TvRemoteConfirmDialog(
            title = stringResource(R.string.tvr_confirm_restart_title),
            body = stringResource(R.string.tvr_confirm_restart_body),
            confirmLabel = stringResource(R.string.tvr_restart_tv),
            isDestructive = true,
            tier = tier,
            onDismiss = { confirmRestart = false },
            onConfirm = {
                confirmRestart = false
                callbacks.onRestartTv()
            },
        )
    }

    pendingShellCmd?.let { cmd ->
        TvRemoteConfirmDialog(
            title = stringResource(R.string.tvr_confirm_shell_title),
            body = stringResource(R.string.tvr_confirm_shell_body, cmd),
            confirmLabel = stringResource(R.string.tvr_action_run),
            isDestructive = true,
            tier = tier,
            onDismiss = { pendingShellCmd = null },
            onConfirm = {
                pendingShellCmd = null
                callbacks.onRunShell(cmd, true)
            },
        )
    }
}
