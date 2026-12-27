// SPDX-License-Identifier: MIT
package de.faserf.designsystem.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.components.FloatingPillItem
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.glass.faserfGlassFill
import de.faserf.designsystem.motion.pressScale
import de.faserf.designsystem.motion.rememberHapticClick
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled
import kotlin.math.roundToInt

/**
 * Non-truncating horizontally scrollable floating pill bar for narrow phone widths
 * or virtual apps with 5+ tabs so tab labels never clip or wrap.
 * Supports smooth two-stage iOS 26 scroll-reactive auto-minimize & fade via [chromeState].
 */
@Composable
fun FaserfScrollablePillTabBar(
    items: List<FloatingPillItem>,
    modifier: Modifier = Modifier,
    chromeState: FaserfImmersiveChromeState? = LocalFaserfImmersiveChrome.current,
    abovePillSlot: (@Composable () -> Unit)? = null,
    hideAboveBarOnScroll: Boolean = false,
) {
    val isDark = LocalFaserfIsDark.current
    val isOled = LocalFaserfIsOled.current
    val tier = LocalFaserfGlassTier.current
    val context = LocalContext.current
    val reducedMotion = remember(context) { isFaserfReducedMotionEnabled(context) }
    val borderColor = FaserfGlass.hairlineFor(isDark, isOled)
    val accent = MaterialTheme.colorScheme.primary
    val expandedBarHeight = 56.dp
    val stage = chromeState?.stage ?: FaserfBottomBarStage.EXPANDED
    val motion = rememberBottomBarStageMotion(
        stage = stage,
        expandedBarHeight = expandedBarHeight,
        expandedOrbSize = 48.dp,
        aboveSlotSpacing = 6.dp,
        hideAboveBarOnScroll = hideAboveBarOnScroll,
        reducedMotion = reducedMotion,
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (abovePillSlot != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(0, motion.aboveSlotOffsetYPx.roundToInt()) }
                    .graphicsLayer { alpha = motion.aboveSlotAlpha }
                    .focusProperties { canFocus = !hideAboveBarOnScroll || motion.isInteractive }
                    .focusGroup(),
            ) {
                abovePillSlot()
            }
        }

        // Fixed outer height prevents FloatingBarsLayout jitter during scroll.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(expandedBarHeight),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(motion.barHeight)
                    .graphicsLayer {
                        translationY = motion.pillTranslationYPx
                        alpha = motion.pillAlpha
                        scaleX = motion.pillScale
                        scaleY = motion.pillScale
                    }
                    .focusProperties { canFocus = motion.isInteractive }
                    .faserfGlassFill(shape = CircleShape, tier = tier, tintAlpha = 0.64f),
                shape = CircleShape,
                color = Color.Transparent,
                border = BorderStroke(1.dp, borderColor),
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState(), enabled = motion.isInteractive)
                        .padding(horizontal = 8.dp, vertical = if (motion.showLabels) 6.dp else 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items.forEach { item ->
                        val interaction = remember { MutableInteractionSource() }
                        val bg by animateColorAsState(
                            targetValue = if (item.selected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                            } else {
                                Color.Transparent
                            },
                            label = "scroll_pill_bg",
                        )
                        val fg by animateColorAsState(
                            targetValue = if (item.selected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            label = "scroll_pill_fg",
                        )
                        val border by animateColorAsState(
                            targetValue = if (item.selected) accent.copy(alpha = 0.50f) else Color.Transparent,
                            label = "scroll_pill_border",
                        )
                        val onClick = rememberHapticClick {
                            chromeState?.reveal()
                            item.onClick()
                        }
                        Row(
                            modifier = Modifier
                                .heightIn(min = if (motion.showLabels) 44.dp else 36.dp)
                                .pressScale(interaction, pressedScale = 0.96f)
                                .clip(CircleShape)
                                .background(bg, CircleShape)
                                .border(1.dp, border, CircleShape)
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
                                )
                                .padding(horizontal = if (motion.showLabels) 14.dp else 10.dp, vertical = if (motion.showLabels) 8.dp else 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TabIconWithBadge(item, fg)
                            AnimatedVisibility(
                                visible = motion.showLabels,
                                enter = fadeIn() + expandHorizontally(),
                                exit = fadeOut() + shrinkHorizontally(),
                            ) {
                                Text(
                                    text = item.label,
                                    color = fg,
                                    fontSize = 13.sp,
                                    fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
