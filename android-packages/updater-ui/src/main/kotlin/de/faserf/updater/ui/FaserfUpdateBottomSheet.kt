// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled
import kotlinx.coroutines.launch

/**
 * Repo-template translucent swipe-to-dismiss bottom sheet for Phone update modals.
 *
 * - Renders a soft tonal gradient scrim over the live app above the sheet so the user sees
 *   content peeking through behind the top edge, fading dynamically as the sheet is dragged down.
 * - Supports true swipe-down-to-dismiss both on the top drag handle/header AND via nested
 *   scroll handoff once inner content is scrolled back to the top.
 */
@Composable
internal fun FaserfUpdateBottomSheet(
    canDismiss: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    topPeekPadding: Dp = 56.dp,
    maxHeight: Dp = 760.dp,
    headerContent: @Composable ColumnScope.() -> Unit,
    scrollContent: @Composable ColumnScope.() -> Unit,
    footerContent: @Composable ColumnScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissThresholdPx = remember(density) { with(density) { 120.dp.toPx() } }
    val dismissVelocityPx = remember(density) { with(density) { 900.dp.toPx() } }
    val offsetY = remember { Animatable(0f) }
    var sheetHeightPx by remember { mutableFloatStateOf(with(density) { 640.dp.toPx() }) }
    val dragProgress by remember {
        derivedStateOf { (offsetY.value / dismissThresholdPx.coerceAtLeast(1f)).coerceIn(0f, 1f) }
    }

    val isDark = LocalFaserfIsDark.current
    val isOled = LocalFaserfIsOled.current
    val glassTier = LocalFaserfGlassTier.current
    val scheme = MaterialTheme.colorScheme
    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val sheetFill = if (isDark && isOled) {
        scheme.surfaceContainerLow
    } else {
        FaserfGlass.fillFor(glassTier, isDark, isOled).copy(alpha = 0.94f)
    }
    val topHairline = FaserfGlass.hairlineFor(isDark, isOled)

    fun animateDismiss() {
        if (!canDismiss) return
        scope.launch {
            offsetY.animateTo(
                targetValue = sheetHeightPx.coerceAtLeast(dismissThresholdPx * 4f),
                animationSpec = tween(durationMillis = 190),
            )
            onDismiss()
        }
    }

    fun settleAfterRelease(velocityY: Float) {
        if (!canDismiss) {
            scope.launch { offsetY.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 420f)) }
            return
        }
        if (offsetY.value >= dismissThresholdPx || velocityY >= dismissVelocityPx) {
            animateDismiss()
        } else {
            scope.launch {
                offsetY.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
                )
            }
        }
    }

    val nestedScroll = remember(canDismiss, dismissThresholdPx, dismissVelocityPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!canDismiss || source != NestedScrollSource.UserInput) return Offset.Zero
                val delta = available.y
                if (delta < 0f && offsetY.value > 0f) {
                    val consumed = delta.coerceAtLeast(-offsetY.value)
                    scope.launch { offsetY.snapTo((offsetY.value + consumed).coerceAtLeast(0f)) }
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!canDismiss || source != NestedScrollSource.UserInput) return Offset.Zero
                val delta = available.y
                if (delta > 0f) {
                    val next = (offsetY.value + delta).coerceAtLeast(0f)
                    scope.launch { offsetY.snapTo(next) }
                    return Offset(0f, delta)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (offsetY.value > 0f) {
                    settleAfterRelease(available.y)
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (offsetY.value > 0f) {
                    settleAfterRelease(available.y)
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    val handleDraggable = rememberDraggableState { delta ->
        if (!canDismiss) return@rememberDraggableState
        val next = (offsetY.value + delta).coerceAtLeast(0f)
        scope.launch { offsetY.snapTo(next) }
    }

    val dismissLabel = stringResource(R.string.update_sheet_swipe_dismiss)
    val scrimTint = if (isDark) Color.Black else scheme.scrim
    val scrimAlphaScale = (1f - dragProgress * 0.65f).coerceIn(0.25f, 1f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0.0f to scrimTint.copy(alpha = 0.24f * scrimAlphaScale),
                    0.35f to scrimTint.copy(alpha = 0.42f * scrimAlphaScale),
                    1.0f to scrimTint.copy(alpha = 0.62f * scrimAlphaScale),
                ),
            )
            .clickable(
                enabled = canDismiss,
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = ::animateDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            shape = sheetShape,
            color = sheetFill,
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = topPeekPadding)
                .heightIn(max = maxHeight)
                .onSizeChanged { sheetHeightPx = it.height.toFloat() }
                .graphicsLayer { translationY = offsetY.value }
                .border(width = 1.dp, color = topHairline, shape = sheetShape)
                .nestedScroll(nestedScroll)
                .clickable(
                    enabled = false,
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                ) {},
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = handleDraggable,
                            enabled = canDismiss,
                            onDragStopped = { velocity -> settleAfterRelease(velocity) },
                        ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width((38f + dragProgress * 14f).dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                scheme.onSurfaceVariant.copy(
                                    alpha = if (canDismiss) 0.46f + dragProgress * 0.34f else 0.22f,
                                ),
                            )
                            .semantics { contentDescription = dismissLabel },
                    )
                    headerContent()
                }
                Column(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = scrollContent,
                )
                footerContent()
            }
        }
    }
}
