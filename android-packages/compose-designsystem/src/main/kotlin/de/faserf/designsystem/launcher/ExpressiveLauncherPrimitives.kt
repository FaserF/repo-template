// SPDX-License-Identifier: MIT
package de.faserf.designsystem.launcher

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.adaptive.CellLayoutMetrics
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.glass.LocalFaserfGlassTier

/**
 * Non-observable bounds container populated in `onPlaced` so rapid scrolling
 * never triggers `mutableStateOf<Rect?>` recomposition churn across grid tiles.
 */
class TileBoundsHolder {
    var rect: Rect? = null
}

/** Formats notification counts cleanly without overflowing compact pill badges. */
fun formatBadgeCount(count: Int, maxDisplay: Int = 99): String = when {
    count <= 0 -> ""
    count > maxDisplay -> "${maxDisplay}+"
    else -> count.toString()
}

private val WallpaperLabelShadow = Shadow(
    color = Color(0xCC000000),
    offset = Offset(0f, 1.5f),
    blurRadius = 5f,
)

/**
 * Unclipped count badge pill with `includeFontPadding = false` and `18.dp` minimum width
 * so 1-3 digit counts never clip on tight launcher icons.
 */
@Composable
fun CountBadgePill(
    count: Int,
    modifier: Modifier = Modifier,
    containerColor: Color = Color(0xFFE11D48),
    contentColor: Color = Color.White,
    maxDisplay: Int = 99,
) {
    val label = formatBadgeCount(count, maxDisplay)
    if (label.isEmpty()) return
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
            .clip(CircleShape)
            .background(containerColor, CircleShape)
            .border(1.5.dp, Color(0xCC0A0E17), CircleShape)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            maxLines = 1,
            softWrap = false,
            style = TextStyle(
                color = contentColor,
                fontSize = 10.sp,
                lineHeight = 10.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
        )
    }
}

/**
 * Expressive touch-native app tile dynamically sized from [CellLayoutMetrics] with
 * spring press (`0.91f`), non-observable placement bounds, and wallpaper-legible shadowed text.
 */
@Composable
fun ExpressiveAppIconTile(
    label: String,
    metrics: CellLayoutMetrics,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeCount: Int = 0,
    showLabel: Boolean = metrics.showLabelFits,
    boundsHolder: TileBoundsHolder? = null,
    onBoundsCaptured: ((Rect?) -> Unit)? = null,
    iconContent: @Composable BoxScope.(iconSize: Dp) -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.91f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 750f),
        label = "app_tile_press",
    )
    val iconSize = metrics.iconSizeDp.dp
    Column(
        modifier = modifier
            .width(metrics.tileWidthDp.dp)
            .onPlaced { coords ->
                if (coords.isAttached) {
                    val rect = coords.boundsInRoot()
                    boundsHolder?.rect = rect
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    onBoundsCaptured?.invoke(boundsHolder?.rect)
                    onClick()
                },
            )
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(modifier = Modifier.size(iconSize), contentAlignment = Alignment.Center) {
            iconContent(iconSize)
            if (badgeCount > 0) {
                CountBadgePill(
                    count = badgeCount,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }
        }
        if (showLabel) {
            Spacer(Modifier.height(4.dp))
            BasicText(
                text = label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    color = Color.White,
                    fontSize = metrics.labelSp.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    shadow = WallpaperLabelShadow,
                ),
            )
        }
    }
}

/**
 * Expressive frosted folder tile dynamically sized from [CellLayoutMetrics] with
 * a nested preview grid, spring press (`0.91f`), and unclipped notification badge.
 */
