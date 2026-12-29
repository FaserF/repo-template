// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Constraint-safe square hero artwork container (`min(maxWidth * widthFraction, maxHeight)`)
 * so album/cover art never overflows into top controls or track titles on compact screens.
 */
@Composable
fun FaserfConstrainedHeroArtwork(
    modifier: Modifier = Modifier,
    widthFraction: Float = 0.88f,
    verticalPadding: Dp = 12.dp,
    minSide: Dp = 120.dp,
    artworkModifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    BoxWithConstraints(
        modifier = modifier
            .padding(vertical = verticalPadding)
            .clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        val candidate = minOf(maxWidth * widthFraction.coerceIn(0.4f, 1.0f), maxHeight)
        val side = candidate.coerceAtLeast(minSide).coerceAtMost(maxHeight.coerceAtLeast(0.dp))
        Box(
            modifier = Modifier
                .size(side)
                .then(artworkModifier),
            content = content,
        )
    }
}
