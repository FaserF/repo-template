// SPDX-License-Identifier: MIT
package de.faserf.designsystem.launcher

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import de.faserf.designsystem.components.FaserfGlassSearchBar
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
    containerColor: Color = MaterialTheme.colorScheme.tertiary,
    contentColor: Color = MaterialTheme.colorScheme.onTertiary,
    maxDisplay: Int = 99,
) {
    val label = formatBadgeCount(count, maxDisplay)
    if (label.isEmpty()) return
    val ringColor = MaterialTheme.colorScheme.surfaceContainerLowest
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
            .clip(CircleShape)
            .background(containerColor, CircleShape)
            .border(1.5.dp, ringColor.copy(alpha = 0.85f), CircleShape)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        de.faserf.designsystem.motion.RollingNumberText(
            text = label,
            color = contentColor,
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
                modifier = Modifier.padding(horizontal = 3.dp),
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
        fill = if (tier == FaserfGlassTier.OLED_ZERO_BLUR) Color(0xFF05070B) else Color.Unspecified,
        borderColor = Color.Unspecified,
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

/** Pill-shaped search bar delegating to the unified [FaserfGlassSearchBar] SSoT. */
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
    FaserfGlassSearchBar(
        query = text,
        onQueryChange = {},
        onSubmit = onClick,
        placeholder = placeholder,
        readOnly = true,
        onClick = onClick,
        leadingIcon = leadingIcon,
        trailingActions = trailingActions,
        modifier = modifier,
    )
}
