// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.glass.faserfGlassFill
import de.faserf.designsystem.motion.FaserfTransitions
import de.faserf.designsystem.motion.pressScale
import de.faserf.designsystem.motion.rememberHapticClick
import de.faserf.designsystem.motion.rememberPressShape
import de.faserf.designsystem.shell.FaserfBottomBarStage
import de.faserf.designsystem.shell.FaserfImmersiveChromeState
import de.faserf.designsystem.shell.LocalFaserfImmersiveChrome
import de.faserf.designsystem.shell.isFaserfReducedMotionEnabled
import de.faserf.designsystem.shell.rememberBottomBarStageMotion
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled
import kotlin.math.roundToInt

/** Measured height reserved at the bottom for floating glass chrome (provided to scroll containers). */
val LocalBottomBarInsetDp = compositionLocalOf { 0.dp }

private val PillBarHeight = 64.dp
private val PillActionHeight = 56.dp
private val PillHorizontalInset = 6.dp
private val PillMaxSlotWidth = 128.dp

@Immutable
data class FloatingPillItem(
    val id: String,
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
    val selected: Boolean = false,
    val badgeCount: Int = 0,
    val contentDescription: String? = null,
)

private enum class FloatingSlot { Top, Bottom, Content }

private class KeyedContentSlot(
    private val content: State<@Composable BoxScope.(Dp, Dp) -> Unit>,
) {
    private var lastHeights: Pair<Dp, Dp>? = null
    private var block: @Composable () -> Unit = {}

    fun at(top: Dp, bottom: Dp): @Composable () -> Unit {
        if (lastHeights != top to bottom) {
            lastHeights = top to bottom
            block = { Box(Modifier.fillMaxSize()) { content.value(this, top, bottom) } }
        }
        return block
    }
}

/**
 * Single-pass subcompose layout that measures floating [topBar] and [bottomBar] heights and
 * passes them to edge-to-edge scrolling [content] on the very first frame.
 */
@Composable
fun FloatingBarsLayout(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    content: @Composable BoxScope.(topHeight: Dp, bottomHeight: Dp) -> Unit,
) {
    val latestContent = rememberUpdatedState(content)
    val contentSlot = remember { KeyedContentSlot(latestContent) }
    val topSlot: @Composable () -> Unit = {
        Box(Modifier.focusGroup(), contentAlignment = Alignment.TopCenter) { topBar() }
    }
    val bottomSlot: @Composable () -> Unit = {
        Box(Modifier.focusGroup(), contentAlignment = Alignment.BottomCenter) { bottomBar() }
    }

    SubcomposeLayout(modifier) { constraints ->
        val barConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val topPlaceables = subcompose(FloatingSlot.Top, topSlot).map { it.measure(barConstraints) }
        val bottomPlaceables = subcompose(FloatingSlot.Bottom, bottomSlot).map { it.measure(barConstraints) }
        val topHeight = topPlaceables.maxOfOrNull { it.height } ?: 0
        val bottomHeight = bottomPlaceables.maxOfOrNull { it.height } ?: 0
        val contentPlaceables = subcompose(
            FloatingSlot.Content,
            contentSlot.at(topHeight.toDp(), bottomHeight.toDp()),
        ).map { it.measure(constraints) }

        layout(constraints.maxWidth, constraints.maxHeight) {
            contentPlaceables.forEach { it.place(0, 0) }
            topPlaceables.forEach { it.place((constraints.maxWidth - it.width) / 2, 0) }
            bottomPlaceables.forEach { it.place((constraints.maxWidth - it.width) / 2, constraints.maxHeight - it.height) }
        }
    }
}

/**
 * Centered floating glass pill bar with a spring-animated sliding selection indicator,
 * Haze 2.3.0 backdrop blur (with automatic TV/OLED zero-blur fallback), haptics, and D-Pad focus.
 */
