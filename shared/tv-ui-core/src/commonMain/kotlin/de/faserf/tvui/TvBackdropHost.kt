// SPDX-License-Identifier: MIT
package de.faserf.tvui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale

/**
 * Full-bleed double-buffered wallpaper & dynamic artwork backdrop host mirroring
 * Android TV `LauncherBackdropHost` (450 ms EaseOutCubic crossfade + exact scrims).
 */
@Composable
fun TvBackdropHost(
    imageModel: String?,
    modifier: Modifier = Modifier,
    showScrims: Boolean = true,
    subTabScrimAlpha: Float = 0f,
) {
    val bridge = LocalTvPlatformBridge.current
    val fallbackBrush = remember {
        Brush.linearGradient(
            listOf(Color(0xFF060A12), Color(0xFF0F1B2E), Color(0xFF050810)),
        )
    }
    val verticalScrim = remember {
        Brush.verticalGradient(
            0.0f to Color(0xB0020617),
            0.18f to Color(0x22020617),
            0.40f to Color(0x28020617),
            0.62f to Color(0xC8020617),
            1.0f to Color(0xF5020617),
        )
    }
    val horizontalScrim = remember {
        Brush.horizontalGradient(
            0.0f to Color(0xB8020617),
            0.45f to Color(0x38020617),
            1.0f to Color(0x48020617),
        )
    }
    Box(modifier = modifier.fillMaxSize().background(fallbackBrush)) {
        Crossfade(
            targetState = imageModel,
            animationSpec = tween(durationMillis = 450, easing = EaseOutCubic),
            label = "tv-backdrop",
        ) { target ->
            bridge.AsyncImage(
                model = target,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                fallback = { Box(Modifier.fillMaxSize().background(fallbackBrush)) },
            )
        }
        if (showScrims) {
            Box(Modifier.fillMaxSize().background(verticalScrim))
            Box(Modifier.fillMaxSize().background(horizontalScrim))
        }
        if (subTabScrimAlpha > 0f) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = subTabScrimAlpha)))
        }
    }
}
