// SPDX-License-Identifier: MIT
package de.faserf.designsystem.agy

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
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
import kotlin.math.roundToInt

/**
 * Global opt-in Tamagotchi companion overlay.
 *
 * - On **Android TV** (`isTv = true`), the passive edge sprite sets `canFocus = false` so it
 *   NEVER steals D-Pad focus; users open the interaction card via header/long-press shortcut.
 * - On **Touch / Phone** (`isTv = false`), the sprite is draggable and tappable.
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
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val mood = soul.mood
    val bubbleText = quipOverride?.takeIf { it.isNotBlank() }
        ?: soul.lastQuip.takeIf { it.isNotBlank() }
        ?: TamagotchiSoulEngine.defaultQuip(mood, lang)
    val de = lang.startsWith("de", ignoreCase = true)

    Box(modifier = modifier.fillMaxSize()) {
        // Passive edge companion (never steals D-Pad focus on TV)
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = if (isTv) 28.dp else 14.dp, bottom = if (isTv) 24.dp else 108.dp)
                .offset { IntOffset(dragX.roundToInt(), dragY.roundToInt()) }
                .focusProperties { canFocus = false }
                .let { base ->
                    if (isTv) {
                        base
                    } else {
                        base
                            .pointerInput(Unit) {
                                detectDragGestures { change, amount ->
                                    change.consume()
                                    dragX = (dragX + amount.x).coerceIn(-360f, 12f)
                                    dragY = (dragY + amount.y).coerceIn(-680f, 24f)
                                }
                            }
                            .clickable { onToggleMenu(!menuOpen) }
                    }
                },
        ) {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AnimatedVisibility(
                    visible = mood == MascotMood.ALERT_AGENT || mood == MascotMood.SULKY,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (mood == MascotMood.SULKY) Color(0xCC3F1D2E) else Color(0xCC3B2F0B))
                            .border(
                                BorderStroke(1.dp, if (mood == MascotMood.SULKY) Color(0xFFFB7185) else Color(0xFFFBBF24)),
                                RoundedCornerShape(10.dp),
                            )
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        BasicText(
                            text = if (mood == MascotMood.SULKY) (if (de) "Hmpf..." else "Hmph...") else "!",
                            style = TextStyle(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        )
                    }
                }
                ZeroGMascotView(
                    modifier = Modifier.size(if (isTv) 68.dp else 62.dp),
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
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xF00E1422))
                        .border(BorderStroke(1.dp, Color(0x556D8DFF)), RoundedCornerShape(20.dp))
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
                                style = TextStyle(color = Color(0xFFEEF2F9), fontWeight = FontWeight.Bold, fontSize = 16.sp),
                            )
                            BasicText(
                                "⚡ ${soul.energy}% · ❤ ${soul.affection}% · ${soul.totalXp} XP",
                                style = TextStyle(color = Color(0xFF94A3B8), fontSize = 12.sp),
                            )
                        }
                    }
                    BasicText(bubbleText, style = TextStyle(color = Color(0xFFCBD5E1), fontSize = 13.sp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BuddyChip(if (de) "Streicheln" else "Pet", onPet)
                        BuddyChip(if (de) "Code-Cube" else "Feed Cube", onFeedCube)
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
            .background(Color(0xFF1E293B), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        BasicText(label, style = TextStyle(color = Color(0xFFEEF2F9), fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
    }
}
