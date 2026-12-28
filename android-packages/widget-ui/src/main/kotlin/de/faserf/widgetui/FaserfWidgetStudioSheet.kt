// SPDX-License-Identifier: MIT
package de.faserf.widgetui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.common.widgets.GlobalWidgetThemeConfig
import de.faserf.common.widgets.WidgetDataBinding
import de.faserf.common.widgets.WidgetTileConfig
import de.faserf.common.widgets.WidgetVisualOverride

/**
 * Thumb-first 3-tab Widget Studio (`ModalBottomSheet`) with live preview,
 * Style overrides, Data & Tap binding, and multi-widget Stack management.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FaserfWidgetStudioSheet(
    widgetId: String,
    widgetLabel: String,
    initialTitleOverride: String,
    initialConfig: WidgetTileConfig,
    globalTheme: GlobalWidgetThemeConfig,
    availableWidgetIds: List<Pair<String, String>>,
    german: Boolean,
    initialTab: Int = 0,
    onSave: (titleOverride: String, config: WidgetTileConfig) -> Unit,
    onApplyStyleToAll: ((GlobalWidgetThemeConfig) -> Unit)? = null,
    onDismiss: () -> Unit,
    dataBindingContent: (@Composable (WidgetDataBinding, (WidgetDataBinding) -> Unit) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var tab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    var titleOverride by remember(initialTitleOverride) { mutableStateOf(initialTitleOverride) }
    var config by remember(initialConfig) { mutableStateOf(initialConfig) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (german) "Widget Studio · $widgetLabel" else "Widget Studio · $widgetLabel",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            // Live Interactive Preview
            FaserfWidgetSurface(
                modifier = Modifier.fillMaxWidth(),
                visualOverride = config.visual,
                globalTheme = globalTheme,
            ) { visual, accent ->
                FaserfResponsiveWidgetScope(density = visual.density) { info ->
                    if (visual.showHeader) {
                        FaserfUnifiedWidgetHeader(
                            title = titleOverride.ifBlank { widgetLabel },
                            icon = Icons.Rounded.AutoAwesome,
                            accent = accent,
                            layout = info,
                            badge = if (config.stack.isStack) "${config.stack.entries.size}× STACK" else "PREVIEW",
                            showFreshness = visual.showFreshnessBadge,
                        )
                    }
                    Text(
                        text = if (german) "Live-Vorschau · ${visual.surfaceStyle.label(true)}" else "Live preview · ${visual.surfaceStyle.label(false)}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                val tabs = if (german) listOf("Stil", "Daten & Tipp", "Stapel") else listOf("Style", "Data & Tap", "Stack")
                tabs.forEachIndexed { idx, label ->
                    FilterChip(
                        selected = tab == idx,
                        onClick = { tab = idx },
                        label = { Text(label, fontSize = 12.sp) },
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                when (tab) {
                    0 -> WidgetStudioStyleTab(
                        override = config.visual,
                        globalTheme = globalTheme,
                        german = german,
                        onChange = { config = config.copy(visual = it) },
                        onApplyToAll = onApplyStyleToAll?.let { cb ->
                            {
                                val r = config.visual.resolve(globalTheme)
                                cb(
                                    globalTheme.copy(
                                        surfaceStyle = r.surfaceStyle,
                                        shapePreset = r.shapePreset,
                                        density = r.density,
                                        accentMode = r.accentMode,
                                        customAccentHex = r.customAccentHex,
                                        containerAlpha = r.containerAlpha,
                                        showHeader = r.showHeader,
                                        showQuickActions = r.showQuickActions,
                                        showFreshnessBadge = r.showFreshnessBadge,
                                        smartQuietEnabled = r.smartQuietEnabled,
                                    ),
                                )
                            }
                        },
                        onReset = { config = config.copy(visual = WidgetVisualOverride()) },
                    )
                    1 -> WidgetStudioDataTab(
                        titleOverride = titleOverride,
                        data = config.data,
                        german = german,
                        onTitleChange = { titleOverride = it },
                        onDataChange = { config = config.copy(data = it) },
                        extraBindingContent = dataBindingContent,
                    )
                    else -> WidgetStudioStackTab(
                        primaryWidgetId = widgetId,
                        stack = config.stack,
                        availableWidgetIds = availableWidgetIds,
                        german = german,
                        onStackChange = { config = config.copy(stack = it) },
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                    Text(if (german) "Abbrechen" else "Cancel")
                }
                Button(
                    onClick = {
                        onSave(titleOverride.trim(), config)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (german) "Speichern" else "Save")
                }
            }
        }
    }
}
