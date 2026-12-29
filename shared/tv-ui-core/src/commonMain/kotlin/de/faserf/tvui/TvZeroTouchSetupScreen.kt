// SPDX-License-Identifier: MIT
package de.faserf.tvui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Account sync status pill displayed on the Zero-Touch QR Setup Screen. */
data class TvAccountSyncChip(
    val id: String,
    val label: String,
    val connected: Boolean = false,
)

/** Live state model for the split-screen Zero-Touch QR Setup Screen 1. */
data class TvZeroTouchSetupState(
    val deviceName: String = "Cevlon TV",
    val qrUrl: String = "",
    val pairingCode: String = "",
    val lanHintUrl: String = "",
    val statusText: String = "Scan with your phone to set up & sign in",
    val connectedUser: String? = null,
    val hadLocalRemoteInteraction: Boolean = false,
    val selectedModeWire: String = "cast_only",
    val language: String = "en",
    val syncedAccounts: List<TvAccountSyncChip> = listOf(
        TvAccountSyncChip("home_assistant", "Home Assistant"),
        TvAccountSyncChip("jellyfin", "Jellyfin / Emby"),
        TvAccountSyncChip("spotify", "Spotify"),
        TvAccountSyncChip("youtube", "YouTube"),
    ),
    val errorText: String? = null,
) {
    val isDe: Boolean get() = language.lowercase().startsWith("de")
}

/**
 * Split-screen Setup Screen 1 shared 1:1 across Android TV, Linux TV OS, HA Add-on HDMI & Windows TV Mode.
 *
 * Left column: crisp QR code + 6-char pairing code + LAN/Hub URL + live status.
 * Right column: Full TV vs Cast-Only mode selector cards + AccountSync status chips + auto-default notice.
 */
