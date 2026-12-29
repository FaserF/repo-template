// SPDX-License-Identifier: MIT
package de.faserf.tvui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalDateTime

/** Compact quiet HA / system pill rendered in the ambient screensaver corner (max 3). */
data class TvAmbientPill(
    val id: String,
    val label: String,
    val accentHex: Long = 0xFF7CB7FF,
)

/** Unified state driving the Chromecast-style Ambient Screensaver on Android TV, Linux & HA Add-on. */
data class TvAmbientState(
    val deviceName: String = "Cevlon TV",
    val backdropUrl: String? = null,
    val mediaArtworkUrl: String? = null,
    val mediaTitle: String = "",
    val mediaArtist: String = "",
    val isMediaPlaying: Boolean = false,
    val weatherTempC: Int? = null,
    val weatherLabel: String = "",
    val clock24: Boolean = true,
    val language: String = "en",
    val companionHintUrl: String = "",
    val activeReceivers: List<String> = listOf("Cevlon Cast", "Spotify Connect", "YouTube", "DLNA"),
    val subtlePills: List<TvAmbientPill> = emptyList(),
    val dimPercent: Float = 0f,
    val showExitHint: Boolean = false,
) {
    val isDe: Boolean get() = language.lowercase().startsWith("de")
}

/**
 * Chromecast-style permanent Ambient Screensaver rendered identically via Compose across
 * Android TV, Linux TV OS (`cage`), HA Add-on HDMI, and Windows TV Mode.
 *
 * Shows full-bleed backdrop (or media cover art composite), large Google TV clock/date/weather,
 * up to 3 quiet HA status pills, progressive auto-dimming scrim, and a discreet phone-control hint.
 */
@Composable
fun TvAmbientScreensaver(
    state: TvAmbientState,
    onRequestExitCastOnly: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val bridge = LocalTvPlatformBridge.current
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            val delayMs = (60_000L - (System.currentTimeMillis() % 60_000L)).coerceAtLeast(1_000L)
            delay(delayMs)
        }
    }

    val shadow = remember {
        Shadow(color = Color.Black.copy(alpha = 0.85f), offset = Offset(0f, 3f), blurRadius = 16f)
    }
    val bottomGradient = remember {
        Brush.verticalGradient(
            0.0f to Color.Transparent,
            0.55f to Color(0x66020617),
            1.0f to Color(0xDC020617),
        )
    }
    val activeBackdrop = state.mediaArtworkUrl?.takeIf { state.isMediaPlaying && it.isNotBlank() }
        ?: state.backdropUrl?.takeIf { it.isNotBlank() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onPreviewKeyEvent { ev ->
                if (onRequestExitCastOnly != null &&
                    ev.type == KeyEventType.KeyDown &&
                    (ev.key == Key.Menu || ev.key == Key.Settings || ev.key == Key.Escape || ev.key == Key.Back)
                ) {
                    onRequestExitCastOnly()
                    true
                } else {
                    false
                }
            },
    ) {
        TvBackdropHost(imageModel = activeBackdrop, showScrims = true)
        Box(Modifier.fillMaxSize().background(bottomGradient))

        // Top-right quiet HA ambient pills (max 3)
        if (state.subtlePills.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(horizontal = 44.dp, vertical = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                state.subtlePills.take(3).forEach { pill ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0x660B1220))
                            .border(1.dp, Color(pill.accentHex).copy(alpha = 0.35f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = pill.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFFEAF0FA),
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // Bottom row: Left = Clock + Date + Weather (+ optional Now Playing chip); Right = Discreet phone hint
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 48.dp, vertical = 38.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AnimatedVisibility(visible = state.isMediaPlaying && state.mediaTitle.isNotBlank(), enter = fadeIn(), exit = fadeOut()) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0x7A0B1220))
                            .border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (!state.mediaArtworkUrl.isNullOrBlank()) {
                            bridge.AsyncImage(
                                model = state.mediaArtworkUrl,
                                contentDescription = null,
                                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)),
                                contentScale = ContentScale.Crop,
                                fallback = { Icon(Icons.Default.MusicNote, contentDescription = null, tint = TvColors.Accent) },
                            )
                        } else {
                            Icon(Icons.Default.MusicNote, contentDescription = null, tint = TvColors.Accent, modifier = Modifier.size(24.dp))
                        }
                        Column {
                            Text(state.mediaTitle, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (state.mediaArtist.isNotBlank()) {
                                Text(state.mediaArtist, style = MaterialTheme.typography.bodySmall, color = Color(0xFFC2CFE2), maxLines = 1)
                            }
                        }
                    }
                }

                Text(
                    text = bridge.formatTime(state.clock24, now),
                    style = TextStyle(
                        color = Color.White,
                        fontSize = 72.sp,
                        lineHeight = 76.sp,
                        fontWeight = FontWeight.Light,
                        letterSpacing = (-2.0).sp,
                        shadow = shadow,
                    ),
                    maxLines = 1,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = bridge.formatDate(state.language, now),
                        style = TextStyle(color = Color(0xFFE7EEF8), fontSize = 18.sp, fontWeight = FontWeight.Medium, shadow = shadow),
                    )
                    if (state.weatherTempC != null) {
                        Text(
                            text = "· ${state.weatherTempC}°C ${state.weatherLabel}".trim(),
                            style = TextStyle(color = TvColors.Accent, fontSize = 18.sp, fontWeight = FontWeight.Medium, shadow = shadow),
                        )
                    }
                }
            }

            // Discreet Chromecast-style phone control & cast hint
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0x520B1220))
                    .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(18.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Cast, contentDescription = null, tint = Color(0xCCFFFFFF), modifier = Modifier.size(16.dp))
                    Icon(Icons.Default.Smartphone, contentDescription = null, tint = Color(0xCCFFFFFF), modifier = Modifier.size(15.dp))
                    Text(
                        text = if (state.isDe) {
                            "Per Handy casten & steuern · ${state.deviceName}"
                        } else {
                            "Cast & control from phone · ${state.deviceName}"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = Color(0xE0FFFFFF),
                        fontWeight = FontWeight.Medium,
                    )
                }
                val hintLine = buildList {
                    if (state.activeReceivers.isNotEmpty()) add(state.activeReceivers.take(4).joinToString(" · "))
                    if (state.companionHintUrl.isNotBlank()) add(state.companionHintUrl)
                }.joinToString("  |  ")
                if (hintLine.isNotBlank()) {
                    Text(
                        text = hintLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFA8B7CC),
                        maxLines = 1,
                    )
                }
                if (state.showExitHint) {
                    Text(
                        text = if (state.isDe) "Zurück/Menü für Einstellungen" else "Press Back/Menu for Settings",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0x88AAB7CA),
                    )
                }
            }
        }

        // Progressive auto-dimming overlay for OLED/power-saving
        val clampedDim = state.dimPercent.coerceIn(0f, 0.78f)
        if (clampedDim > 0f) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = clampedDim)))
        }
    }
}
