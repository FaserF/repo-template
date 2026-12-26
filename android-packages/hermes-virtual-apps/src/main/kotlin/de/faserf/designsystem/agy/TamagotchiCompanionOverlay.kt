// SPDX-License-Identifier: MIT
package de.faserf.designsystem.agy

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.faserf.agy.mascot.MascotMood
import de.faserf.agy.mascot.TamagotchiSoulEngine
import de.faserf.agy.mascot.TamagotchiSoulState
import de.faserf.agy.mascot.ZeroGSeason
import de.faserf.agy.mascot.ZeroGWeather
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Global opt-in Tamagotchi companion overlay.
 *
 * - On **Android TV** (`isTv = true`), the passive edge sprite sets `canFocus = false` so it
 *   NEVER steals D-Pad focus; users open the interaction card via header/long-press shortcut.
 * - On **Touch / Phone** (`isTv = false`), uses a single `awaitEachGesture` detector with
 *   clean tap-vs-drag slop detection, full-screen dp-clamped bounds, edge snapping, and haptics.
 */
@Composable
fun TamagotchiCompanionOverlay(
    soul: TamagotchiSoulState,
    isTv: Boolean,
    menuOpen: Boolean,
    onToggleMenu: (Boolean) -> Unit,
    onPet: () -> Unit,
    onFeedCube: () -> Unit,
    onOpenWardrobe: () -> Unit,
    onOpenAgents: () -> Unit,
    season: ZeroGSeason = ZeroGSeason.WINTER,
    weather: ZeroGWeather = ZeroGWeather.CLEAR,
    lang: String = "en",
    quipOverride: String? = null,
    reducedMotion: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val spriteSizeDp = if (isTv) 68.dp else 60.dp
    val edgePadDp = if (isTv) 24.dp else 12.dp
    val topSafeDp = 56.dp
    val bottomSafeDp = if (isTv) 24.dp else 112.dp

    val dragX = remember { Animatable(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var reactionPop by remember { mutableStateOf(false) }
    val popScale = remember { Animatable(1f) }
    val mood = soul.mood
    val bubbleText = quipOverride?.takeIf { it.isNotBlank() }
        ?: soul.lastQuip.takeIf { it.isNotBlank() }
        ?: TamagotchiSoulEngine.defaultQuip(mood, lang)
    val de = lang.startsWith("de", ignoreCase = true)

    fun triggerBounce() {
        reactionPop = true
        scope.launch {
            popScale.snapTo(1.18f)
            popScale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
            reactionPop = false
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val maxWpx = with(density) { (maxWidth - spriteSizeDp - edgePadDp * 2).coerceAtLeast(0.dp).toPx() }
        val minYpx = with(density) { -(maxHeight - spriteSizeDp - topSafeDp - bottomSafeDp).coerceAtLeast(0.dp).toPx() }
        val maxYpx = 0f

        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = edgePadDp, bottom = bottomSafeDp)
                .offset { IntOffset(dragX.value.roundToInt(), dragY.roundToInt()) }
                .graphicsLayer {
                    scaleX = popScale.value
                    scaleY = popScale.value
                }
                .focusProperties { canFocus = false }
                .let { base ->
                    if (isTv) {
                        base
                    } else {
                        base.pointerInput(maxWpx, minYpx) {
                            val slop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                var totalDx = 0f
                                var totalDy = 0f
                                var isDragging = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    val delta = change.positionChange()
                                    totalDx += delta.x
                                    totalDy += delta.y
                                    if (!isDragging && hypot(totalDx, totalDy) > slop) {
                                        isDragging = true
                                    }
                                    if (isDragging) {
                                        change.consume()
                                        scope.launch {
                                            dragX.snapTo((dragX.value + delta.x).coerceIn(-maxWpx, 0f))
                                        }
                                        dragY = (dragY + delta.y).coerceIn(minYpx, maxYpx)
                                    }
                                }
                                if (isDragging) {
                                    val snapTarget = if (dragX.value < -maxWpx / 2f) -maxWpx else 0f
                                    scope.launch {
                                        dragX.animateTo(snapTarget, spring(dampingRatio = Spring.DampingRatioLowBouncy))
                                    }
                                } else {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    triggerBounce()
                                    onToggleMenu(!menuOpen)
                                }
                            }
                        }
                    }
                },
        ) {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AnimatedVisibility(
                    visible = mood == MascotMood.ALERT_AGENT || mood == MascotMood.SULKY || reactionPop,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (mood == MascotMood.SULKY) Color(0xCC3F1D2E) else Color(0xCC1D2025))
                            .border(
                                BorderStroke(1.dp, if (mood == MascotMood.SULKY) Color(0xFFFB7185) else Color(0xFFA8C7FA)),
                                RoundedCornerShape(10.dp),
                            )
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        BasicText(
                            text = when {
                                reactionPop -> "♥"
                                mood == MascotMood.SULKY -> if (de) "Hmpf..." else "Hmph..."
                                else -> "!"
                            },
                            style = TextStyle(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        )
                    }
                }
                ZeroGMascotView(
                    modifier = Modifier.size(spriteSizeDp),
                    mood = mood,
                    hat = soul.equippedHat,
                    season = season,
                    weather = weather,
                    reducedMotion = reducedMotion,
                    patrolAmplitude = 0.08f,
                )
            }
        }

        if (menuOpen) {
            Dialog(onDismissRequest = { onToggleMenu(false) }) {
                Column(
                    modifier = Modifier
                        .widthIn(min = 260.dp, max = 380.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xFF1D2025))
                        .border(BorderStroke(1.dp, Color(0xFF353944)), RoundedCornerShape(24.dp))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ZeroGMascotView(
                            modifier = Modifier.size(64.dp),
                            mood = mood,
                            hat = soul.equippedHat,
                            season = season,
                            weather = weather,
                            reducedMotion = reducedMotion,
                            patrolAmplitude = 0.1f,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            BasicText(
                                "Zero-G Buddy · Lv. ${soul.level}",
                                style = TextStyle(color = Color(0xFFE6E8EE), fontWeight = FontWeight.Medium, fontSize = 16.sp),
                            )
                            BasicText(
                                "⚡ ${soul.energy}% · ❤ ${soul.affection}% · ${soul.totalXp} XP",
                                style = TextStyle(color = Color(0xFFA7AEBC), fontSize = 12.sp),
                            )
                        }
                    }
                    BasicText(bubbleText, style = TextStyle(color = Color(0xFFC2C7D0), fontSize = 13.sp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BuddyChip(if (de) "Streicheln" else "Pet") {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            triggerBounce()
                            onPet()
                        }
                        BuddyChip(if (de) "Code-Cube" else "Feed Cube") {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            triggerBounce()
                            onFeedCube()
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BuddyChip(if (de) "Hüte" else "Wardrobe") { onToggleMenu(false); onOpenWardrobe() }
                        BuddyChip(if (de) "Agenten" else "Agents") { onToggleMenu(false); onOpenAgents() }
                        BuddyChip(if (de) "Zu" else "Close") { onToggleMenu(false) }
                    }
                }
            }
        }
    }
}

@Composable
private fun BuddyChip(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF252830))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        BasicText(label, style = TextStyle(color = Color(0xFFE6E8EE), fontSize = 12.sp, fontWeight = FontWeight.Medium))
    }
}
