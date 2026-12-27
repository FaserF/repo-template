// SPDX-License-Identifier: MIT
package de.faserf.tvui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Platform hooks supplied by Android TV (Coil + BackHandler) or Desktop (Skiko + Key Back). */
interface TvPlatformBridge {
    @Composable
    fun AsyncImage(
        model: String?,
        contentDescription: String?,
        modifier: Modifier,
        contentScale: ContentScale,
        fallback: @Composable () -> Unit,
    ) {
        Box(modifier = modifier.background(Color(0xFF0E1420))) { fallback() }
    }

    @Composable
    fun BackHandler(enabled: Boolean, onBack: () -> Unit) {}

    fun formatTime(clock24: Boolean, now: LocalDateTime): String =
        now.format(DateTimeFormatter.ofPattern(if (clock24) "HH:mm" else "h:mm"))

    fun formatDate(language: String, now: LocalDateTime): String {
        val locale = if (language.startsWith("de", true)) Locale.GERMAN else Locale.ENGLISH
        return now.format(DateTimeFormatter.ofPattern("EEE d MMM", locale))
    }

    fun onNavigationTick() {}
}

object DefaultTvPlatformBridge : TvPlatformBridge

val LocalTvPlatformBridge = staticCompositionLocalOf<TvPlatformBridge> { DefaultTvPlatformBridge }
