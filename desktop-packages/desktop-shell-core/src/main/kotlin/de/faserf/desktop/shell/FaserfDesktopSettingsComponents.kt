// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * M3 Expressive segmented settings card group (`24.dp` outer, `4.dp` inner, `2.dp` row gap)
 * matching Android 17 QPR3 / 18 Beta and Web PWA Settings.
 */
@Composable
fun FaserfSegmentedSettingsGroup(
    itemCount: Int,
    modifier: Modifier = Modifier,
    title: String? = null,
    itemContent: @Composable (index: Int, shape: RoundedCornerShape) -> Unit,
) {
    val palette = LocalFaserfPalette.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = palette.accent,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (index in 0 until itemCount) {
                val top = if (index == 0) 24.dp else 4.dp
                val bottom = if (index == itemCount - 1) 24.dp else 4.dp
                itemContent(index, RoundedCornerShape(topStart = top, topEnd = top, bottomEnd = bottom, bottomStart = bottom))
            }
        }
    }
}

/**
 * Single M3 Expressive row inside [FaserfSegmentedSettingsGroup] with circular tinted icon badge.
 */
@Composable
fun FaserfSettingsRow(
    title: String,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = Color.Unspecified,
    iconContainerColor: Color = Color.Unspecified,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val palette = LocalFaserfPalette.current
    val resolvedIconTint = if (iconTint != Color.Unspecified) iconTint else palette.accent
    val resolvedIconBg = if (iconContainerColor != Color.Unspecified) iconContainerColor else resolvedIconTint.copy(alpha = 0.16f)
    Surface(
        shape = shape,
        color = palette.surface,
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .let { m -> if (onClick != null) m.clickable(onClick = onClick) else m },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier.size(40.dp).clip(CircleShape).background(resolvedIconBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = resolvedIconTint, modifier = Modifier.size(20.dp))
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (trailing != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = trailing)
            }
        }
    }
}