@Composable
fun TvZeroTouchSetupScreen(
    state: TvZeroTouchSetupState,
    onSelectMode: (String) -> Unit,
    onContinueWithRemote: () -> Unit,
    onRefreshQr: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDe = state.isDe
    val bgBrush = Brush.linearGradient(
        listOf(Color(0xFF060A13), Color(0xFF0E1A2D), Color(0xFF070B14)),
    )
    Box(modifier = modifier.fillMaxSize().background(bgBrush).padding(horizontal = 48.dp, vertical = 32.dp)) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Default.QrCode2, contentDescription = null, tint = TvColors.Accent, modifier = Modifier.size(28.dp))
                    Column {
                        Text(
                            text = if (isDe) "Willkommen bei ${state.deviceName}" else "Welcome to ${state.deviceName}",
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (isDe) {
                                "Einrichtung komplett per Smartphone — ohne Fernbedienung"
                            } else {
                                "Complete setup entirely from your phone — no remote needed"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFAAB7CA),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x337CB7FF))
                        .border(1.dp, Color(0x557CB7FF), RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = if (state.hadLocalRemoteInteraction) {
                            if (isDe) "Standard: TV-Launcher (Fernbedienung aktiv)" else "Default: Full TV (remote active)"
                        } else {
                            if (isDe) "Standard: Nur Cast (ohne Fernbedienung)" else "Default: Cast-Only (no remote)"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFFDCEBFF),
                    )
                }
            }

            // Main split content
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(40.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left: QR Card + Code
                Column(
                    modifier = Modifier
                        .weight(0.45f)
                        .clip(RoundedCornerShape(28.dp))
                        .background(Color(0x99121C2E))
                        .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(28.dp))
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    TvQrCodeCard(payload = state.qrUrl, size = 212.dp)
                    if (state.pairingCode.isNotBlank()) {
                        Text(
                            text = state.pairingCode,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 4.sp,
                            color = Color.White,
                        )
                    }
                    if (state.lanHintUrl.isNotBlank()) {
                        Text(
                            text = state.lanHintUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = TvColors.Accent,
                            maxLines = 1,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val dotColor = when {
                            !state.connectedUser.isNullOrBlank() -> Color(0xFF4ADE80)
                            !state.errorText.isNullOrBlank() -> Color(0xFFF87171)
                            else -> Color(0xFF60A5FA)
                        }
                        Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                        Text(
                            text = state.connectedUser?.let { if (isDe) "Verbunden als $it" else "Connected as $it" }
                                ?: state.errorText?.takeIf { it.isNotBlank() }
                                ?: state.statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFE5EDF9),
                        )
                    }
                }

                // Right: Mode Cards + AccountSync chips
                Column(
                    modifier = Modifier.weight(0.55f),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = if (isDe) "Betriebsmodus" else "Operating Mode",
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                    )
                    ModePreviewCard(
                        title = if (isDe) "Nur Cast (Chromecast Ambient)" else "Cast-Only (Chromecast Ambient)",
                        description = if (isDe) {
                            "Dauerhafter Bildschirmschoner mit Uhr & dezentem Hinweis. Alles per Handy steuern & casten."
                        } else {
                            "Permanent Ambient screensaver with clock & subtle hint. Control & cast everything from phone."
                        },
                        icon = Icons.Default.Cast,
                        selected = state.selectedModeWire == "cast_only",
                        badge = if (!state.hadLocalRemoteInteraction) { if (isDe) "Standard" else "Default" } else null,
                        onClick = { onSelectMode("cast_only") },
                    )
                    ModePreviewCard(
                        title = if (isDe) "Vollständiger TV-Launcher" else "Full TV Launcher",
                        description = if (isDe) {
                            "Komplettes Google-TV-Design mit Apps, Cinema, Musik, Home Assistant & Hermes."
                        } else {
                            "Complete Google TV interface with Apps, Cinema, Music, Home Assistant & Hermes."
                        },
                        icon = Icons.Default.Tv,
                        selected = state.selectedModeWire != "cast_only",
                        badge = if (state.hadLocalRemoteInteraction) { if (isDe) "Standard" else "Default" } else null,
                        onClick = { onSelectMode("full_tv") },
                    )

                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (isDe) "Automatische Konto-Synchronisation" else "Automatic Account Sync",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color(0xFFD5DFEE),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.syncedAccounts.forEach { chip ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (chip.connected) Color(0x2E22C55E) else Color(0x22FFFFFF))
                                    .border(1.dp, if (chip.connected) Color(0x664ADE80) else Color(0x22FFFFFF), RoundedCornerShape(999.dp))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (chip.connected) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color(0xFF4ADE80), modifier = Modifier.size(14.dp))
                                }
                                Text(chip.label, style = MaterialTheme.typography.labelSmall, color = Color(0xFFE9F0FB))
                            }
                        }
                    }
                    Text(
                        text = if (isDe) {
                            "Hinweis: Google/Spotify/YouTube in Cevlon werden automatisch synchronisiert. Geschlossene Drittanbieter-Apps bleiben systemseitig getrennt."
                        } else {
                            "Note: Launcher, HA, Jellyfin, Spotify & YouTube sync automatically. Closed third-party OS apps keep separate logins."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF8C9CB4),
                    )
                }
            }

            // Bottom action bar for optional remote interaction
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvFocusSurface(onClick = onContinueWithRemote, shape = RoundedCornerShape(12.dp)) {
                    Text(
                        text = if (isDe) "Mit Fernbedienung weiter" else "Continue with Remote",
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                TvFocusSurface(onClick = onRefreshQr, shape = RoundedCornerShape(12.dp)) {
                    Text(
                        text = if (isDe) "Neuer QR-Code" else "New QR Code",
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                Spacer(Modifier.weight(1f))
                TvFocusSurface(onClick = onSkip, shape = RoundedCornerShape(12.dp)) {
                    Text(
                        text = if (isDe) "Überspringen" else "Skip",
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun ModePreviewCard(
    title: String,
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    badge: String?,
    onClick: () -> Unit,
) {
    TvFocusSurface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) TvColors.Accent else Color(0x28FFFFFF),
                shape = RoundedCornerShape(18.dp),
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (selected) Color(0x337CB7FF) else Color(0x220F172A))
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(icon, contentDescription = null, tint = if (selected) TvColors.Accent else Color(0xFF9FB0C7), modifier = Modifier.size(28.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                    if (!badge.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0x447CB7FF))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(badge, fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Text(description, style = MaterialTheme.typography.bodySmall, color = Color(0xFFAAB7CA))
            }
            if (selected) {
                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = TvColors.Accent, modifier = Modifier.size(22.dp))
            }
        }
    }
}

/**
 * Final setup step shown when completing Setup with a remote control:
 * offers BOTH modes explicitly while highlighting the default (Full TV when remote was used).
 */
@Composable
fun TvFinalModeChoiceStep(
    selectedModeWire: String,
    hadLocalRemoteInteraction: Boolean,
    language: String = "en",
    onSelectMode: (String) -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDe = language.lowercase().startsWith("de")
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = if (isDe) "TV-Modus wählen (jederzeit änderbar)" else "Choose TV Mode (changeable anytime)",
            style = MaterialTheme.typography.headlineSmall,
            color = Color.White,
            fontWeight = FontWeight.Bold,
        )
        ModePreviewCard(
            title = if (isDe) "Vollständiger TV-Launcher" else "Full TV Launcher",
            description = if (isDe) "Apps, Medien, Home Assistant & Hermes direkt am TV." else "Apps, Media, Home Assistant & Hermes on TV.",
            icon = Icons.Default.Tv,
            selected = selectedModeWire != "cast_only",
            badge = if (hadLocalRemoteInteraction) { if (isDe) "Empfohlen" else "Recommended" } else null,
            onClick = { onSelectMode("full_tv") },
        )
        ModePreviewCard(
            title = if (isDe) "Nur Cast (Chromecast Ambient)" else "Cast-Only (Chromecast Ambient)",
            description = if (isDe) "Dauerhafter Bildschirmschoner mit dezentem Handy-Hinweis." else "Permanent Ambient screensaver with subtle phone hint.",
            icon = Icons.Default.Cast,
            selected = selectedModeWire == "cast_only",
            badge = if (!hadLocalRemoteInteraction) { if (isDe) "Empfohlen" else "Recommended" } else null,
            onClick = { onSelectMode("cast_only") },
        )
        Spacer(Modifier.width(4.dp))
        TvFocusSurface(onClick = onFinish, shape = RoundedCornerShape(12.dp)) {
            Text(
                text = if (isDe) "Einrichtung abschließen" else "Finish Setup",
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
