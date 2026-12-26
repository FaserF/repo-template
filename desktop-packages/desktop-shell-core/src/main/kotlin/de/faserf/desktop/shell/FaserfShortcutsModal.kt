// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/** Single keyboard shortcut row displayed inside [FaserfShortcutsModal]. */
data class ShortcutEntry(
    val category: String,
    val label: String,
    val combo: String,
    val description: String = "",
)

/** Splits a normalized shortcut combo string into displayable keycap tokens. */
fun splitShortcutKeycaps(combo: String): List<String> =
    combo.split("+")
        .map { raw ->
            when (raw.trim().uppercase()) {
                "CTRL", "CONTROL" -> "Ctrl"
                "ALT" -> "Alt"
                "SHIFT" -> "Shift"
                "WIN", "META" -> "Win"
                "SPACE" -> "Space"
                "ESCAPE", "ESC" -> "Esc"
                "LEFT" -> "←"
                "RIGHT" -> "→"
                "UP" -> "↑"
                "DOWN" -> "↓"
                else -> raw.trim()
            }
        }
        .filter { it.isNotEmpty() }

/** Searchable, categorized keyboard shortcuts cheat-sheet modal (`?` / `Ctrl+/`). */
@Composable
fun FaserfShortcutsModal(
    title: String = "Keyboard Shortcuts",
    subtitle: String = "Quick access controls across the app",
    entries: List<ShortcutEntry>,
    onDismiss: () -> Unit,
) {
    val palette = LocalFaserfPalette.current
    var query by remember { mutableStateOf("") }
    val filtered = remember(entries, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) entries else entries.filter {
            it.label.lowercase().contains(q) ||
                it.category.lowercase().contains(q) ||
                it.combo.lowercase().contains(q) ||
                it.description.lowercase().contains(q)
        }
    }
    val grouped = remember(filtered) { filtered.groupBy { it.category } }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().heightIn(max = 580.dp),
            shape = RoundedCornerShape(18.dp),
            color = palette.surfaceElevated,
            tonalElevation = 8.dp,
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Keyboard, contentDescription = null, tint = palette.accent, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, color = palette.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(subtitle, color = palette.textMuted, fontSize = 12.sp)
                    }
                    val closeInteraction = remember { MutableInteractionSource() }
                    IconButton(
                        onClick = onDismiss,
                        interactionSource = closeInteraction,
                        modifier = Modifier
                            .faserfDesktopFocusRing(closeInteraction, CircleShape)
                            .faserfPointerHand(),
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Close", tint = palette.textMuted)
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Filter shortcuts...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    grouped.forEach { (category, rows) ->
                        item(key = "hdr-$category") {
                            Text(
                                text = category.uppercase(),
                                color = palette.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                            )
                        }
                        items(rows, key = { "${it.category}:${it.label}:${it.combo}" }) { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text(row.label, color = palette.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    if (row.description.isNotBlank()) {
                                        Text(row.description, color = palette.textMuted, fontSize = 11.sp)
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    splitShortcutKeycaps(row.combo).forEach { cap ->
                                        Text(
                                            text = cap,
                                            color = palette.text,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .background(palette.surface, RoundedCornerShape(6.dp))
                                                .border(1.dp, palette.hairline, RoundedCornerShape(6.dp))
                                                .padding(horizontal = 7.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(color = palette.hairline.copy(alpha = 0.5f))
                        }
                    }
                }
            }
        }
    }
}
