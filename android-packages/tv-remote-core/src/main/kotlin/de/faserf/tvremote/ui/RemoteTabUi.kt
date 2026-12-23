// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import de.faserf.tvremote.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.window.Dialog
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.tvremote.input.InputPadMode
import de.faserf.tvremote.input.RemoteNowPlayingBar
import de.faserf.tvremote.input.StreamingQuickDockRow
import de.faserf.tvremote.input.UhidPointerAndGamepad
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

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.pinnedStreaming.isNotEmpty()) {
            StreamingQuickDockRow(state.pinnedStreaming, tier, callbacks.onLaunchStreaming)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            InputPadMode.entries.forEach { mode ->
                val active = state.inputMode == mode
                GlassSurface(
                    modifier = Modifier
                        .weight(1f)
                        .faserfFocus(shape = RoundedCornerShape(12.dp))
                        .clickable { callbacks.onModeChange(mode) },
                    tier = tier,
                    shape = RoundedCornerShape(12.dp),
                    fill = if (active) FaserfEcoAccents.App.accent else FaserfDarkColors.Surface2,
                ) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text(mode.name, color = FaserfDarkColors.Text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        GlassSurface(tier = tier, shape = RoundedCornerShape(22.dp), fill = FaserfDarkColors.Surface) {
            when (state.inputMode) {
                InputPadMode.DPAD -> DpadCluster(callbacks.onSendKey, tier)
                InputPadMode.TOUCHPAD, InputPadMode.POINTER -> TouchpadSurface(state.inputMode, callbacks.onSendKey)
                InputPadMode.GAMEPAD -> GamepadSurface(callbacks.onSendKey, tier)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteKeyButton("Back", Modifier.weight(1f), tier) { callbacks.onSendKey(RemoteKey.BACK) }
            RemoteKeyButton("Home", Modifier.weight(1f), tier) { callbacks.onSendKey(RemoteKey.HOME) }
            RemoteKeyButton("Menu", Modifier.weight(1f), tier) { callbacks.onSendKey(RemoteKey.MENU) }
            RemoteKeyButton("Type", Modifier.weight(1f), tier) { showKeyboard = true }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteKeyButton("Vol-", Modifier.weight(1f), tier, enabled = volumeEnabled) { callbacks.onSendKey(RemoteKey.VOLUME_DOWN) }
            RemoteKeyButton("Mute", Modifier.weight(1f), tier, enabled = volumeEnabled) { callbacks.onSendKey(RemoteKey.VOLUME_MUTE) }
            RemoteKeyButton("Vol+", Modifier.weight(1f), tier, enabled = volumeEnabled) { callbacks.onSendKey(RemoteKey.VOLUME_UP) }
        }
        if (!volumeEnabled) {
            Text(
                "HDMI fixed volume detected — adjust volume on your TV or receiver.",
                color = FaserfDarkColors.TextMuted,
                fontSize = 11.sp,
            )
        }

        RemoteNowPlayingBar(
            state = state.nowPlaying,
            glassTier = tier,
            onSendKey = callbacks.onSendKey,
            onSearchYouTube = callbacks.onSearchYouTube,
            onOpenInMediaHub = callbacks.onOpenInMediaHub,
        )
    }

    if (showKeyboard) {
        Dialog(onDismissRequest = { showKeyboard = false }) {
            GlassSurface(tier = tier, shape = RoundedCornerShape(18.dp), fill = FaserfDarkColors.Surface) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.tvr_send_text_tv), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = textDraft,
                        onValueChange = { textDraft = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = { showKeyboard = false }) { Text(stringResource(R.string.tvr_action_cancel)) }
                        Button(onClick = {
                            callbacks.onSendText(textDraft)
                            textDraft = ""
                            showKeyboard = false
                        }) { Text(stringResource(R.string.tvr_action_send)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DpadCluster(onSendKey: (RemoteKey) -> Unit, tier: FaserfGlassTier) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RemoteKeyButton("▲", Modifier.fillMaxWidth(0.36f), tier) { onSendKey(RemoteKey.DPAD_UP) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteKeyButton("◀", Modifier.weight(1f), tier) { onSendKey(RemoteKey.DPAD_LEFT) }
            RemoteKeyButton("OK", Modifier.weight(1f), tier) { onSendKey(RemoteKey.DPAD_CENTER) }
            RemoteKeyButton("▶", Modifier.weight(1f), tier) { onSendKey(RemoteKey.DPAD_RIGHT) }
        }
        RemoteKeyButton("▼", Modifier.fillMaxWidth(0.36f), tier) { onSendKey(RemoteKey.DPAD_DOWN) }
    }
}

@Composable
private fun TouchpadSurface(mode: InputPadMode, onSendKey: (RemoteKey) -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(180.dp)
            .background(FaserfDarkColors.Surface2, RoundedCornerShape(22.dp))
            .clickable { onSendKey(RemoteKey.DPAD_CENTER) },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (mode == InputPadMode.POINTER) "Virtual Mouse (Tap / 2-finger scroll)" else "Touchpad Surface (Tap = OK)",
            color = FaserfDarkColors.TextMuted,
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun GamepadSurface(onSendKey: (RemoteKey) -> Unit, tier: FaserfGlassTier) {
    Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.tvr_classic_gamepad), color = FaserfDarkColors.TextMuted, fontSize = 11.sp)
        UhidPointerAndGamepad.NINTENDO_LAYOUT_BUTTONS.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { spec ->
                    RemoteKeyButton(spec.label, Modifier.weight(1f), tier) { onSendKey(spec.key) }
                }
            }
        }
    }
}

@Composable
private fun RemoteKeyButton(
    label: String,
    modifier: Modifier,
    tier: FaserfGlassTier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.faserfFocus(shape = RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}
