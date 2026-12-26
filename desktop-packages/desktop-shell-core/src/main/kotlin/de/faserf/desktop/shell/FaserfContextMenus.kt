// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Single entry inside a Windows 11-styled [FaserfContextMenu]. */
data class FaserfContextMenuItem(
    val id: String,
    val label: String,
    val icon: ImageVector? = null,
    val shortcutHint: String? = null,
    val destructive: Boolean = false,
    val dividerBefore: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit = {},
)

/** Windows 11-styled right-click / overflow context menu with shortcut hints and icons. */
@Composable
fun FaserfContextMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    items: List<FaserfContextMenuItem>,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFaserfPalette.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier
            .widthIn(min = 210.dp, max = 320.dp)
            .background(palette.surfaceElevated, RoundedCornerShape(10.dp)),
    ) {
        items.forEach { item ->
            if (item.dividerBefore) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 4.dp, horizontal = 8.dp),
                    color = palette.hairline,
                )
            }
            val fg = when {
                !item.enabled -> palette.textMuted.copy(alpha = 0.5f)
                item.destructive -> palette.error
                else -> palette.text
            }
            DropdownMenuItem(
                enabled = item.enabled,
                onClick = {
                    onDismissRequest()
                    item.onClick()
                },
                text = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (item.icon != null) {
                                Icon(item.icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
                            }
                            Text(item.label, color = fg, fontSize = 13.sp)
                        }
                        if (!item.shortcutHint.isNullOrBlank()) {
                            Text(
                                text = item.shortcutHint,
                                color = palette.textMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(start = 16.dp),
                            )
                        }
                    }
                },
            )
        }
    }
}
