// SPDX-License-Identifier: MIT
package de.faserf.widgetui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.common.widgets.GlobalWidgetThemeConfig
import de.faserf.common.widgets.WidgetAccentMode
import de.faserf.common.widgets.WidgetDataBinding
import de.faserf.common.widgets.WidgetDensity
import de.faserf.common.widgets.WidgetShapePreset
import de.faserf.common.widgets.WidgetStackConfig
import de.faserf.common.widgets.WidgetStackEntry
import de.faserf.common.widgets.WidgetSurfaceStyle
import de.faserf.common.widgets.WidgetTapBehavior
import de.faserf.common.widgets.WidgetVisualOverride

private val ACCENT_SWATCHES = listOf("#38BDF8", "#34D399", "#A78BFA", "#F59E0B", "#F472B6", "#FB7185")

@Composable
internal fun WidgetStudioStyleTab(
    override: WidgetVisualOverride,
    globalTheme: GlobalWidgetThemeConfig,
    german: Boolean,
    onChange: (WidgetVisualOverride) -> Unit,
    onApplyToAll: (() -> Unit)?,
    onReset: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val resolved = override.resolve(globalTheme)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel(if (german) "Oberfläche" else "Surface")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            WidgetSurfaceStyle.entries.forEach { st ->
                FilterChip(
                    selected = resolved.surfaceStyle == st,
                    onClick = { onChange(override.copy(surfaceStyle = st)) },
                    label = { Text(st.label(german), fontSize = 12.sp) },
                )
            }
        }

        SectionLabel(if (german) "Form" else "Shape")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            WidgetShapePreset.entries.forEach { sh ->
                FilterChip(
                    selected = resolved.shapePreset == sh,
                    onClick = { onChange(override.copy(shapePreset = sh)) },
                    label = { Text(sh.label(german), fontSize = 12.sp) },
                )
            }
        }

        SectionLabel(if (german) "Dichte" else "Density")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WidgetDensity.entries.forEach { d ->
                FilterChip(
                    selected = resolved.density == d,
                    onClick = { onChange(override.copy(density = d)) },
                    label = { Text(d.label(german), fontSize = 12.sp) },
                )
            }
        }

        SectionLabel("${if (german) "Deckkraft" else "Opacity"} · ${(resolved.containerAlpha * 100).toInt()}%")
        Slider(
            value = resolved.containerAlpha,
            onValueChange = { onChange(override.copy(containerAlpha = it)) },
            valueRange = 0.20f..1.0f,
        )

        SectionLabel(if (german) "Akzentfarbe" else "Accent")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            WidgetAccentMode.entries.forEach { m ->
                FilterChip(
                    selected = resolved.accentMode == m,
                    onClick = { onChange(override.copy(accentMode = m)) },
                    label = { Text(m.label(german), fontSize = 11.5.sp) },
                )
            }
        }
        if (resolved.accentMode == WidgetAccentMode.CUSTOM_HEX) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ACCENT_SWATCHES.forEach { hex ->
                    val color = WidgetStyleResolver.parseHexColor(hex, cs.primary)
                    val active = resolved.customAccentHex.equals(hex, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(color)
                            .border(if (active) 2.5.dp else 1.dp, if (active) cs.onSurface else Color.Transparent, CircleShape)
                            .clickable { onChange(override.copy(customAccentHex = hex)) },
                    )
                }
            }
        }

        ToggleRow(if (german) "Header anzeigen" else "Show header", resolved.showHeader) {
            onChange(override.copy(showHeader = it))
        }
        ToggleRow(if (german) "Schnellaktionen" else "Quick actions", resolved.showQuickActions) {
            onChange(override.copy(showQuickActions = it))
        }
        ToggleRow(if (german) "Aktualitäts-Badge" else "Freshness badge", resolved.showFreshnessBadge) {
            onChange(override.copy(showFreshnessBadge = it))
        }
        ToggleRow(if (german) "Ruhiger Smart-Modus" else "Smart Quiet mode", resolved.smartQuietEnabled) {
            onChange(override.copy(smartQuietEnabled = it))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onReset, modifier = Modifier.weight(1f)) {
                Text(if (german) "Global nutzen" else "Use global", fontSize = 12.sp)
            }
            if (onApplyToAll != null) {
                OutlinedButton(onClick = onApplyToAll, modifier = Modifier.weight(1f)) {
                    Text(if (german) "Auf alle" else "Apply to all", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
internal fun WidgetStudioDataTab(
    titleOverride: String,
    data: WidgetDataBinding,
    german: Boolean,
    onTitleChange: (String) -> Unit,
    onDataChange: (WidgetDataBinding) -> Unit,
    extraBindingContent: (@Composable (WidgetDataBinding, (WidgetDataBinding) -> Unit) -> Unit)?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = titleOverride,
            onValueChange = onTitleChange,
            label = { Text(if (german) "Eigener Titel" else "Custom title") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        SectionLabel(if (german) "Tipp-Aktion" else "Tap action")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            WidgetTapBehavior.entries.forEach { tap ->
                FilterChip(
                    selected = data.tapBehavior == tap,
                    onClick = { onDataChange(data.copy(tapBehavior = tap)) },
                    label = { Text(tap.label(german), fontSize = 11.5.sp) },
                )
            }
        }
        extraBindingContent?.invoke(data, onDataChange)
    }
}

@Composable
internal fun WidgetStudioStackTab(
    primaryWidgetId: String,
    stack: WidgetStackConfig,
    availableWidgetIds: List<Pair<String, String>>,
    german: Boolean,
    onStackChange: (WidgetStackConfig) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val entries = stack.entries.ifEmpty { listOf(WidgetStackEntry(primaryWidgetId)) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ToggleRow(if (german) "Smart Rotate" else "Smart Rotate", stack.smartRotate) {
            onStackChange(stack.copy(entries = entries, smartRotate = it))
        }
        SectionLabel(if (german) "Stapel (${entries.size}/5)" else "Stack (${entries.size}/5)")
        entries.forEachIndexed { idx, entry ->
            val label = availableWidgetIds.firstOrNull { it.first == entry.widgetId }?.second ?: entry.widgetId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.surfaceContainerHigh)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, color = cs.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                if (idx > 0) {
                    IconButton(onClick = {
                        val mut = entries.toMutableList()
                        val item = mut.removeAt(idx)
                        mut.add(idx - 1, item)
                        onStackChange(stack.copy(entries = mut))
                    }, modifier = Modifier.size(30.dp)) { Icon(Icons.Rounded.ArrowUpward, null, modifier = Modifier.size(16.dp)) }
                }
                if (idx < entries.lastIndex) {
                    IconButton(onClick = {
                        val mut = entries.toMutableList()
                        val item = mut.removeAt(idx)
                        mut.add(idx + 1, item)
                        onStackChange(stack.copy(entries = mut))
                    }, modifier = Modifier.size(30.dp)) { Icon(Icons.Rounded.ArrowDownward, null, modifier = Modifier.size(16.dp)) }
                }
                if (entries.size > 1) {
                    IconButton(onClick = {
                        onStackChange(stack.copy(entries = entries.filterIndexed { i, _ -> i != idx }))
                    }, modifier = Modifier.size(30.dp)) { Icon(Icons.Rounded.DeleteOutline, null, modifier = Modifier.size(16.dp)) }
                }
            }
        }
        if (entries.size < 5) {
            SectionLabel(if (german) "Widget hinzufügen" else "Add widget to stack")
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                availableWidgetIds.filter { (id, _) -> entries.none { it.widgetId == id } }.take(12).forEach { (id, label) ->
                    FilterChip(
                        selected = false,
                        onClick = { onStackChange(stack.copy(entries = (entries + WidgetStackEntry(id)).take(5))) },
                        leadingIcon = { Icon(Icons.Rounded.Add, null, modifier = Modifier.size(14.dp)) },
                        label = { Text(label, fontSize = 11.5.sp) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

internal fun WidgetSurfaceStyle.label(de: Boolean): String = when (this) {
    WidgetSurfaceStyle.AUTO_BESPOKE -> if (de) "Domain-Nativ" else "Auto Bespoke"
    WidgetSurfaceStyle.LIQUID_GLASS -> if (de) "Liquid Glas" else "Liquid Glass"
    WidgetSurfaceStyle.FROSTED -> if (de) "Milchglas" else "Frosted"
    WidgetSurfaceStyle.TONAL -> "Tonal"
    WidgetSurfaceStyle.SOLID -> if (de) "Solide" else "Solid"
    WidgetSurfaceStyle.CLEAR -> if (de) "Klar" else "Clear"
}

internal fun WidgetShapePreset.label(de: Boolean): String = when (this) {
    WidgetShapePreset.EXPRESSIVE_ROUNDED -> if (de) "Expressiv" else "Expressive"
    WidgetShapePreset.SQUIRCLE -> "Squircle"
    WidgetShapePreset.SOFT_RECT -> if (de) "Kantig" else "Soft Rect"
    WidgetShapePreset.PILL -> "Pill"
    WidgetShapePreset.AUTO -> "Auto"
}

internal fun WidgetDensity.label(de: Boolean): String = when (this) {
    WidgetDensity.COMPACT -> if (de) "Kompakt" else "Compact"
    WidgetDensity.BALANCED -> if (de) "Ausgewogen" else "Balanced"
    WidgetDensity.RICH -> if (de) "Detailreich" else "Rich"
}

internal fun WidgetAccentMode.label(de: Boolean): String = when (this) {
    WidgetAccentMode.AUTO_HEALTH -> if (de) "Status" else "Health"
    WidgetAccentMode.WALLPAPER_DYNAMIC -> if (de) "Dynamisch" else "Dynamic"
    WidgetAccentMode.CUSTOM_HEX -> if (de) "Farbe" else "Custom"
    WidgetAccentMode.MONOCHROME -> "Mono"
}

internal fun WidgetTapBehavior.label(de: Boolean): String = when (this) {
    WidgetTapBehavior.OPEN_DEFAULT -> if (de) "Standard" else "Default"
    WidgetTapBehavior.REFRESH_INLINE -> if (de) "Aktualisieren" else "Refresh"
    WidgetTapBehavior.OPEN_STUDIO -> "Studio"
    WidgetTapBehavior.RUN_PRIMARY_ACTION -> if (de) "Aktion" else "Action"
    WidgetTapBehavior.LAUNCH_APP -> "App"
}
