// SPDX-License-Identifier: MIT
package de.faserf.designsystem.motion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import de.faserf.tokens.FaserfMotionMode
import de.faserf.tokens.FaserfQolMotionMath

/**
 * Per-character vertical rolling odometer text for scores, badge counts, timers, and volumes.
 * Rolls up on increment, down on decrement, and swaps instantly when reduced motion is active.
 */
@Composable
fun RollingNumberText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current,
    mode: FaserfMotionMode = rememberEffectiveMotionMode(),
) {
    var previousText by remember { mutableStateOf(text) }
    val prevSnapshot = previousText
    SideEffect { previousText = text }

    if (!FaserfMotionMode.allowsFunctionalFeedback(mode)) {
        Text(text = text, modifier = modifier, color = color, style = style, maxLines = 1)
        return
    }

    Row(modifier = modifier) {
        text.forEachIndexed { idx, ch ->
            val prevCh = prevSnapshot.getOrNull(prevSnapshot.length - (text.length - idx)) ?: ch
            val dir = FaserfQolMotionMath.digitRollDirection(prevCh, ch)
            AnimatedContent(
                targetState = ch,
                transitionSpec = {
                    val spec = if (mode == FaserfMotionMode.FULL) {
                        spring<IntOffset>(dampingRatio = 0.70f, stiffness = 560f)
                    } else {
                        FaserfMotion.fastTween<IntOffset>()
                    }
                    val sign = if (dir >= 0) 1 else -1
                    (slideInVertically(spec) { h -> sign * h } + fadeIn(tween(120))) togetherWith
                        (slideOutVertically(spec) { h -> -sign * h } + fadeOut(tween(90)))
                },
                label = "rolling_digit_$idx",
            ) { digit ->
                Text(
                    text = digit.toString(),
                    color = color,
                    style = style,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Spring scale+fade morphing icon for copy/save/favorite/toggle confirmation feedback. */
@Composable
fun ConfirmActionIcon(
    confirmed: Boolean,
    defaultIcon: ImageVector,
    confirmedIcon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    defaultTint: Color = Color.Unspecified,
    confirmedTint: Color = Color(0xFF34D399),
    size: Dp = 20.dp,
    mode: FaserfMotionMode = rememberEffectiveMotionMode(),
) {
    val tint by animateColorAsState(
        targetValue = if (confirmed) confirmedTint else defaultTint,
        animationSpec = if (mode == FaserfMotionMode.REDUCED) snap() else FaserfMotion.fastTween(),
        label = "confirm_action_tint",
    )
    AnimatedContent(
        targetState = confirmed,
        transitionSpec = {
            if (!FaserfMotionMode.allowsFunctionalFeedback(mode)) {
                fadeIn(snap()) togetherWith fadeOut(snap())
            } else {
                val popSpec = if (mode == FaserfMotionMode.FULL) {
                    spring<Float>(dampingRatio = 0.52f, stiffness = 540f)
                } else {
                    FaserfMotion.fastTween()
                }
                (scaleIn(popSpec, initialScale = 0.6f) + fadeIn(tween(110))) togetherWith
                    (scaleOut(tween(90), targetScale = 0.7f) + fadeOut(tween(90)))
            }
        },
        modifier = modifier,
        label = "confirm_action_icon",
    ) { isConfirmed ->
        Icon(
            imageVector = if (isConfirmed) confirmedIcon else defaultIcon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(size),
        )
    }
}

/** Spring scale+fade clear (`X`) button for search bars and text inputs. */
@Composable
fun AnimatedClearButton(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "Clear",
    tint: Color = Color.Unspecified,
    iconSize: Dp = 18.dp,
    mode: FaserfMotionMode = rememberEffectiveMotionMode(),
) {
    val functional = FaserfMotionMode.allowsFunctionalFeedback(mode)
    AnimatedVisibility(
        visible = visible,
        enter = if (!functional) {
            fadeIn(snap())
        } else {
            scaleIn(spring(dampingRatio = 0.60f, stiffness = 620f), initialScale = 0.5f) + fadeIn(tween(110))
        },
        exit = if (!functional) {
            fadeOut(snap())
        } else {
            scaleOut(tween(100), targetScale = 0.5f) + fadeOut(tween(100))
        },
        modifier = modifier,
    ) {
        IconButton(onClick = onClick) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/** Smooth shimmer-to-content crossfade; swaps immediately when ambient motion is disabled. */
@Composable
fun SmoothContentCrossfade(
    loading: Boolean,
    skeleton: @Composable () -> Unit,
    content: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    allowAmbient: Boolean = rememberAllowsAmbientMotion(),
) {
    AnimatedContent(
        targetState = loading,
        transitionSpec = {
            if (!allowAmbient) {
                fadeIn(snap()) togetherWith fadeOut(snap())
            } else {
                fadeIn(tween(220, easing = FaserfMotion.EaseEmphasized)) togetherWith
                    fadeOut(tween(160, easing = FaserfMotion.EaseStandard))
            }
        },
        modifier = modifier,
        label = "smooth_content_crossfade",
    ) { isLoading ->
        if (isLoading) skeleton() else content()
    }
}
