// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.tvremote.R
import de.faserf.tvremote.input.InputPadMode
import de.faserf.tvremote.input.UhidPointerAndGamepad
import de.faserf.tvremote.transport.GamepadEvent
import de.faserf.tvremote.transport.PointerEvent
import de.faserf.tvremote.transport.RemoteKey
import kotlin.math.abs

/** Reusable hold-to-repeat gesture modifier (350ms initial delay, 90ms repeat). */
private fun Modifier.holdToRepeat(
    enabled: Boolean = true,
    initialDelayMs: Long = 350L,
    repeatIntervalMs: Long = 90L,
    scope: kotlinx.coroutines.CoroutineScope,
    onAction: () -> Unit,
): Modifier = this.pointerInput(enabled) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        onAction()
        val repeatJob = scope.launch {
            delay(initialDelayMs)
            while (true) {
                onAction()
                delay(repeatIntervalMs)
            }
        }
        try {
            waitForUpOrCancellation()
        } finally {
            repeatJob.cancel()
        }
    }
}

@Composable
internal fun CircularDpadWheel(
    onDirection: (RemoteKey) -> Unit,
    onCenter: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    Box(
        modifier = Modifier
            .size(224.dp)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    listOf(FaserfDarkColors.Surface3, FaserfDarkColors.Surface2),
                ),
            )
            .border(1.dp, FaserfDarkColors.BorderStrong.copy(alpha = 0.25f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp).size(56.dp).clip(CircleShape)
                .holdToRepeat(scope = scope) { onDirection(RemoteKey.DPAD_UP) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Up", tint = FaserfDarkColors.Text, modifier = Modifier.size(34.dp))
        }
        Box(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).size(56.dp).clip(CircleShape)
                .holdToRepeat(scope = scope) { onDirection(RemoteKey.DPAD_DOWN) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Down", tint = FaserfDarkColors.Text, modifier = Modifier.size(34.dp))
        }
        Box(
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp).size(56.dp).clip(CircleShape)
                .holdToRepeat(scope = scope) { onDirection(RemoteKey.DPAD_LEFT) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = "Left", tint = FaserfDarkColors.Text, modifier = Modifier.size(34.dp))
        }
        Box(
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp).size(56.dp).clip(CircleShape)
                .holdToRepeat(scope = scope) { onDirection(RemoteKey.DPAD_RIGHT) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "Right", tint = FaserfDarkColors.Text, modifier = Modifier.size(34.dp))
        }
        Box(
            modifier = Modifier
                .size(78.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(FaserfEcoAccents.App.accent, FaserfEcoAccents.App.accent.copy(alpha = 0.82f)),
                    ),
                )
                .border(1.dp, FaserfDarkColors.Text.copy(alpha = 0.18f), CircleShape)
                .faserfFocus(CircleShape)
                .clickable(onClick = onCenter),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.tvr_action_ok),
                color = FaserfDarkColors.Text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
