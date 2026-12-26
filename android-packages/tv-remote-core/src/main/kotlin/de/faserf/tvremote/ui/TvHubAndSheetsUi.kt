// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.tvremote.R

internal object TvRemoteDesignTokens {
    val CardRadius = 28.dp
    val SheetRadius = 24.dp
    val GroupRadius = 20.dp
    val PillRadius = 999.dp
}

@Composable
internal fun TvHubTabUi(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
    onNavigateToApps: () -> Unit,
    onNavigateToDebloat: () -> Unit,
    onOpenCastSheet: () -> Unit,
    onNavigateToTweaks: () -> Unit,
) {
    var confirmRestart by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        TvVitalsExpressiveCard(state = state, tier = tier)

        Text(
            text = stringResource(R.string.tvr_hub_quick_actions),
            color = FaserfDarkColors.TextMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HubQuickActionCard(
                title = stringResource(R.string.tvr_hub_qa_apps),
                subtitle = stringResource(R.string.tvr_hub_qa_apps_sub),
                icon = Icons.Rounded.Apps,
                tint = FaserfEcoAccents.App.accent,
                tier = tier,
                modifier = Modifier.weight(1f),
                onClick = onNavigateToApps,
            )
            HubQuickActionCard(
                title = stringResource(R.string.tvr_hub_qa_debloat),
                subtitle = stringResource(R.string.tvr_hub_qa_debloat_sub),
                icon = Icons.Rounded.CleaningServices,
                tint = FaserfEcoAccents.Nexscore.accent,
                tier = tier,
                modifier = Modifier.weight(1f),
                onClick = onNavigateToDebloat,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HubQuickActionCard(
                title = stringResource(R.string.tvr_hub_qa_cast),
                subtitle = if (state.castState.isCasting) {
                    stringResource(R.string.tvr_cast_active, state.castState.framesSent)
                } else {
                    stringResource(R.string.tvr_hub_qa_cast_sub)
                },
                icon = Icons.Rounded.Cast,
                tint = FaserfEcoAccents.Jellyfin.accent,
                tier = tier,
                modifier = Modifier.weight(1f),
                onClick = onOpenCastSheet,
            )
            HubQuickActionCard(
                title = stringResource(R.string.tvr_hub_qa_tweaks),
                subtitle = stringResource(R.string.tvr_hub_qa_tweaks_sub),
                icon = Icons.Rounded.Terminal,
                tint = FaserfEcoAccents.Infra.accent,
                tier = tier,
                modifier = Modifier.weight(1f),
                onClick = onNavigateToTweaks,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = callbacks.onScreenshot,
                shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                modifier = Modifier.weight(1f).height(48.dp).faserfFocus(RoundedCornerShape(TvRemoteDesignTokens.PillRadius)),
            ) {
                Icon(Icons.Rounded.ScreenshotMonitor, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.tvr_screenshot), maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = { confirmRestart = true },
                shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                colors = ButtonDefaults.buttonColors(
                    containerColor = FaserfDarkColors.ErrSoft,
                    contentColor = FaserfDarkColors.Err,
                ),
                modifier = Modifier.weight(1f).height(48.dp).faserfFocus(RoundedCornerShape(TvRemoteDesignTokens.PillRadius)),
            ) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.tvr_restart_tv), maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(4.dp))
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
}

