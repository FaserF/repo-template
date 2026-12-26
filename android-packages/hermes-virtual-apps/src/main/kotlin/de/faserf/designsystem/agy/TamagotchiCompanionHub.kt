// SPDX-License-Identifier: MIT
package de.faserf.designsystem.agy

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Checkroom
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.faserf.agy.mascot.MascotHat
import de.faserf.agy.mascot.MascotReaction
import de.faserf.agy.mascot.TamagotchiSoulEngine
import de.faserf.agy.mascot.TamagotchiSoulState
import de.faserf.agy.mascot.ZeroGSeason
import de.faserf.agy.mascot.ZeroGWeather

/**
 * Quick action tile displayed in the Zero-G Buddy Hub card.
 */
data class CompanionQuickAction(
    val id: String,
    val label: String,
    val iconKey: String,
    val onClick: () -> Unit,
)

private enum class HubTab { BUDDY, HATS }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TamagotchiCompanionHubDialog(
    soul: TamagotchiSoulState,
    bubbleText: String,
    season: ZeroGSeason,
    weather: ZeroGWeather,
    de: Boolean,
    lang: String,
    reducedMotion: Boolean,
    reaction: MascotReaction,
    reactionNonce: Int,
    xpBadgeText: String?,
    statusSummary: String,
    statusAlert: Boolean,
    quickActions: List<CompanionQuickAction>,
    onPet: () -> Unit,
    onFeedCube: () -> Unit,
    onEquipHat: ((MascotHat) -> Unit)?,
    onOpenWardrobe: () -> Unit,
    onOpenAgents: () -> Unit,
    onTuckToEdge: (() -> Unit)?,
    onHideCompanion: (() -> Unit)?,
    onOpenSettings: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var tab by remember { mutableStateOf(HubTab.BUDDY) }
    val targetXpProgress = if (soul.xpToNextLevel <= 0) 1f else {
        (soul.xpIntoLevel.toFloat() / soul.xpToNextLevel.toFloat()).coerceIn(0f, 1f)
    }
    val xpProgress by animateFloatAsState(targetXpProgress, tween(320), label = "buddy_xp")
    val energyProgress by animateFloatAsState((soul.energy / 100f).coerceIn(0f, 1f), tween(260), label = "buddy_energy")
    val affectionProgress by animateFloatAsState((soul.affection / 100f).coerceIn(0f, 1f), tween(260), label = "buddy_affection")
    val careHint = remember(soul.totalXp, soul.energy, soul.unlockedHats, lang) {
        TamagotchiSoulEngine.careBonusHint(soul, lang)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.widthIn(min = 290.dp, max = 400.dp),
            shape = RoundedCornerShape(28.dp),
            color = cs.surfaceContainerHigh,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f)),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Header: Interactive mascot + level + close button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(cs.surfaceContainer)
                            .clickable(onClick = onPet),
                        contentAlignment = Alignment.Center,
                    ) {
                        ZeroGMascotView(
                            modifier = Modifier.size(72.dp),
                            mood = soul.mood,
                            hat = soul.equippedHat,
                            season = season,
                            weather = weather,
                            reducedMotion = reducedMotion,
                            patrolAmplitude = 0.06f,
                            reaction = reaction,
                            reactionNonce = reactionNonce,
                        )
                        androidx.compose.animation.AnimatedVisibility(
                            visible = !xpBadgeText.isNullOrBlank(),
                            enter = fadeIn(tween(120)) + slideInVertically { it / 2 },
                            exit = fadeOut(tween(240)),
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = 2.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = cs.primaryContainer,
                                border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.5f)),
                            ) {
                                Text(
                                    text = xpBadgeText.orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = cs.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }

                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                "Zero-G Buddy",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Surface(shape = RoundedCornerShape(999.dp), color = cs.primaryContainer) {
                                Text(
                                    "Lv. ${soul.level}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = cs.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                        Text(
                            careHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (soul.energy <= 20) cs.error else cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        LinearProgressIndicator(
                            progress = { xpProgress },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = cs.primary,
                            trackColor = cs.surfaceContainerHighest,
                            strokeCap = StrokeCap.Round,
                        )
                        Text(
                            "${soul.totalXp} XP · " + if (de) "Tippe das Maskottchen" else "Tap mascot to pet",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = cs.onSurfaceVariant.copy(alpha = 0.8f),
                        )
                    }

                    IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = if (de) "Schließen" else "Close", tint = cs.onSurfaceVariant)
                    }
                }

                // Energy & Affection compact bars
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatBar(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.Bolt,
                        label = "${soul.energy}%",
                        progress = energyProgress,
                        barColor = if (soul.energy <= 20) cs.error else cs.primary,
                    )
                    StatBar(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.Favorite,
                        label = "${soul.affection}%",
                        progress = affectionProgress,
                        barColor = if (soul.affection <= 25) cs.error else cs.tertiary,
                    )
                }

                // Optional live context status pill + speech bubble
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = cs.surfaceContainer,
                    border = BorderStroke(
                        1.dp,
                        if (statusAlert) cs.error.copy(alpha = 0.45f) else cs.outlineVariant.copy(alpha = 0.28f),
                    ),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (statusSummary.isNotBlank()) {
                            Text(
                                text = statusSummary,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (statusAlert) cs.error else cs.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = bubbleText,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Inline mode switcher (Buddy | Hats)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.surfaceContainer)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    HubModePill(
                        selected = tab == HubTab.BUDDY,
                        icon = Icons.Rounded.AutoAwesome,
                        label = "Buddy",
                        modifier = Modifier.weight(1f),
                    ) { tab = HubTab.BUDDY }
                    HubModePill(
                        selected = tab == HubTab.HATS,
                        icon = Icons.Rounded.Checkroom,
                        label = if (de) "Hüte" else "Hats",
                        modifier = Modifier.weight(1f),
                    ) { tab = HubTab.HATS }
                }

                if (tab == HubTab.BUDDY) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onPet,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Rounded.Favorite, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(if (de) "Streicheln +12" else "Pet +12 XP", maxLines = 1, softWrap = false, fontSize = 12.sp)
                        }
                        FilledTonalButton(
                            onClick = onFeedCube,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Rounded.Bolt, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(if (de) "Cube +25" else "Cube +25 XP", maxLines = 1, softWrap = false, fontSize = 12.sp)
                        }
                    }

                    val resolvedActions = if (quickActions.isNotEmpty()) {
                        quickActions
                    } else {
                        listOfNotNull(
                            CompanionQuickAction("agents", if (de) "Agenten" else "Agents", "agents") {
                                onDismiss(); onOpenAgents()
                            },
                            CompanionQuickAction("wardrobe", if (de) "Hüte" else "Wardrobe", "hats") {
                                if (onEquipHat != null) tab = HubTab.HATS else { onDismiss(); onOpenWardrobe() }
                            },
                        )
                    }
                    if (resolvedActions.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            resolvedActions.chunked(2).forEach { pair ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    pair.forEach { act ->
                                        FilledTonalButton(
                                            onClick = { onDismiss(); act.onClick() },
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(14.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                        ) {
                                            Icon(actionIcon(act.iconKey), null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.size(6.dp))
                                            Text(act.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                                        }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    // Subtle footer actions (Tuck, Hide, Settings)
                    if (onTuckToEdge != null || onHideCompanion != null || onOpenSettings != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (onTuckToEdge != null) {
                                TextButton(onClick = { onDismiss(); onTuckToEdge() }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                    Icon(Icons.Rounded.PushPin, null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text(if (de) "Andocken" else "Tuck", fontSize = 11.sp)
                                }
                            }
                            if (onOpenSettings != null) {
                                TextButton(onClick = { onDismiss(); onOpenSettings() }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                    Icon(Icons.Rounded.Settings, null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text(if (de) "Optionen" else "Settings", fontSize = 11.sp)
                                }
                            }
                            if (onHideCompanion != null) {
                                TextButton(onClick = { onDismiss(); onHideCompanion() }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                    Icon(Icons.Rounded.VisibilityOff, null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text(if (de) "Aus" else "Hide", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MascotHat.entries.forEach { hat ->
                            val unlocked = hat in soul.unlockedHats || hat.unlockLevel <= soul.level
                            val selected = hat == soul.equippedHat
                            Surface(
                                modifier = Modifier.clickable(enabled = unlocked) {
                                    if (onEquipHat != null) onEquipHat(hat) else { onDismiss(); onOpenWardrobe() }
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = when {
                                    selected -> cs.primaryContainer
                                    unlocked -> cs.surfaceContainer
                                    else -> cs.surfaceContainerLow
                                },
                                border = if (selected) BorderStroke(1.5.dp, cs.primary) else BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.2f)),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (!unlocked) {
                                        Icon(Icons.Rounded.Lock, null, modifier = Modifier.size(12.dp), tint = cs.onSurfaceVariant.copy(alpha = 0.6f))
                                    }
                                    Text(
                                        text = if (unlocked) hat.label(lang) else "Lv.${hat.unlockLevel}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) cs.onPrimaryContainer else if (unlocked) cs.onSurface else cs.onSurfaceVariant.copy(alpha = 0.6f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatBar(
    icon: ImageVector,
    label: String,
    progress: Float,
    barColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, contentDescription = null, tint = barColor, modifier = Modifier.size(14.dp))
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.weight(1f).height(5.dp),
            color = barColor,
            trackColor = cs.surfaceContainerHighest,
            strokeCap = StrokeCap.Round,
        )
        Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = cs.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun HubModePill(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.clip(RoundedCornerShape(11.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(11.dp),
        color = if (selected) cs.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, modifier = Modifier.size(14.dp), tint = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant)
            Spacer(Modifier.size(5.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

private fun actionIcon(key: String): ImageVector = when (key) {
    "ai" -> Icons.Rounded.AutoAwesome
    "agents" -> Icons.Rounded.SmartToy
    "home" -> Icons.Rounded.Home
    "search" -> Icons.Rounded.Search
    "hats" -> Icons.Rounded.Checkroom
    else -> Icons.Rounded.AutoAwesome
}