internal fun InteractiveSwipeTouchpad(
    mode: InputPadMode,
    tier: FaserfGlassTier,
    onSwipeKey: (RemoteKey) -> Unit,
    onTapOk: () -> Unit,
    onLongPressMenu: () -> Unit,
    onPointerEvent: (PointerEvent) -> Unit = {},
) {
    var accX by remember { mutableFloatStateOf(0f) }
    var accY by remember { mutableFloatStateOf(0f) }
    var lastSwipeHint by remember { mutableStateOf("") }
    val threshold = 48f

    GlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .height(224.dp)
            .pointerInput(mode) {
                detectTapGestures(
                    onTap = {
                        lastSwipeHint = "OK"
                        onTapOk()
                    },
                    onLongPress = {
                        lastSwipeHint = "MENU"
                        onLongPressMenu()
                    },
                )
            }
            .pointerInput(mode) {
                detectDragGestures(
                    onDragEnd = {
                        accX = 0f
                        accY = 0f
                    },
                    onDragCancel = {
                        accX = 0f
                        accY = 0f
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        if (mode == InputPadMode.POINTER) {
                            lastSwipeHint = "PTR"
                            onPointerEvent(PointerEvent.Move(dragAmount.x * 1.4f, dragAmount.y * 1.4f))
                            return@detectDragGestures
                        }
                        accX += dragAmount.x
                        accY += dragAmount.y
                        if (abs(accX) > abs(accY) && abs(accX) >= threshold) {
                            val key = if (accX > 0f) RemoteKey.DPAD_RIGHT else RemoteKey.DPAD_LEFT
                            lastSwipeHint = if (accX > 0f) "→" else "←"
                            accX = 0f
                            accY = 0f
                            onSwipeKey(key)
                        } else if (abs(accY) >= threshold) {
                            val key = if (accY > 0f) RemoteKey.DPAD_DOWN else RemoteKey.DPAD_UP
                            lastSwipeHint = if (accY > 0f) "↓" else "↑"
                            accX = 0f
                            accY = 0f
                            onSwipeKey(key)
                        }
                    },
                )
            },
        tier = tier,
        shape = RoundedCornerShape(TvRemoteDesignTokens.CardRadius),
        fill = FaserfDarkColors.Surface2,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.TouchApp,
                contentDescription = null,
                tint = FaserfEcoAccents.App.accentTextDark.copy(alpha = 0.8f),
                modifier = Modifier.size(34.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (mode == InputPadMode.POINTER) stringResource(R.string.tvr_pointer_hint) else stringResource(R.string.tvr_touchpad_hint),
                color = FaserfDarkColors.TextMuted,
                fontSize = 12.sp,
            )
            if (lastSwipeHint.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .background(FaserfEcoAccents.App.accent.copy(alpha = 0.2f), RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                        .padding(horizontal = 12.dp, vertical = 3.dp),
                ) {
                    Text(lastSwipeHint, color = FaserfEcoAccents.App.accentTextDark, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
internal fun ExpressiveGamepadCluster(
    tier: FaserfGlassTier,
    onKey: (RemoteKey) -> Unit,
    onGamepadEvent: (GamepadEvent) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    GlassSurface(
        tier = tier,
        shape = RoundedCornerShape(TvRemoteDesignTokens.CardRadius),
        fill = FaserfDarkColors.Surface2,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.tvr_classic_gamepad), color = FaserfDarkColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            UhidPointerAndGamepad.NINTENDO_LAYOUT_BUTTONS.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    row.forEach { spec ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .clip(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                                .background(FaserfDarkColors.Surface3)
                                .faserfFocus(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                                .pointerInput(spec.key) {
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        onGamepadEvent(GamepadEvent(spec.key, pressed = true))
                                        onKey(spec.key)
                                        try {
                                            waitForUpOrCancellation()
                                        } finally {
                                            scope.launch { onGamepadEvent(GamepadEvent(spec.key, pressed = false)) }
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(spec.label, color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun VolumePillRocker(
    enabled: Boolean,
    tier: FaserfGlassTier,
    onVolDown: () -> Unit,
    onMute: () -> Unit,
    onVolUp: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    GlassSurface(
        tier = tier,
        shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
        fill = FaserfDarkColors.Surface2.copy(alpha = if (enabled) 1f else 0.45f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                    .holdToRepeat(enabled = enabled, scope = scope, onAction = onVolDown),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Rounded.VolumeDown, contentDescription = stringResource(R.string.tvr_action_vol_down), tint = if (enabled) FaserfDarkColors.Text else FaserfDarkColors.TextSubtle)
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.tvr_action_vol_down), color = if (enabled) FaserfDarkColors.Text else FaserfDarkColors.TextSubtle, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(FaserfDarkColors.Surface3)
                    .clickable(enabled = enabled, onClick = onMute),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Rounded.VolumeOff, contentDescription = stringResource(R.string.tvr_action_mute), tint = if (enabled) FaserfDarkColors.Text else FaserfDarkColors.TextSubtle, modifier = Modifier.size(20.dp))
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                    .holdToRepeat(enabled = enabled, scope = scope, onAction = onVolUp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.tvr_action_vol_up), color = if (enabled) FaserfDarkColors.Text else FaserfDarkColors.TextSubtle, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(4.dp))
                Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = stringResource(R.string.tvr_action_vol_up), tint = if (enabled) FaserfDarkColors.Text else FaserfDarkColors.TextSubtle)
            }
        }
    }
}
