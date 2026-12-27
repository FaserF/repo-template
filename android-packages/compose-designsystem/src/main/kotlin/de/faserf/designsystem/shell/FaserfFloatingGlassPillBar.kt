// SPDX-License-Identifier: MIT
package de.faserf.designsystem.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.components.FloatingPillItem
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.glass.faserfGlassFill
import de.faserf.designsystem.motion.FaserfTransitions
import de.faserf.designsystem.motion.pressScale
import de.faserf.designsystem.motion.rememberHapticClick
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled
import kotlin.math.roundToInt

/**
 * Unified floating liquid-glass pill navigation bar for Android Mobile, Tablet, and TV.
 * - Spring-animated refractive glass active lens
 * - Horizontal drag-scrubbing with haptic boundary ticks (touch)
 * - Optional detached circular trailing action/search orb
 * - Optional [abovePillSlot] (floating mini-player or composer)
 * - Smooth two-stage iOS 26 scroll-reactive auto-minimize & fade via [chromeState]
 */
@Composable
fun FaserfFloatingGlassPillBar(
    items: List<FloatingPillItem>,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
    trailingOrb: FaserfPillActionOrb? = null,
    chromeState: FaserfImmersiveChromeState? = LocalFaserfImmersiveChrome.current,
    abovePillSlot: (@Composable () -> Unit)? = null,
    hideAboveBarOnScroll: Boolean = false,
) {
    if (items.isEmpty()) return
    val isDark = LocalFaserfIsDark.current
    val isOled = LocalFaserfIsOled.current
    val tier = LocalFaserfGlassTier.current
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val reducedMotion = remember(context) { isFaserfReducedMotionEnabled(context) }
    val borderColor = FaserfGlass.hairlineFor(isDark, isOled)
    val accent = MaterialTheme.colorScheme.primary
    val stage = if (isTv) {
        FaserfBottomBarStage.EXPANDED
    } else {
        chromeState?.stage ?: FaserfBottomBarStage.EXPANDED
    }
    val expandedBarHeight = if (isTv) 58.dp else 62.dp
    val expandedOrbSize = if (isTv) 54.dp else 56.dp
    val motion = rememberBottomBarStageMotion(
        stage = stage,
        expandedBarHeight = expandedBarHeight,
        expandedOrbSize = expandedOrbSize,
        aboveSlotSpacing = 8.dp,
        hideAboveBarOnScroll = hideAboveBarOnScroll,
        reducedMotion = reducedMotion,
    )
    val isCompact = stage == FaserfBottomBarStage.COMPACT

    val slots = remember { mutableStateMapOf<Int, IntRange>() }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var barWidthPx by remember { mutableFloatStateOf(1f) }
    var dragVelocity by remember { mutableFloatStateOf(0f) }

    val selectedIdx = items.indexOfFirst { it.selected }.coerceAtLeast(0)
    val activeIdx = if (dragIndex in items.indices) dragIndex else selectedIdx
    val isDragging = dragIndex in items.indices

    val lensScaleX by animateFloatAsState(
        targetValue = if (isDragging) FloatingPillMinimizePolicy.lensStretchX(dragVelocity) else 1f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 420f),
        label = "floating_lens_sx",
    )
    val lensScaleY by animateFloatAsState(
        targetValue = if (isDragging) 1.07f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 400f),
        label = "floating_lens_sy",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (!isTv) {
                    Modifier.windowInsetsPadding(
                        WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    )
                } else {
                    Modifier
                },
            )
            .padding(
                horizontal = if (isTv) 36.dp else 14.dp,
                vertical = 10.dp,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (abovePillSlot != null) {
            Box(
                modifier = Modifier
                    .widthIn(max = if (isTv) 680.dp else 540.dp)
                    .fillMaxWidth()
                    .offset { IntOffset(0, motion.aboveSlotOffsetYPx.roundToInt()) }
                    .graphicsLayer { alpha = motion.aboveSlotAlpha }
                    .focusProperties { canFocus = !hideAboveBarOnScroll || motion.isInteractive }
                    .focusGroup(),
            ) {
                abovePillSlot()
            }
        }

        // Fixed outer height prevents FloatingBarsLayout re-subcomposition & inset jitter during scroll.
        Box(
            modifier = Modifier
                .widthIn(max = if (isTv) 780.dp else 540.dp)
                .fillMaxWidth()
                .height(expandedBarHeight),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        translationY = motion.pillTranslationYPx
                        alpha = motion.pillAlpha
                        scaleX = motion.pillScale
                        scaleY = motion.pillScale
                    }
                    .focusProperties { canFocus = motion.isInteractive },
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f, fill = true)
                        .height(motion.barHeight)
                        .onPlaced { barWidthPx = it.size.width.toFloat().coerceAtLeast(1f) }
                        .faserfGlassFill(shape = CircleShape, tier = tier, tintAlpha = if (isDark) 0.66f else 0.78f)
                        .then(
                            if (!isTv && motion.isInteractive && items.size >= 2) {
                                Modifier.pointerInput(items, isTv, motion.isInteractive) {
                                    detectHorizontalDragGestures(
                                        onDragStart = { offset ->
                                            chromeState?.reveal()
                                            dragIndex = FloatingPillMinimizePolicy.indexForDragX(offset.x, barWidthPx, items.size)
                                        },
                                        onDragEnd = {
                                            if (dragIndex in items.indices) {
                                                items[dragIndex].onClick()
                                            }
                                            dragIndex = -1
                                            dragVelocity = 0f
                                        },
                                        onDragCancel = {
                                            dragIndex = -1
                                            dragVelocity = 0f
                                        },
                                        onHorizontalDrag = { change, dragAmount ->
                                            change.consume()
                                            dragVelocity = (dragAmount / 24f).coerceIn(-1f, 1f)
                                            val next = FloatingPillMinimizePolicy.indexForDragX(change.position.x, barWidthPx, items.size)
                                            if (next != dragIndex) {
                                                dragIndex = next
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        },
                                    )
                                }
                            } else {
                                Modifier
                            },
                        ),
                    shape = CircleShape,
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, borderColor),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp),
                    ) {
                        val activeSpan = slots[activeIdx]
                        if (activeSpan != null) {
                            val density = LocalDensity.current
                            val leftPx by animateFloatAsState(
                                activeSpan.first.toFloat(),
                                FaserfTransitions.listSpring(dampingRatio = 0.74f),
                                label = "floating_lens_left",
                            )
                            val widthPx by animateFloatAsState(
                                (activeSpan.last + 1 - activeSpan.first).coerceAtLeast(1).toFloat(),
                                FaserfTransitions.listSpring(dampingRatio = 0.74f),
                                label = "floating_lens_width",
                            )
                            Box(
                                modifier = Modifier
                                    .align(AbsoluteAlignment.CenterLeft)
                                    .absoluteOffset { IntOffset(leftPx.roundToInt(), 0) }
                                    .width(with(density) { widthPx.toDp() })
                                    .height(motion.barHeight - 10.dp)
                                    .graphicsLayer {
                                        scaleX = lensScaleX
                                        scaleY = lensScaleY
                                    }
                                    .background(
                                        color = if (isDragging) {
                                            accent.copy(alpha = 0.28f)
                                        } else {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.80f)
                                        },
                                        shape = CircleShape,
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = accent.copy(alpha = if (isDragging) 0.72f else 0.44f),
                                        shape = CircleShape,
                                    ),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxSize(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            items.forEachIndexed { idx, item ->
                                val isSelected = idx == activeIdx
                                val interaction = remember { MutableInteractionSource() }
                                val fg by animateColorAsState(
                                    if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    label = "floating_pill_fg_$idx",
                                )
                                val onClick = rememberHapticClick {
                                    chromeState?.reveal()
                                    item.onClick()
                                }
                                val contentModifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .padding(horizontal = 3.dp, vertical = 5.dp)
                                    .onPlaced { coords ->
                                        val x = coords.positionInParent().x.roundToInt()
                                        slots[idx] = x until (x + coords.size.width)
                                    }
                                    .clip(CircleShape)
                                    .pressScale(interaction, pressedScale = 0.95f)
                                    .let { mod ->
                                        if (isTv) mod.faserfFocus(CircleShape, accent = accent, focusedScale = 1.04f) else mod
                                    }
                                    .semantics {
                                        selected = isSelected
                                        contentDescription = item.contentDescription ?: item.label
                                    }
                                    .then(
                                        if (motion.isInteractive) {
                                            Modifier.clickable(
                                                interactionSource = interaction,
                                                indication = null,
                                                role = Role.Tab,
                                                onClick = onClick,
                                            )
                                        } else {
                                            Modifier
                                        },
                                    )

                                if (isTv || isCompact) {
                                    Row(
                                        modifier = contentModifier.padding(horizontal = 8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        PillIcon(item = item, tint = fg, sizeDp = if (isCompact) 18 else 20)
                                        if (isTv) {
                                            Text(
                                                text = item.label,
                                                color = fg,
                                                fontSize = 13.sp,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                } else {
                                    Column(
                                        modifier = contentModifier,
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        PillIcon(item = item, tint = fg, sizeDp = 20)
                                        AnimatedVisibility(
                                            visible = motion.showLabels,
                                            enter = fadeIn() + expandVertically(),
                                            exit = fadeOut() + shrinkVertically(),
                                        ) {
                                            Text(
                                                text = item.label,
                                                color = fg,
                                                fontSize = if (items.size >= 5) 10.sp else 11.sp,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (trailingOrb != null) {
                    val interaction = remember { MutableInteractionSource() }
                    val onOrbClick = rememberHapticClick {
                        chromeState?.reveal()
                        trailingOrb.onClick()
                    }
                    Surface(
                        modifier = Modifier
                            .size(motion.orbSize)
                            .pressScale(interaction, pressedScale = 0.92f)
                            .let { mod ->
                                if (isTv) mod.faserfFocus(CircleShape, accent = accent, focusedScale = 1.06f) else mod
                            }
                            .faserfGlassFill(shape = CircleShape, tier = tier, tintAlpha = if (isDark) 0.68f else 0.80f)
                            .then(
                                if (motion.isInteractive) {
                                    Modifier.clickable(
                                        interactionSource = interaction,
                                        indication = null,
                                        role = Role.Button,
                                        onClick = onOrbClick,
                                    )
                                } else {
                                    Modifier
                                },
                            ),
                        shape = CircleShape,
                        color = if (trailingOrb.selected) accent.copy(alpha = 0.22f) else Color.Transparent,
                        border = BorderStroke(1.dp, if (trailingOrb.selected) accent.copy(alpha = 0.60f) else borderColor),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (trailingOrb.badgeCount > 0) {
                                BadgedBox(badge = { Badge { Text("${trailingOrb.badgeCount.coerceAtMost(99)}") } }) {
                                    Icon(
                                        imageVector = trailingOrb.icon,
                                        contentDescription = trailingOrb.contentDescription,
                                        tint = if (trailingOrb.selected) accent else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = trailingOrb.icon,
                                    contentDescription = trailingOrb.contentDescription,
                                    tint = if (trailingOrb.selected) accent else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PillIcon(item: FloatingPillItem, tint: Color, sizeDp: Int) {
    if (item.badgeCount > 0) {
        BadgedBox(badge = { Badge { Text("${item.badgeCount.coerceAtMost(99)}") } }) {
            Icon(
                imageVector = item.icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(sizeDp.dp),
            )
        }
    } else {
        Icon(
            imageVector = item.icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(sizeDp.dp),
        )
    }
}
