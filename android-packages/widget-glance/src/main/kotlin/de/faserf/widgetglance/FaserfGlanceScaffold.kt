// SPDX-License-Identifier: MIT
package de.faserf.widgetglance

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import de.faserf.common.widgets.WidgetPresentationPolicy

/** Canonical Android 12–18 responsive Glance breakpoints shared across all Cevlon system widgets. */
object FaserfGlanceBreakpoints {
    val TINY = DpSize(110.dp, 56.dp)
    val COMPACT = DpSize(180.dp, 110.dp)
    val WIDE = DpSize(260.dp, 110.dp)
    val LARGE = DpSize(260.dp, 200.dp)

    val RESPONSIVE = SizeMode.Responsive(setOf(TINY, COMPACT, WIDE, LARGE))

    fun isCompactWidth(size: DpSize): Boolean = size.width < 185.dp
    fun isWide(size: DpSize): Boolean = size.width >= 240.dp
    fun isTall(size: DpSize): Boolean = size.height >= 170.dp
}

/** Unified rounded container for every system Glance AppWidget. */
@Composable
fun FaserfGlanceCard(
    style: FaserfGlanceStyle,
    modifier: GlanceModifier = GlanceModifier,
    onClick: Action? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(style.background)
            .cornerRadius(style.cornerRadius)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .let { mod -> if (onClick != null) mod.clickable(onClick) else mod },
        content = content,
    )
}

/** Single-icon width-aware header matching `widget-ui`'s `FaserfUnifiedWidgetHeader`. */
@Composable
fun FaserfGlanceHeader(
    title: String,
    @DrawableRes iconRes: Int,
    accent: Color,
    style: FaserfGlanceStyle,
    badge: String = "",
    isStale: Boolean = false,
    @DrawableRes refreshIconRes: Int? = null,
    onRefresh: Action? = null,
) {
    val size = LocalSize.current
    val compact = FaserfGlanceBreakpoints.isCompactWidth(size)
    val displayTitle = WidgetPresentationPolicy.compactTitleForWidth(title, size.width.value.toInt())

    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = GlanceModifier
                .size(if (compact) 22.dp else 26.dp)
                .background(accent.copy(alpha = 0.20f))
                .cornerRadius(999.dp),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                provider = ImageProvider(iconRes),
                contentDescription = null,
                colorFilter = ColorFilter.tint(ColorProvider(accent)),
                modifier = GlanceModifier.size(if (compact) 12.dp else 14.dp),
            )
        }
        Spacer(GlanceModifier.width(7.dp))
        Text(
            text = displayTitle,
            style = TextStyle(
                color = style.textPrimary,
                fontSize = if (compact) 12.sp else 13.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight(),
        )
        if (!compact && badge.isNotBlank()) {
            val pillColor = if (isStale) FaserfGlanceTheme.warnAccent else accent
            Spacer(GlanceModifier.width(5.dp))
            Box(
                modifier = GlanceModifier
                    .background(pillColor.copy(alpha = 0.18f))
                    .cornerRadius(999.dp)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    text = badge,
                    style = TextStyle(color = ColorProvider(pillColor), fontSize = 9.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            }
        }
        if (refreshIconRes != null && onRefresh != null) {
            Spacer(GlanceModifier.width(5.dp))
            Box(
                modifier = GlanceModifier
                    .size(26.dp)
                    .background(style.surfaceVariant)
                    .cornerRadius(13.dp)
                    .clickable(onRefresh),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    provider = ImageProvider(refreshIconRes),
                    contentDescription = "Refresh",
                    colorFilter = ColorFilter.tint(style.textPrimary),
                    modifier = GlanceModifier.size(14.dp),
                )
            }
        }
    }
}

/** Zero-duplicate-icon compact status body for offline / cached / quiet Glance states. */
@Composable
fun FaserfGlanceStatusBody(
    title: String,
    subtitle: String,
    style: FaserfGlanceStyle,
    accent: Color = FaserfGlanceTheme.defaultAccent,
    actionLabel: String = "",
    onAction: Action? = null,
) {
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = title,
                style = TextStyle(color = style.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = TextStyle(color = style.textSecondary, fontSize = 10.5.sp),
                    maxLines = 1,
                )
            }
        }
        if (actionLabel.isNotBlank() && onAction != null) {
            Spacer(GlanceModifier.width(6.dp))
            Box(
                modifier = GlanceModifier
                    .background(accent.copy(alpha = 0.22f))
                    .cornerRadius(999.dp)
                    .padding(horizontal = 9.dp, vertical = 4.dp)
                    .clickable(onAction),
            ) {
                Text(
                    text = actionLabel,
                    style = TextStyle(color = ColorProvider(accent), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            }
        }
    }
}
