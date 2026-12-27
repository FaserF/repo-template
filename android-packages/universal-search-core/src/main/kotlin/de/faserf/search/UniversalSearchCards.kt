// SPDX-License-Identifier: MIT
package de.faserf.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.ecosystem.platform.PixelHapticsEngine
import kotlin.math.roundToInt

/** Elevated M3 Hero card for the #1 personalized Top Hit (directly actionable via tap or Enter). */
@Composable
fun UniversalTopHitCard(
    item: UniversalSearchItem,
    onSelect: (UniversalSearchItem) -> Unit,
    modifier: Modifier = Modifier,
    leadingArtwork: (@Composable () -> Unit)? = null,
    reducedMotion: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val view = LocalView.current
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = scheme.primaryContainer.copy(alpha = 0.84f),
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, scheme.primary.copy(alpha = 0.28f), RoundedCornerShape(22.dp))
            .clickable {
                runCatching { PixelHapticsEngine.confirmWave(view.context, view) }
                onSelect(item)
            },
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (leadingArtwork != null) {
                    leadingArtwork()
                } else {
                    Box(
                        modifier = Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(scheme.primary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(UniversalSearchIcons.resolve(item.iconKey, item.kind), null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(22.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = item.title,
                            color = scheme.onPrimaryContainer,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        item.badge?.takeIf { it.isNotBlank() }?.let { badge ->
                            SearchMiniBadge(badge, scheme.primary.copy(alpha = 0.22f), scheme.onPrimaryContainer)
                        }
                    }
                    if (item.subtitle.isNotBlank()) {
                        Text(
                            text = item.subtitle,
                            color = scheme.onPrimaryContainer.copy(alpha = 0.80f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                InlineControlTrailing(item = item, onAnyInteraction = { onSelect(item.copy(onPrimaryAction = {})) })
            }
            InlineControlExpandable(item = item, reducedMotion = reducedMotion)
        }
    }
}

/** Rich M3 Expressive result row supporting inline toggles, sliders, climate steppers, covers & actions. */
@Composable
fun UniversalSearchResultRow(
    item: UniversalSearchItem,
    onSelect: (UniversalSearchItem) -> Unit,
    modifier: Modifier = Modifier,
    leadingArtwork: (@Composable () -> Unit)? = null,
    reducedMotion: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val view = LocalView.current
    val isActiveDevice = when (val ctrl = item.inlineControl) {
        is InlineControl.Toggle -> ctrl.checked && item.kind == SearchResultKind.HA_DEVICE
        is InlineControl.LightSlider -> ctrl.isOn
        is InlineControl.MediaTransport -> ctrl.isPlaying
        is InlineControl.CoverControls -> ctrl.isOpen
        else -> false
    }
    val containerColor by animateColorAsState(
        targetValue = if (isActiveDevice) scheme.secondaryContainer.copy(alpha = 0.72f) else scheme.surfaceContainerHigh.copy(alpha = 0.74f),
        animationSpec = if (reducedMotion) snap() else FaserfMotion.fastTween(),
        label = "search_row_bg",
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(containerColor)
            .border(
                width = if (isActiveDevice) 1.dp else 0.5.dp,
                color = if (isActiveDevice) scheme.primary.copy(alpha = 0.35f) else scheme.outlineVariant.copy(alpha = 0.18f),
                shape = RoundedCornerShape(18.dp),
            )
            .clickable {
                runCatching { PixelHapticsEngine.elasticTick(view.context, view) }
                onSelect(item)
            }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (leadingArtwork != null) {
                leadingArtwork()
            } else {
                val iconBg = when {
                    isActiveDevice -> Color(0x33FDE047)
                    item.kind == SearchResultKind.FINANCE_INVOICE -> scheme.tertiaryContainer.copy(alpha = 0.75f)
                    else -> scheme.surfaceContainerHighest.copy(alpha = 0.85f)
                }
                val iconTint = if (isActiveDevice && item.iconKey == "light") Color(0xFFFACC15) else scheme.primary
                Box(
                    modifier = Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(iconBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(UniversalSearchIcons.resolve(item.iconKey, item.kind), null, tint = iconTint, modifier = Modifier.size(19.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = item.title,
                        color = scheme.onSurface,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    item.badge?.takeIf { it.isNotBlank() }?.let { badge ->
                        SearchMiniBadge(badge, scheme.primaryContainer.copy(alpha = 0.85f), scheme.onPrimaryContainer)
                    }
                }
                if (item.subtitle.isNotBlank()) {
                    Text(
                        text = item.subtitle,
                        color = scheme.onSurfaceVariant,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            InlineControlTrailing(item = item, onAnyInteraction = {})
        }
        InlineControlExpandable(item = item, reducedMotion = reducedMotion)
    }
}

@Composable
private fun InlineControlTrailing(item: UniversalSearchItem, onAnyInteraction: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val view = LocalView.current
    when (val ctrl = item.inlineControl) {
        is InlineControl.Toggle -> Switch(
            checked = ctrl.checked,
            onCheckedChange = {
                runCatching { PixelHapticsEngine.springDetent(view.context, view) }
                ctrl.onToggle()
                onAnyInteraction()
            },
        )
        is InlineControl.LightSlider -> Switch(
            checked = ctrl.isOn,
            onCheckedChange = {
                runCatching { PixelHapticsEngine.springDetent(view.context, view) }
                ctrl.onToggle()
                onAnyInteraction()
            },
        )
        is InlineControl.ClimateStep -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            IconButton(onClick = { ctrl.onDelta(-0.5) }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Remove, "Down", tint = scheme.onSurface, modifier = Modifier.size(16.dp))
            }
            Text("${"%.1f".format(ctrl.targetTemp)}°", color = scheme.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            IconButton(onClick = { ctrl.onDelta(0.5) }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Add, "Up", tint = scheme.onSurface, modifier = Modifier.size(16.dp))
            }
        }
        is InlineControl.MediaTransport -> IconButton(
            onClick = { ctrl.onPlayPause() },
            modifier = Modifier.size(36.dp).clip(CircleShape).background(scheme.primary.copy(alpha = 0.16f)),
        ) {
            Icon(
                if (ctrl.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (ctrl.isPlaying) "Pause" else "Play",
                tint = scheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        is InlineControl.CoverControls -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = ctrl.onOpen, modifier = Modifier.size(32.dp).clip(CircleShape).background(scheme.surfaceContainerHighest)) {
                Icon(Icons.Rounded.KeyboardArrowUp, "Open", tint = scheme.onSurface, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = ctrl.onClose, modifier = Modifier.size(32.dp).clip(CircleShape).background(scheme.surfaceContainerHighest)) {
                Icon(Icons.Rounded.KeyboardArrowDown, "Close", tint = scheme.onSurface, modifier = Modifier.size(18.dp))
            }
        }
        is InlineControl.QuickActions -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ctrl.actions.take(3).forEach { act ->
                IconButton(
                    onClick = {
                        runCatching { PixelHapticsEngine.elasticTick(view.context, view) }
                        act.onClick()
                    },
                    modifier = Modifier.size(34.dp).clip(CircleShape).background(scheme.primary.copy(alpha = 0.14f)),
                ) {
                    Icon(UniversalSearchIcons.resolve(act.iconKey), act.label, tint = scheme.primary, modifier = Modifier.size(17.dp))
                }
            }
        }
        InlineControl.None -> {
            if (item.kind == SearchResultKind.LAUNCHER_SETTING || item.kind == SearchResultKind.PAPERLESS_DOC) {
                Icon(Icons.Rounded.ArrowForward, null, tint = scheme.onSurfaceVariant.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun InlineControlExpandable(item: UniversalSearchItem, reducedMotion: Boolean) {
    val ctrl = item.inlineControl
    val showSlider = ctrl is InlineControl.LightSlider && ctrl.isOn && ctrl.brightnessPct >= 0
    AnimatedVisibility(
        visible = showSlider,
        enter = if (reducedMotion) fadeIn(snap()) else expandVertically(FaserfMotion.spatialSnappy()) + fadeIn(FaserfMotion.fastTween()),
        exit = if (reducedMotion) fadeOut(snap()) else shrinkVertically(FaserfMotion.fastTween()) + fadeOut(FaserfMotion.fastTween()),
    ) {
        if (ctrl is InlineControl.LightSlider) {
            var localPct by remember(ctrl.brightnessPct) { mutableFloatStateOf(ctrl.brightnessPct.toFloat()) }
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("${localPct.roundToInt()}%", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                Slider(
                    value = localPct,
                    onValueChange = { localPct = it },
                    onValueChangeFinished = { ctrl.onBrightnessChange(localPct.roundToInt()) },
                    valueRange = 5f..100f,
                    modifier = Modifier.weight(1f).height(28.dp),
                )
            }
        }
    }
}

@Composable
fun SearchMiniBadge(text: String, bgColor: Color, fgColor: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text, color = fgColor, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
