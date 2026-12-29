// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import de.faserf.designsystem.tokens.FaserfTheme

/**
 * Full-screen dark overlay container that guarantees [FaserfTheme] tokens,
 * safe-drawing insets, and IME keyboard padding for overlay hosts.
 */
@Composable
fun FaserfOverlayContainer(
    modifier: Modifier = Modifier,
    applySafeInsets: Boolean = true,
    applyImePadding: Boolean = true,
    backgroundColor: Color = Color(0xFF090D16),
    content: @Composable BoxScope.() -> Unit,
) {
    FaserfTheme(darkTheme = true) {
        val baseModifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
            .let { if (applySafeInsets) it.windowInsetsPadding(WindowInsets.safeDrawing) else it }
            .let { if (applyImePadding) it.imePadding() else it }

        Box(modifier = baseModifier, content = content)
    }
}

/**
 * Centralized animated modal backdrop scrim + content transition so floating menus,
 * popups, and bottom sheets enter/exit smoothly without bleeding over translucent drawers.
 */
@Composable
fun FaserfModalOverlayScrim(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    scrimAlpha: Float = 0.48f,
    contentAlignment: Alignment = Alignment.BottomCenter,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(150)),
        modifier = modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrimAlpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = contentAlignment,
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = fadeIn(tween(180)) +
                    scaleIn(initialScale = 0.94f, animationSpec = tween(200)) +
                    slideInVertically(initialOffsetY = { it / 10 }, animationSpec = tween(200)),
                exit = fadeOut(tween(140)) +
                    scaleOut(targetScale = 0.95f, animationSpec = tween(140)) +
                    slideOutVertically(targetOffsetY = { it / 12 }, animationSpec = tween(140)),
            ) {
                content()
            }
        }
    }
}
