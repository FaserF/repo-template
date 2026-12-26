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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.NightlightRound
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.faserf.designsystem.components.LocalBottomBarInsetDp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.tvremote.R
import de.faserf.tvremote.input.InputPadMode
import de.faserf.tvremote.input.RemoteNowPlayingBar
import de.faserf.tvremote.input.StreamingPreset
import de.faserf.tvremote.transport.RemoteKey

@Composable
internal fun RemoteTabUi(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
) {
    var showKeyboard by remember { mutableStateOf(false) }
    var textDraft by remember { mutableStateOf("") }
    val volumeEnabled = !state.nowPlaying.fixedHdmiVolume
    val haptics = LocalHapticFeedback.current

    fun sendWithHaptic(key: RemoteKey, heavy: Boolean = false) {
        haptics.performHapticFeedback(
            if (heavy) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove,
        )
        callbacks.onSendKey(key)
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state.pinnedStreaming.isNotEmpty()) {
            StreamingPillDock(state.pinnedStreaming, callbacks.onLaunchStreaming)
        }

        ModeSegmentedPills(state.inputMode, callbacks.onModeChange)

        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            when (state.inputMode) {
                InputPadMode.DPAD -> CircularDpadWheel(
                    onDirection = { sendWithHaptic(it, heavy = false) },
                    onCenter = { sendWithHaptic(RemoteKey.DPAD_CENTER, heavy = true) },
                )
                InputPadMode.TOUCHPAD, InputPadMode.POINTER -> InteractiveSwipeTouchpad(
                    mode = state.inputMode,
                    tier = tier,
                    onSwipeKey = { sendWithHaptic(it, heavy = false) },
                    onTapOk = {
                        if (state.inputMode == InputPadMode.POINTER) {
                            callbacks.onPointerEvent(de.faserf.tvremote.transport.PointerEvent.Tap())
                        } else {
                            sendWithHaptic(RemoteKey.DPAD_CENTER, heavy = true)
                        }
                    },
                    onLongPressMenu = {
                        if (state.inputMode == InputPadMode.POINTER) {
                            callbacks.onPointerEvent(de.faserf.tvremote.transport.PointerEvent.LongPress())
                        } else {
                            sendWithHaptic(RemoteKey.MENU, heavy = true)
                        }
                    },
                    onPointerEvent = callbacks.onPointerEvent,
                )
                InputPadMode.GAMEPAD -> ExpressiveGamepadCluster(
                    tier = tier,
                    onKey = { sendWithHaptic(it) },
                    onGamepadEvent = callbacks.onGamepadEvent,
                )
            }
        }

        GlassSurface(
            tier = tier,
            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
            fill = FaserfDarkColors.Surface2,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ControlIconButton(
                    icon = Icons.Rounded.PowerSettingsNew,
                    label = stringResource(R.string.tvr_action_power),
                    tint = FaserfDarkColors.Err,
                    onClick = { sendWithHaptic(RemoteKey.POWER, heavy = true) },
                )
                ControlIconButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    label = stringResource(R.string.tvr_action_back),
                    onClick = { sendWithHaptic(RemoteKey.BACK) },
                )
                ControlIconButton(
                    icon = Icons.Rounded.Home,
                    label = stringResource(R.string.tvr_action_home),
                    onClick = { sendWithHaptic(RemoteKey.HOME) },
                )
                ControlIconButton(
                    icon = Icons.Rounded.Menu,
                    label = stringResource(R.string.tvr_action_menu),
                    onClick = { sendWithHaptic(RemoteKey.MENU) },
                )
                ControlIconButton(
                    icon = Icons.Rounded.NightlightRound,
                    label = stringResource(R.string.tvr_screen_off),
                    onClick = callbacks.onScreenOffAudio,
                )
                ControlIconButton(
                    icon = Icons.Rounded.Keyboard,
                    label = stringResource(R.string.tvr_action_keyboard),
                    onClick = { showKeyboard = true },
                )
            }
        }

        VolumePillRocker(
            enabled = volumeEnabled,
            tier = tier,
            onVolDown = { sendWithHaptic(RemoteKey.VOLUME_DOWN) },
            onMute = { sendWithHaptic(RemoteKey.VOLUME_MUTE, heavy = true) },
            onVolUp = { sendWithHaptic(RemoteKey.VOLUME_UP) },
        )
        if (!volumeEnabled) {
            Text(
                text = stringResource(R.string.tvr_hdmi_fixed_volume),
                color = FaserfDarkColors.TextMuted,
                fontSize = 11.sp,
            )
        }

        if (state.tclState.supported) {
            GlassSurface(
                tier = tier,
                shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                fill = FaserfDarkColors.Surface2,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ControlIconButton(
                        icon = Icons.Rounded.NightlightRound,
                        label = stringResource(R.string.tvr_tcl_audio_only),
                        tint = if (state.tclState.audioOnly) FaserfEcoAccents.App.accent else FaserfDarkColors.Text,
                        onClick = callbacks.onToggleTclAudioOnly,
                    )
                    ControlIconButton(
                        icon = Icons.Rounded.Tune,
                        label = stringResource(R.string.tvr_tcl_settings),
                        onClick = { callbacks.onOpenTclSettings("main") },
                    )
                    Text(
                        text = state.tclState.audioOutput?.replace('_', ' ')?.uppercase() ?: "AUTO",
                        color = FaserfDarkColors.TextMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        RemoteNowPlayingBar(
            state = state.nowPlaying,
            glassTier = tier,
            onSendKey = { sendWithHaptic(it) },
            onSearchYouTube = callbacks.onSearchYouTube,
            onOpenInMediaHub = callbacks.onOpenInMediaHub,
        )
        Spacer(Modifier.height(LocalBottomBarInsetDp.current + 12.dp))
    }

    if (showKeyboard) {
        Dialog(onDismissRequest = { showKeyboard = false }) {
            GlassSurface(
                tier = tier,
                shape = RoundedCornerShape(TvRemoteDesignTokens.SheetRadius),
                fill = FaserfDarkColors.Surface,
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(R.string.tvr_send_text_tv),
                        color = FaserfDarkColors.Text,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                    )
                    OutlinedTextField(
                        value = textDraft,
                        onValueChange = { textDraft = it },
                        placeholder = { Text(stringResource(R.string.tvr_send_text_hint)) },
                        singleLine = true,
                        shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = { showKeyboard = false }) { Text(stringResource(R.string.tvr_action_cancel)) }
                        Spacer(Modifier.size(6.dp))
                        Button(
                            onClick = {
                                if (textDraft.isNotBlank()) callbacks.onSendText(textDraft)
                                textDraft = ""
                                showKeyboard = false
                            },
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                        ) { Text(stringResource(R.string.tvr_action_send)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StreamingPillDock(pinned: List<StreamingPreset>, onLaunch: (StreamingPreset) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        pinned.forEach { preset ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                    .background(FaserfDarkColors.Surface2)
                    .faserfFocus(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                    .clickable { onLaunch(preset) }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(modifier = Modifier.size(8.dp).background(Color(preset.badgeColorHex), CircleShape))
                Text(
                    text = preset.name,
                    color = FaserfDarkColors.Text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ModeSegmentedPills(activeMode: InputPadMode, onModeChange: (InputPadMode) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(FaserfDarkColors.Surface, RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        InputPadMode.entries.forEach { mode ->
            val active = activeMode == mode
            val label = when (mode) {
                InputPadMode.DPAD -> stringResource(R.string.tvr_mode_dpad)
                InputPadMode.TOUCHPAD -> stringResource(R.string.tvr_mode_touchpad)
                InputPadMode.POINTER -> stringResource(R.string.tvr_mode_pointer)
                InputPadMode.GAMEPAD -> stringResource(R.string.tvr_mode_gamepad)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                    .background(if (active) FaserfEcoAccents.App.accent else Color.Transparent)
                    .faserfFocus(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                    .clickable { onModeChange(mode) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (active) FaserfDarkColors.Text else FaserfDarkColors.TextMuted,
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun ControlIconButton(
    icon: ImageVector,
    label: String,
    tint: Color = FaserfDarkColors.Text,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp).faserfFocus(CircleShape),
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
    }
}
