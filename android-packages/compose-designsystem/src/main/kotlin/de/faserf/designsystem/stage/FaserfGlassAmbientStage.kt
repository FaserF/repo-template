// SPDX-License-Identifier: MIT
package de.faserf.designsystem.stage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled

/** Visual aesthetic preset for Music & Media hubs. */
enum class FaserfMediaVisualLook {
    IMMERSIVE,
    CLASSIC_DARK,
}

/** Palette tokens matching the subtle glass ambient backdrop specification. */
object FaserfGlassAmbientTokens {
    val BaseTop = Color(0xFF070B14)
    val BaseMid = Color(0xFF0B1220)
    val BaseBottom = Color(0xFF090E1A)
    val ClassicDark = Color(0xFF0B0D12)
    val AmbientSkyGlow = Color(0x1638BDF8)
    val AmbientVioletGlow = Color(0x178B5CF6)
    val AmbientIndigoGlow = Color(0x1C1E3A8A)
    val ScrimTop = Color(0x48070B14)
    val ScrimMid = Color(0xB8090E1A)
    val ScrimBottom = Color(0xF0070B14)
}

/**
 * Pure dependency-free Subtle Glass Ambient stage with optional caller-supplied backdrop slot.
 * Respects OLED zero-glow mode and low-end TV glass tiers (skipping expensive blur).
 */
@Composable
fun FaserfGlassAmbientStage(
    modifier: Modifier = Modifier,
    backdropContent: (@Composable BoxScope.() -> Unit)? = null,
    accentPrimary: Color = MaterialTheme.colorScheme.primary,
    accentSecondary: Color = MaterialTheme.colorScheme.secondaryContainer,
    look: FaserfMediaVisualLook = FaserfMediaVisualLook.IMMERSIVE,
    content: @Composable BoxScope.() -> Unit,
) {
    val isOled = LocalFaserfIsOled.current
    val isDark = LocalFaserfIsDark.current
    val scheme = MaterialTheme.colorScheme
    val tier = LocalFaserfGlassTier.current
    val allowBlur = look == FaserfMediaVisualLook.IMMERSIVE &&
        (tier == FaserfGlassTier.ULTRA_LENS || tier == FaserfGlassTier.FROST_BLUR)

    val baseBrush = when {
        isOled && isDark -> Brush.verticalGradient(listOf(Color.Black, Color.Black))
        look == FaserfMediaVisualLook.CLASSIC_DARK && isDark ->
            Brush.verticalGradient(listOf(scheme.surfaceContainerLowest, scheme.background))
        else -> Brush.verticalGradient(
            listOf(
                scheme.background,
                scheme.surfaceContainerLowest,
                scheme.background,
            ),
        )
    }

    val scrimTop = scheme.background.copy(alpha = if (isDark) 0.45f else 0.72f)
    val scrimMid = scheme.background.copy(alpha = if (isDark) 0.76f else 0.86f)
    val scrimBottom = scheme.background.copy(alpha = if (isDark) 0.94f else 0.96f)

    Box(modifier = modifier.fillMaxSize().background(baseBrush)) {
        if (!(isOled && isDark) && look == FaserfMediaVisualLook.IMMERSIVE) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(accentPrimary.copy(alpha = if (isDark) 0.06f else 0.05f), Color.Transparent),
                            radius = 980f,
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                accentSecondary.copy(alpha = if (isDark) 0.08f else 0.12f),
                                Color.Transparent,
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
        }

        if (!(isOled && isDark) && backdropContent != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = if (look == FaserfMediaVisualLook.CLASSIC_DARK) 0.20f else if (isDark) 0.36f else 0.18f }
                    .let { if (allowBlur) it.blur(18.dp) else it },
                content = backdropContent,
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(listOf(scrimTop, scrimMid, scrimBottom)),
                    ),
            )
        }

        content()
    }
}
