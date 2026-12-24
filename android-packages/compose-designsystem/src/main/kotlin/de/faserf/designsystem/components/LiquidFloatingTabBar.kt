package de.faserf.designsystem.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.faserfLiquidGlass
import kotlin.math.abs

/**
 * Pure physics calculator for `LiquidFloatingTabBar` sibling repulsion (`1.019f`, `380ms` EaseOutQuint)
 * and `GlassPillMotion` lift/squash (`9.dp`, `d=0.72, k=320`).
 */
object NavBarRepulsionMath {
    val EaseOutQuint = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
    const val REPULSION_SCALE = 1.019f
    const val REPULSION_MS = 380

    fun itemScale(index: Int, activeIndex: Int, isDragging: Boolean): Float = when {
        index == activeIndex && isDragging -> 1.045f
        index == activeIndex -> 1.02f
        abs(index - activeIndex) == 1 && isDragging -> REPULSION_SCALE
        else -> 1.0f
    }

    fun pillSquashX(velocityFraction: Float): Float = 1f + (abs(velocityFraction).coerceIn(0f, 1f) * 0.08f)
}

@Composable
fun <T> LiquidFloatingTabBar(
    items: List<T>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    tier: FaserfGlassTier,
    modifier: Modifier = Modifier,
    isFlat: Boolean = false,
    isDragging: Boolean = false,
    itemContent: @Composable (item: T, selected: Boolean) -> Unit,
) {
    val liftDp by animateDpAsState(
        targetValue = if (isFlat) 0.dp else 9.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 320f),
        label = "tab_bar_lift",
    )
    val barShape = RoundedCornerShape(999.dp)
    val barFill = MaterialTheme.colorScheme.surfaceContainerHigh
    val focusAccent = MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .offset(y = -liftDp)
            .height(58.dp)
            .faserfLiquidGlass(
                tier = if (isFlat) FaserfGlassTier.TV_TONAL_GLASS else tier,
                depthDp = 72f,
                shape = barShape,
                baseFill = barFill,
            ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { idx, item ->
                val isSelected = idx == selectedIndex
                val targetScale = NavBarRepulsionMath.itemScale(
                    index = idx,
                    activeIndex = selectedIndex,
                    isDragging = isDragging,
                )
                val scale by animateFloatAsState(
                    targetValue = targetScale,
                    animationSpec = tween(
                        durationMillis = NavBarRepulsionMath.REPULSION_MS,
                        easing = NavBarRepulsionMath.EaseOutQuint,
                    ),
                    label = "tab_item_scale_$idx",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .faserfFocus(
                            shape = barShape,
                            accent = focusAccent,
                            borderWidth = 2.dp,
                            focusedScale = 1.03f,
                        )
                        .semantics { selected = isSelected }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                        ) { onSelect(idx) },
                    contentAlignment = Alignment.Center,
                ) {
                    itemContent(item, isSelected)
                }
            }
        }
    }
}