@Composable
fun ExpressiveFolderTile(
    label: String,
    metrics: CellLayoutMetrics,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeCount: Int = 0,
    showLabel: Boolean = metrics.showLabelFits,
    iconShape: LauncherIconShape = LauncherIconShape.SQUIRCLE,
    tier: FaserfGlassTier = LocalFaserfGlassTier.current,
    boundsHolder: TileBoundsHolder? = null,
    onBoundsCaptured: ((Rect?) -> Unit)? = null,
    previewContent: @Composable BoxScope.(innerSize: Dp) -> Unit,
) {
    val shape = remember(iconShape) { AdaptiveAppIconRenderer.toComposeShape(iconShape) }
    ExpressiveAppIconTile(
        label = label,
        metrics = metrics,
        onClick = onClick,
        modifier = modifier,
        badgeCount = badgeCount,
        showLabel = showLabel,
        boundsHolder = boundsHolder,
        onBoundsCaptured = onBoundsCaptured,
    ) { iconSize ->
        GlassSurface(
            modifier = Modifier.size(iconSize),
            tier = tier,
            shape = shape,
            fill = if (tier == FaserfGlassTier.OLED_ZERO_BLUR) Color(0xFF0A0D12) else Color(0x40263142),
            borderColor = Color(0x38FFFFFF),
        ) {
            val inset = (iconSize * 0.10f).coerceIn(4.dp, 8.dp)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(inset),
                contentAlignment = Alignment.Center,
            ) {
                previewContent(iconSize - inset * 2)
            }
        }
    }
}

/**
 * Balanced preview grid for [ExpressiveFolderTile] keeping 1, 2, 3, and 4+ app icons
 * square, centered, and evenly scaled without vertical squishing or top-clumping.
 */
@Composable
fun <T> ExpressiveFolderPreviewGrid(
    items: List<T>,
    modifier: Modifier = Modifier,
    spacing: Dp = 2.5.dp,
    itemContent: @Composable (T) -> Unit,
) {
    val preview = items.take(4)
    when (preview.size) {
        0 -> Unit
        1 -> Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.68f)
                    .aspectRatio(1f),
                contentAlignment = Alignment.Center,
            ) {
                itemContent(preview[0])
            }
        }
        2 -> Row(
            modifier = modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            preview.forEach { entry ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    itemContent(entry)
                }
            }
        }
        else -> Column(
            modifier = modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            for (rowIdx in 0..1) {
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (colIdx in 0..1) {
                        val entry = preview.getOrNull(rowIdx * 2 + colIdx)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (entry != null) itemContent(entry)
                        }
                    }
                }
            }
        }
    }
}

/** Frosted capsule dock container for pinned launcher icons and actions. */
@Composable
fun ExpressiveGlassDock(
    modifier: Modifier = Modifier,
    tier: FaserfGlassTier = LocalFaserfGlassTier.current,
    horizontalPadding: Dp = 12.dp,
    verticalPadding: Dp = 8.dp,
    content: @Composable RowScope.() -> Unit,
) {
    GlassSurface(
        modifier = modifier,
        tier = tier,
        shape = RoundedCornerShape(FaserfGlass.RadiusPill),
        fill = if (tier == FaserfGlassTier.OLED_ZERO_BLUR) Color(0xFF05070B) else FaserfGlass.FillStrong,
        borderColor = FaserfGlass.HairlineStrong,
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = horizontalPadding, vertical = verticalPadding),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** Crisp Material 3 vector Work Profile briefcase badge rendered outside the squircle clip. */
@Composable
fun WorkProfileBadge(
    modifier: Modifier = Modifier,
    containerColor: Color = Color(0xFFE8F0FE),
    iconTint: Color = Color(0xFF0B57D0),
    ringColor: Color = Color(0xFF0A0E17),
    icon: (@Composable () -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(containerColor, CircleShape)
            .border(1.5.dp, ringColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            icon()
        } else {
            androidx.compose.foundation.Canvas(modifier = Modifier.size(10.dp)) {
                val w = size.width
                val h = size.height
                drawRoundRect(
                    color = iconTint,
                    topLeft = Offset(w * 0.05f, h * 0.26f),
                    size = androidx.compose.ui.geometry.Size(w * 0.90f, h * 0.68f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.14f, w * 0.14f),
                )
                drawRoundRect(
                    color = iconTint,
                    topLeft = Offset(w * 0.28f, h * 0.06f),
                    size = androidx.compose.ui.geometry.Size(w * 0.44f, h * 0.28f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.10f, w * 0.10f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = (w * 0.13f).coerceAtLeast(1.2f)),
                )
            }
        }
    }
}

/** Pill-shaped search bar with refined Pixel M3 tonal surface and balanced trailing action slots. */
@Composable
fun ExpressiveSearchPill(
    text: String,
    placeholder: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tier: FaserfGlassTier = LocalFaserfGlassTier.current,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingActions: @Composable RowScope.() -> Unit = {},
) {
    GlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clickable(onClick = onClick),
        tier = tier,
        shape = RoundedCornerShape(FaserfGlass.RadiusPill),
        fill = if (tier == FaserfGlassTier.OLED_ZERO_BLUR) Color(0xFF0E131D) else Color(0xE21A2233),
        borderColor = Color(0x28FFFFFF),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (leadingIcon != null) leadingIcon()
            val isPlaceholder = text.isBlank()
            BasicText(
                text = if (isPlaceholder) placeholder else text,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    color = if (isPlaceholder) Color(0xC2E2E8F0) else Color.White,
                    fontSize = 15.sp,
                    fontWeight = if (isPlaceholder) FontWeight.Normal else FontWeight.Medium,
                ),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                content = trailingActions,
            )
        }
    }
}