@Composable
fun FloatingPillBar(
    items: List<FloatingPillItem>,
    modifier: Modifier = Modifier,
    chromeState: FaserfImmersiveChromeState? = LocalFaserfImmersiveChrome.current,
) {
    val isDark = LocalFaserfIsDark.current
    val isOled = LocalFaserfIsOled.current
    val tier = LocalFaserfGlassTier.current
    val context = LocalContext.current
    val reducedMotion = remember(context) { isFaserfReducedMotionEnabled(context) }
    val borderColor = FaserfGlass.hairlineFor(isDark, isOled)
    val accent = MaterialTheme.colorScheme.primary
    val slots = remember { mutableStateMapOf<Int, IntRange>() }
    val selectedIdx = items.indexOfFirst { it.selected }
    val stage = chromeState?.stage ?: FaserfBottomBarStage.EXPANDED
    val motion = rememberBottomBarStageMotion(
        stage = stage,
        expandedBarHeight = PillBarHeight,
        expandedOrbSize = 48.dp,
        aboveSlotSpacing = 8.dp,
        hideAboveBarOnScroll = false,
        reducedMotion = reducedMotion,
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .height(PillBarHeight),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = PillHorizontalInset * 2 + PillMaxSlotWidth * items.size.coerceAtLeast(1))
                .fillMaxWidth()
                .height(motion.barHeight)
                .graphicsLayer {
                    translationY = motion.pillTranslationYPx
                    alpha = motion.pillAlpha
                    scaleX = motion.pillScale
                    scaleY = motion.pillScale
                }
                .focusProperties { canFocus = motion.isInteractive }
                .faserfGlassFill(shape = CircleShape, tier = tier, tintAlpha = 0.62f),
            shape = CircleShape,
            color = Color.Transparent,
            border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = PillHorizontalInset),
            ) {
                val activeSpan = slots[selectedIdx]
                if (activeSpan != null) {
                    val left by animateIntAsState(
                        activeSpan.first,
                        FaserfTransitions.listSpring(dampingRatio = 0.78f),
                        label = "pill_left",
                    )
                    val width by animateIntAsState(
                        (activeSpan.last + 1 - activeSpan.first).coerceAtLeast(1),
                        FaserfTransitions.listSpring(dampingRatio = 0.78f),
                        label = "pill_width",
                    )
                    val density = LocalDensity.current
                    Box(
                        modifier = Modifier
                            .align(AbsoluteAlignment.CenterLeft)
                            .absoluteOffset { IntOffset(left, 0) }
                            .width(with(density) { width.toDp() })
                            .height(motion.barHeight - 8.dp)
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f), CircleShape)
                            .border(1.dp, accent.copy(alpha = 0.45f), CircleShape),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items.forEachIndexed { idx, item ->
                        val interaction = remember { MutableInteractionSource() }
                        val pressShape = rememberPressShape(interaction, CircleShape)
                        val contentColor by animateColorAsState(
                            if (item.selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            label = "pill_item_color",
                        )
                        val onClick = rememberHapticClick {
                            chromeState?.reveal()
                            item.onClick()
                        }
                        val compact5 = items.size >= 5
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .height(motion.barHeight - 8.dp)
                                .padding(horizontal = if (compact5) 2.dp else 4.dp)
                                .onPlaced { coords ->
                                    val x = coords.positionInParent().x.roundToInt()
                                    slots[idx] = x until (x + coords.size.width)
                                }
                                .pressScale(interaction, pressedScale = 0.95f)
                                .clip(pressShape)
                                .faserfFocus(shape = CircleShape, accent = accent)
                                .semantics { selected = item.selected }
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
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            PillBadgedIcon(item.icon, item.badgeCount, contentColor, item.contentDescription ?: item.label)
                            AnimatedVisibility(
                                visible = motion.showLabels,
                                enter = fadeIn() + expandVertically(),
                                exit = fadeOut() + shrinkVertically(),
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Spacer(Modifier.height(if (compact5) 1.dp else 2.dp))
                                    Text(
                                        text = item.label,
                                        fontSize = if (compact5) 10.sp else 11.sp,
                                        lineHeight = if (compact5) 12.sp else 13.sp,
                                        fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = contentColor,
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
    }
}

@Composable
private fun PillBadgedIcon(icon: ImageVector, badgeCount: Int, tint: Color, contentDescription: String) {
    if (badgeCount > 0) {
        BadgedBox(badge = { Badge(modifier = Modifier.offset(x = (-2).dp, y = 3.dp)) { Text(if (badgeCount > 99) "99+" else badgeCount.toString()) } }) {
            Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(20.dp))
        }
    } else {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** Frosted glass button with animated selection state, corner press morph, spinner swap, and D-Pad focus. */
@Composable
fun FaserfGlassButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    showProgress: Boolean = false,
    badgeCount: Int = 0,
    nonTruncating: Boolean = false,
) {
    val isDark = LocalFaserfIsDark.current
    val isOled = LocalFaserfIsOled.current
    val accent = MaterialTheme.colorScheme.primary
    val interaction = remember { MutableInteractionSource() }
    val shape = rememberPressShape(interaction, RoundedCornerShape(18.dp), enabled)
    val bg by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        else FaserfGlass.fillFor(LocalFaserfGlassTier.current, isDark, isOled),
        label = "glass_btn_bg",
    )
    val fg by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "glass_btn_fg",
    )
    val border by animateColorAsState(
        if (selected) accent.copy(alpha = 0.55f) else FaserfGlass.hairlineFor(isDark, isOled),
        label = "glass_btn_border",
    )
    val hapticClick = rememberHapticClick(onClick)
    val alphaFactor = if (enabled) 1f else 0.5f

    Row(
        modifier = modifier
            .let { if (nonTruncating) it.heightIn(min = 50.dp) else it.height(50.dp) }
            .pressScale(interaction, enabled = enabled)
            .clip(shape)
            .background(bg.copy(alpha = bg.alpha * alphaFactor), shape)
            .border(1.dp, border, shape)
            .faserfFocus(shape = shape, accent = accent)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = hapticClick)
            .padding(horizontal = 14.dp, vertical = if (nonTruncating) 10.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AnimatedContent(targetState = showProgress, transitionSpec = FaserfTransitions.fadeCrossfade(), label = "btn_icon") { loading ->
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = fg)
            } else {
                PillBadgedIcon(icon, badgeCount, fg.copy(alpha = alphaFactor), label)
            }
        }
        Text(
            text = label,
            color = fg.copy(alpha = alphaFactor),
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = if (nonTruncating) 2 else 1,
            softWrap = nonTruncating,
            overflow = if (nonTruncating) TextOverflow.Clip else TextOverflow.Ellipsis,
        )
    }
}

/** Vertical frosted glass sidebar for Android TV and landscape wide screens. */
@Composable
fun FaserfGlassSidebar(
    items: List<FloatingPillItem>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .widthIn(min = 216.dp, max = 272.dp)
            .fillMaxHeight()
            .focusGroup()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        items.forEach { item ->
            FaserfGlassButton(
                icon = item.icon,
                label = item.label,
                selected = item.selected,
                badgeCount = item.badgeCount,
                onClick = item.onClick,
                nonTruncating = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
