// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class TvStreamerTabItem(
    val id: String,
    val label: String,
)

/**
 * Pure-Foundation Google TV Streamer building blocks shared across all TV media/hub screens
 * (zero Material3 conflict with either `androidx.tv.material3` or mobile `material3`).
 */
@Composable
fun TvStreamerAmbientBackdrop(
    accentColor: Color = Color(0xFF38BDF8),
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(accentColor.copy(alpha = 0.16f), Color(0xFF0B0E14), Color(0xFF070A0F)),
                    center = Offset(240f, 120f),
                    radius = 1200f,
                ),
            ),
        content = content,
    )
}

@Composable
fun TvStreamerCategoryHeader(
    title: String,
    subtitle: String = "",
    statusPill: String? = null,
    accentColor: Color = Color(0xFF7DD3FC),
    modifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BasicText(
                    text = title,
                    style = TextStyle(color = Color(0xFFE8EAED), fontSize = 26.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!statusPill.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(accentColor.copy(alpha = 0.20f))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        BasicText(
                            text = statusPill,
                            style = TextStyle(color = accentColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                        )
                    }
                }
            }
            if (subtitle.isNotBlank()) {
                BasicText(
                    text = subtitle,
                    style = TextStyle(color = Color(0xFFAEB4BE), fontSize = 13.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailingContent?.invoke()
    }
}

@Composable
fun TvStreamerPillTabBar(
    tabs: List<TvStreamerTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    firstTabFocusRequester: FocusRequester? = null,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        itemsIndexed(tabs, key = { _, t -> t.id }) { idx, tab ->
            var focused by remember { mutableStateOf(false) }
            val selected = idx == selectedIndex
            val scale by animateFloatAsState(if (focused) 1.05f else 1f, label = "tvTabScale")
            val bg = when {
                focused -> Color(0xFFE8EAED)
                selected -> Color(0x38FFFFFF)
                else -> Color(0x16FFFFFF)
            }
            val fg = if (focused) Color(0xFF141820) else Color(0xFFE8EAED)
            Box(
                modifier = Modifier
                    .then(if (idx == 0 && firstTabFocusRequester != null) Modifier.focusRequester(firstTabFocusRequester) else Modifier)
                    .graphicsLayer { scaleX = scale; scaleY = scale }
                    .clip(RoundedCornerShape(999.dp))
                    .background(bg)
                    .border(
                        width = if (focused) 2.dp else 1.dp,
                        color = if (focused) Color.White else if (selected) Color(0x44FFFFFF) else Color(0x12FFFFFF),
                        shape = RoundedCornerShape(999.dp),
                    )
                    .onFocusChanged { focused = it.isFocused || it.hasFocus }
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 18.dp, vertical = 9.dp),
            ) {
                BasicText(
                    text = tab.label,
                    style = TextStyle(
                        color = fg,
                        fontSize = 13.sp,
                        fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun TvStreamerHeroCard(
    eyebrow: String,
    title: String,
    subtitle: String,
    accentColor: Color = Color(0xFF38BDF8),
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(accentColor.copy(alpha = 0.22f), Color(0xE6141820)),
                ),
            )
            .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(24.dp))
            .padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        if (eyebrow.isNotBlank()) {
            BasicText(
                text = eyebrow.uppercase(),
                style = TextStyle(color = accentColor, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
            )
        }
        BasicText(
            text = title,
            style = TextStyle(color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            BasicText(
                text = subtitle,
                style = TextStyle(color = Color(0xFFCBD5E1), fontSize = 14.sp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvHeroButton(primaryLabel, primary = true, onClick = onPrimary)
            if (!secondaryLabel.isNullOrBlank() && onSecondary != null) {
                TvHeroButton(secondaryLabel, primary = false, onClick = onSecondary)
            }
        }
    }
}

@Composable
private fun TvHeroButton(label: String, primary: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, label = "tvHeroBtnScale")
    val bg = when {
        focused -> Color(0xFFE8EAED)
        primary -> Color(0x38FFFFFF)
        else -> Color(0x18FFFFFF)
    }
    Box(
        modifier = Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(if (focused) 2.dp else 1.dp, if (focused) Color.White else Color(0x28FFFFFF), RoundedCornerShape(999.dp))
            .onFocusChanged { focused = it.isFocused || it.hasFocus }
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        BasicText(
            text = label,
            style = TextStyle(color = if (focused) Color(0xFF141820) else Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
    }
}