/**
 * Touch-native Home Assistant bento control tile with active tonal glow and
 * optional inline horizontal scrub bar for brightness/temperature adjustments.
 */
@Composable
fun ExpressiveBentoEntityTile(
    title: String,
    subtitle: String,
    isActive: Boolean,
    accentColor: Color,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    scrubValue: Float? = null,
    onScrubChange: ((Float) -> Unit)? = null,
    tier: FaserfGlassTier = LocalFaserfGlassTier.current,
    icon: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(FaserfGlass.RadiusLg)
    val latestOnScrub by rememberUpdatedState(onScrubChange)
    val clamped = (scrubValue ?: 0f).coerceIn(0f, 1f)
    val bgFill = when {
        isActive && tier == FaserfGlassTier.OLED_ZERO_BLUR -> accentColor.copy(alpha = 0.16f)
        isActive -> accentColor.copy(alpha = 0.24f)
        tier == FaserfGlassTier.OLED_ZERO_BLUR -> Color(0xFF07090D)
        else -> FaserfGlass.Fill
    }
    Box(
        modifier = modifier
            .clip(shape)
            .drawBehind {
                if (isActive && tier != FaserfGlassTier.OLED_ZERO_BLUR) {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(accentColor.copy(alpha = 0.26f), Color.Transparent),
                            center = Offset(size.width * 0.2f, size.height * 0.2f),
                            radius = size.maxDimension.coerceAtLeast(1f) * 0.9f,
                        ),
                    )
                }
            }
            .background(bgFill, shape)
            .border(1.dp, if (isActive) accentColor.copy(alpha = 0.65f) else FaserfGlass.Hairline, shape)
            .clickable(onClick = onToggle)
            .padding(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (icon != null) icon()
                Column(modifier = Modifier.weight(1f)) {
                    BasicText(
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                    )
                    BasicText(
                        text = subtitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(
                            color = if (isActive) Color.White.copy(alpha = 0.85f) else Color(0xA6FFFFFF),
                            fontSize = 11.sp,
                        ),
                    )
                }
            }
            if (scrubValue != null && onScrubChange != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(CircleShape)
                        .background(Color(0x33FFFFFF), CircleShape)
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { change, _ ->
                                change.consume()
                                val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                latestOnScrub?.invoke(frac)
                            }
                        },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(clamped)
                            .height(10.dp)
                            .clip(CircleShape)
                            .background(if (isActive) accentColor else Color.White.copy(alpha = 0.55f), CircleShape),
                    )
                }
            }
        }
    }
}