@Composable
internal fun TvVitalsExpressiveCard(state: TvRemoteUiState, tier: FaserfGlassTier) {
    val v = state.vitals
    val f = state.hardwareFacts
    val cpuFrac = (v.cpuPercent / 100f).coerceIn(0f, 1f)
    val ramFrac = if (v.ramTotalMb > 0) (v.ramUsedMb.toFloat() / v.ramTotalMb).coerceIn(0f, 1f) else 0f
    val stoFrac = if (v.storageTotalMb > 0) (v.storageUsedMb.toFloat() / v.storageTotalMb).coerceIn(0f, 1f) else 0f
    val hwLine = listOf(f.manufacturer, f.model).filter { it.isNotBlank() }.joinToString(" ")
    val osLine = if (f.androidVersion.isNotBlank()) "Android ${f.androidVersion} (SDK ${f.sdkInt}) • ${f.abi}" else f.abi

    GlassSurface(
        tier = tier,
        shape = RoundedCornerShape(TvRemoteDesignTokens.CardRadius),
        fill = FaserfDarkColors.Surface,
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.tvr_hub_vitals_title),
                    color = FaserfDarkColors.Text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
                if (hwLine.isNotBlank()) {
                    Text(
                        text = hwLine,
                        color = FaserfDarkColors.TextMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            VitalGaugeRow(stringResource(R.string.tvr_cpu_label), "${"%.0f".format(v.cpuPercent)}%", cpuFrac, FaserfEcoAccents.App.accent)
            VitalGaugeRow(stringResource(R.string.tvr_ram_label), "${v.ramUsedMb} / ${v.ramTotalMb} MB", ramFrac, FaserfEcoAccents.Jellyfin.accent)
            VitalGaugeRow(stringResource(R.string.tvr_storage_label), "${v.storageUsedMb} / ${v.storageTotalMb} MB", stoFrac, FaserfEcoAccents.Infra.accent)

            Text(stringResource(R.string.tvr_network_rx), color = FaserfDarkColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            NetworkSparklineCanvas(
                samples = state.sparkline.map { it.rxBytesPerSec.toFloat() },
                lineColor = FaserfEcoAccents.App.accentTextDark,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            )

            if (osLine.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .background(FaserfDarkColors.Surface2, RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(osLine, color = FaserfDarkColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (state.hardwareFacts.connectedPeripherals.isNotEmpty()) {
                Text(
                    text = "Peripherals: " + state.hardwareFacts.connectedPeripherals.take(5).joinToString(" • "),
                    color = FaserfDarkColors.TextMuted,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (state.appStats.isNotEmpty()) {
                Text(stringResource(R.string.tvr_top_apps_header), color = FaserfDarkColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                state.appStats.take(8).forEach { app ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = app.label.ifBlank { app.packageName.substringAfterLast(".") },
                            color = FaserfDarkColors.Text,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${"%.1f".format(app.cpuPercent)}% • ${app.ramMb} MB",
                            color = FaserfDarkColors.TextMuted,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VitalGaugeRow(label: String, value: String, progress: Float, tint: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(value, color = FaserfDarkColors.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        LinearProgressIndicator(
            progress = { progress },
            color = tint,
            trackColor = FaserfDarkColors.Surface3,
            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(TvRemoteDesignTokens.PillRadius)),
        )
    }
}

@Composable
internal fun NetworkSparklineCanvas(samples: List<Float>, lineColor: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val baselineY = size.height - 2f
        drawLine(FaserfDarkColors.Border, Offset(0f, baselineY), Offset(size.width, baselineY), strokeWidth = 2f)
        if (samples.size < 2) return@Canvas
        val maxVal = samples.maxOrNull()?.coerceAtLeast(1f) ?: 1f
        val step = size.width / (samples.size - 1)
        val strokePath = Path()
        val fillPath = Path()
        samples.forEachIndexed { idx, value ->
            val x = idx * step
            val y = (baselineY - ((value / maxVal) * (baselineY - 4f))).coerceIn(2f, baselineY)
            if (idx == 0) {
                strokePath.moveTo(x, y)
                fillPath.moveTo(x, baselineY)
                fillPath.lineTo(x, y)
            } else {
                strokePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(size.width, baselineY)
        fillPath.close()
        drawPath(
            fillPath,
            brush = Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.28f), Color.Transparent)),
        )
        drawPath(strokePath, color = lineColor, style = Stroke(width = 4f, cap = StrokeCap.Round))
    }
}

@Composable
private fun HubQuickActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    tier: FaserfGlassTier,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    GlassSurface(
        modifier = modifier
            .faserfFocus(RoundedCornerShape(TvRemoteDesignTokens.CardRadius))
            .clickable(onClick = onClick),
        tier = tier,
        shape = RoundedCornerShape(TvRemoteDesignTokens.CardRadius),
        fill = FaserfDarkColors.Surface2,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(tint.copy(alpha = 0.18f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    color = FaserfDarkColors.Text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = FaserfDarkColors.TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevicesBottomSheet(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
    isTv: Boolean,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = FaserfDarkColors.Surface,
        shape = RoundedCornerShape(topStart = TvRemoteDesignTokens.SheetRadius, topEnd = TvRemoteDesignTokens.SheetRadius),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.tvr_devices_sheet_title),
                    color = FaserfDarkColors.Text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.tvr_action_close), tint = FaserfDarkColors.TextMuted)
                }
            }
            Box(modifier = Modifier.fillMaxWidth().height(520.dp)) {
                DevicesAndCastTabUi(state = state, callbacks = callbacks, tier = tier, isTv = isTv)
            }
        }
    }
}

@Composable
internal fun TvRemoteConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    isDestructive: Boolean,
    tier: FaserfGlassTier,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        GlassSurface(
            tier = tier,
            shape = RoundedCornerShape(TvRemoteDesignTokens.SheetRadius),
            fill = FaserfDarkColors.Surface,
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(body, color = FaserfDarkColors.TextMuted, fontSize = 13.sp)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.tvr_action_cancel)) }
                    Spacer(Modifier.size(6.dp))
                    Button(
                        onClick = onConfirm,
                        shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                        colors = if (isDestructive) {
                            ButtonDefaults.buttonColors(containerColor = FaserfDarkColors.Err, contentColor = FaserfDarkColors.OnErr)
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                    ) {
                        Text(confirmLabel, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
