// SPDX-License-Identifier: MIT
package de.faserf.widgetui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.common.widgets.GlobalWidgetThemeConfig
import de.faserf.common.widgets.GlobalWidgetThemePreset
import de.faserf.common.widgets.WidgetDensity
import de.faserf.common.widgets.WidgetShapePreset
import de.faserf.common.widgets.WidgetSurfaceStyle

/** Global widget theme editor with 4 curated presets and live transparency/shape/density controls. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FaserfGlobalWidgetThemeSheet(
    current: GlobalWidgetThemeConfig,
    german: Boolean,
    onSave: (GlobalWidgetThemeConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var cfg by remember(current) { mutableStateOf(current) }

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
                text = if (german) "Globales Widget-Design" else "Global Widget Theme",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            SectionLabel(if (german) "Presets" else "Presets")
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GlobalWidgetThemePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = cfg.preset == preset,
                        onClick = { cfg = GlobalWidgetThemeConfig.forPreset(preset) },
                        label = {
                            Text(
                                text = when (preset) {
                                    GlobalWidgetThemePreset.DOMAIN_BESPOKE -> if (german) "Bespoke" else "Domain Bespoke"
                                    GlobalWidgetThemePreset.LIQUID_GLASS_MODERN -> "Liquid Glass"
                                    GlobalWidgetThemePreset.M3_EXPRESSIVE -> "M3 Expressive"
                                    GlobalWidgetThemePreset.MINIMAL_PIXEL -> "Minimal"
                                    GlobalWidgetThemePreset.HIGH_CONTRAST_PRO -> "High Contrast"
                                },
                                fontSize = 12.sp,
                            )
                        },
                    )
                }
            }

            SectionLabel(if (german) "Oberfläche" else "Surface")
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WidgetSurfaceStyle.entries.forEach { st ->
                    FilterChip(
                        selected = cfg.surfaceStyle == st,
                        onClick = { cfg = cfg.copy(surfaceStyle = st) },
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
                        selected = cfg.shapePreset == sh,
                        onClick = { cfg = cfg.copy(shapePreset = sh) },
                        label = { Text(sh.label(german), fontSize = 12.sp) },
                    )
                }
            }

            SectionLabel(if (german) "Dichte" else "Density")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WidgetDensity.entries.forEach { d ->
                    FilterChip(
                        selected = cfg.density == d,
                        onClick = { cfg = cfg.copy(density = d) },
                        label = { Text(d.label(german), fontSize = 12.sp) },
                    )
                }
            }

            SectionLabel("${if (german) "Standard-Deckkraft" else "Default opacity"} · ${(cfg.containerAlpha * 100).toInt()}%")
            Slider(
                value = cfg.containerAlpha,
                onValueChange = { cfg = cfg.copy(containerAlpha = it) },
                valueRange = 0.20f..1.0f,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                    Text(if (german) "Abbrechen" else "Cancel")
                }
                Button(
                    onClick = {
                        onSave(cfg)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (german) "Übernehmen" else "Apply")
                }
            }
        }
    }
}
