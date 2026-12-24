// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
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
