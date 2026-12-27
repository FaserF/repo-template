// SPDX-License-Identifier: MIT
package de.faserf.designsystem.shell

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Animated two-stage bottom bar motion snapshot shared across floating pill bars. */
@Immutable
internal data class BottomBarStageMotion(
    val stage: FaserfBottomBarStage,
    val barHeight: Dp,
    val orbSize: Dp,
    val pillAlpha: Float,
    val pillScale: Float,
    val pillTranslationYPx: Float,
    val aboveSlotOffsetYPx: Float,
    val aboveSlotAlpha: Float,
    val isInteractive: Boolean,
    val showLabels: Boolean,
)

@Composable
internal fun rememberBottomBarStageMotion(
    stage: FaserfBottomBarStage,
    expandedBarHeight: Dp,
    expandedOrbSize: Dp,
    aboveSlotSpacing: Dp,
    hideAboveBarOnScroll: Boolean,
    reducedMotion: Boolean,
): BottomBarStageMotion {
    val density = LocalDensity.current
    val compactBarHeight = 46.dp
    val spatialSpecDp = if (reducedMotion) {
        tween<Dp>(durationMillis = 160)
    } else {
        spring<Dp>(dampingRatio = 0.80f, stiffness = 360f)
    }
    val spatialSpecFloat = if (reducedMotion) {
        tween<Float>(durationMillis = 160)
    } else {
        spring<Float>(dampingRatio = 0.80f, stiffness = 360f)
    }

    val targetBarHeight = when {
        reducedMotion -> expandedBarHeight
        stage == FaserfBottomBarStage.EXPANDED -> expandedBarHeight
        else -> compactBarHeight
    }
    val barHeight by animateDpAsState(
        targetValue = targetBarHeight,
        animationSpec = spatialSpecDp,
        label = "bb_bar_height",
    )

    val targetOrbSize = when {
        reducedMotion -> expandedOrbSize
        stage == FaserfBottomBarStage.EXPANDED -> expandedOrbSize
        else -> 44.dp
    }
    val orbSize by animateDpAsState(
        targetValue = targetOrbSize,
        animationSpec = spatialSpecDp,
        label = "bb_orb_size",
    )

    val targetAlpha = when (stage) {
        FaserfBottomBarStage.EXPANDED -> 1f
        FaserfBottomBarStage.COMPACT -> 0.90f
        FaserfBottomBarStage.HIDDEN -> 0f
    }
    val pillAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = if (stage == FaserfBottomBarStage.HIDDEN) 200 else 240),
        label = "bb_pill_alpha",
    )

    val targetScale = when {
        reducedMotion -> 1f
        stage == FaserfBottomBarStage.EXPANDED -> 1f
        stage == FaserfBottomBarStage.COMPACT -> 0.96f
        else -> 0.92f
    }
    val pillScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spatialSpecFloat,
        label = "bb_pill_scale",
    )

    val targetTranslationYPx = with(density) {
        when {
            reducedMotion -> 0f
            stage == FaserfBottomBarStage.EXPANDED -> 0f
            stage == FaserfBottomBarStage.COMPACT -> 4.dp.toPx()
            else -> 72.dp.toPx()
        }
    }
    val pillTranslationYPx by animateFloatAsState(
        targetValue = targetTranslationYPx,
        animationSpec = spatialSpecFloat,
        label = "bb_pill_ty",
    )

    val targetAboveOffsetYPx = with(density) {
        if (hideAboveBarOnScroll) {
            targetTranslationYPx
        } else {
            when {
                reducedMotion -> 0f
                stage == FaserfBottomBarStage.EXPANDED -> 0f
                stage == FaserfBottomBarStage.COMPACT -> (expandedBarHeight - compactBarHeight).toPx()
                else -> (expandedBarHeight + aboveSlotSpacing).toPx()
            }
        }
    }
    val aboveSlotOffsetYPx by animateFloatAsState(
        targetValue = targetAboveOffsetYPx,
        animationSpec = spatialSpecFloat,
        label = "bb_above_ty",
    )
    val aboveSlotAlpha = if (hideAboveBarOnScroll) pillAlpha else 1f

    return BottomBarStageMotion(
        stage = stage,
        barHeight = barHeight,
        orbSize = orbSize,
        pillAlpha = pillAlpha,
        pillScale = pillScale,
        pillTranslationYPx = pillTranslationYPx,
        aboveSlotOffsetYPx = aboveSlotOffsetYPx,
        aboveSlotAlpha = aboveSlotAlpha,
        isInteractive = stage != FaserfBottomBarStage.HIDDEN,
        showLabels = stage == FaserfBottomBarStage.EXPANDED,
    )
}
