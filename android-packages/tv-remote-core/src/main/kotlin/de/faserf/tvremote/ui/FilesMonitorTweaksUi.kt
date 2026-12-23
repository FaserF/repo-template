// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import de.faserf.tvremote.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.tvremote.tweaks.PrivateDnsPreset

@Composable
internal fun FilesTabUi(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
) {
    LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf("Download", "Movies", "Pictures", "Music").forEach { name ->
                    OutlinedButton(onClick = { callbacks.onBrowseDir("/sdcard/$name") }, modifier = Modifier.weight(1f)) {
                        Text(name.take(5), fontSize = 11.sp)
                    }
                }
            }
        }
        state.transferProgress?.let { p ->
            item {
                GlassSurface(tier = tier, shape = RoundedCornerShape(12.dp), fill = FaserfDarkColors.Surface) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(p.path.substringAfterLast("/"), color = FaserfDarkColors.Text, fontSize = 12.sp)
                        LinearProgressIndicator(progress = { p.fraction }, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                            TextButton(onClick = callbacks.onCancelTransfer) { Text(stringResource(R.string.tvr_action_cancel)) }
                            TextButton(onClick = callbacks.onUndoTransfer) { Text(stringResource(R.string.tvr_action_undo)) }
                        }
                    }
                }
            }
        }
        if (state.files.isEmpty() && state.isScanning) {
            item { de.faserf.designsystem.glass.SkeletonListRows(count = 5, rowHeight = 52.dp) }
        }
        items(state.files, key = { it.path }) { entry ->
            GlassSurface(
                modifier = Modifier.fillMaxWidth().clickable {
                    if (entry.isDirectory) callbacks.onBrowseDir(entry.path) else callbacks.onFileClick(entry)
                },
                tier = tier,
                shape = RoundedCornerShape(12.dp),
                fill = FaserfDarkColors.Surface2,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${if (entry.isDirectory) "[DIR] " else ""}${entry.name}",
                        color = FaserfDarkColors.Text,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f),
                    )
                    if (!entry.isDirectory) {
                        Text("${entry.sizeBytes / 1024L} KB", color = FaserfDarkColors.TextMuted, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun MonitorTabUi(state: TvRemoteUiState, tier: FaserfGlassTier) {
    val v = state.vitals
    val ramFrac = if (v.ramTotalMb > 0) (v.ramUsedMb.toFloat() / v.ramTotalMb).coerceIn(0f, 1f) else 0f
    val stoFrac = if (v.storageTotalMb > 0) (v.storageUsedMb.toFloat() / v.storageTotalMb).coerceIn(0f, 1f) else 0f

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GlassSurface(tier = tier, shape = RoundedCornerShape(16.dp), fill = FaserfDarkColors.Surface) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.tvr_system_gauges), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                Text("CPU: ${"%.0f".format(v.cpuPercent)}%", color = FaserfDarkColors.TextMuted, fontSize = 12.sp)
                LinearProgressIndicator(progress = { (v.cpuPercent / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                Text("RAM: ${v.ramUsedMb} / ${v.ramTotalMb} MB", color = FaserfDarkColors.TextMuted, fontSize = 12.sp)
                LinearProgressIndicator(progress = { ramFrac }, modifier = Modifier.fillMaxWidth())
                Text("Storage: ${v.storageUsedMb} / ${v.storageTotalMb} MB", color = FaserfDarkColors.TextMuted, fontSize = 12.sp)
                LinearProgressIndicator(progress = { stoFrac }, modifier = Modifier.fillMaxWidth())
            }
        }
        GlassSurface(tier = tier, shape = RoundedCornerShape(16.dp), fill = FaserfDarkColors.Surface) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.tvr_network_rx), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                val samples = state.sparkline.map { it.rxBytesPerSec.toFloat() }
                val lineColor = FaserfEcoAccents.App.accentTextDark
                Canvas(modifier = Modifier.fillMaxWidth().height(72.dp)) {
                    if (samples.size < 2) return@Canvas
                    val maxVal = samples.maxOrNull()?.coerceAtLeast(1f) ?: 1f
                    val step = size.width / (samples.size - 1)
                    val path = Path()
                    samples.forEachIndexed { idx, value ->
                        val x = idx * step
                        val y = size.height - ((value / maxVal) * size.height)
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, color = lineColor, style = Stroke(width = 3f))
                    drawLine(FaserfDarkColors.Border, Offset(0f, size.height), Offset(size.width, size.height))
                }
            }
        }
        GlassSurface(tier = tier, shape = RoundedCornerShape(16.dp), fill = FaserfDarkColors.Surface) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.tvr_hardware_facts), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                val f = state.hardwareFacts
                Text("${f.manufacturer} ${f.model} (${f.deviceCode})", color = FaserfDarkColors.TextMuted, fontSize = 12.sp)
                Text("Android ${f.androidVersion} (SDK ${f.sdkInt}) • ${f.abi}", color = FaserfDarkColors.TextMuted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
internal fun TweaksAndShellTabUi(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
) {
    var shellInput by remember { mutableStateOf("") }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GlassSurface(tier = tier, shape = RoundedCornerShape(16.dp), fill = FaserfDarkColors.Surface) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.tvr_private_dns_perf), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(PrivateDnsPreset.OFF, PrivateDnsPreset.ADGUARD, PrivateDnsPreset.QUAD9).forEach { p ->
                        OutlinedButton(onClick = { callbacks.onApplyDns(p.name) }, modifier = Modifier.weight(1f)) {
                            Text(p.label.substringBefore(" "), fontSize = 11.sp)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(0f, 0.5f, 1f).forEach { scale ->
                        OutlinedButton(onClick = { callbacks.onSetAnimationScale(scale) }, modifier = Modifier.weight(1f)) {
                            Text("${scale}x", fontSize = 12.sp)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = callbacks.onTrimCaches, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.tvr_trim_cache), fontSize = 11.sp) }
                    OutlinedButton(onClick = callbacks.onScreenOffAudio, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.tvr_screen_off), fontSize = 11.sp) }
                    OutlinedButton(onClick = callbacks.onScreenshot, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.tvr_shot), fontSize = 11.sp) }
                }
                Button(onClick = callbacks.onRestartTv, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.tvr_restart_tv)) }
            }
        }
        GlassSurface(tier = tier, shape = RoundedCornerShape(16.dp), fill = FaserfDarkColors.Surface) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.tvr_adb_shell), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = shellInput,
                    onValueChange = { shellInput = it },
                    placeholder = { Text(stringResource(R.string.tvr_getprop_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = { callbacks.onRunShell(shellInput, false) }) { Text(stringResource(R.string.tvr_action_run)) }
                if (state.shellOutput.isNotBlank()) {
                    Text(state.shellOutput, color = FaserfDarkColors.TextMuted, fontSize = 11.sp)
                }
            }
        }
    }
}
