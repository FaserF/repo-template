package de.faserf.designsystem.lyrics

import de.faserf.designsystem.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.tokens.FaserfGlassTokens
import kotlinx.coroutines.delay

enum class LyricLinePhase { BEFORE, MOVING, AFTER }

data class LyricWord(val text: String, val startMs: Long, val endMs: Long)

data class LyricLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<LyricWord> = emptyList(),
    val romanization: String? = null,
    val translation: String? = null,
)

/**
 * Pure phase & instrumental-gap resolver ensuring non-active lines never redraw during 120Hz sweeps.
 */
object LyricPhaseResolver {
    fun phaseOf(line: LyricLine, positionMs: Long): LyricLinePhase = when {
        positionMs < line.startMs -> LyricLinePhase.BEFORE
        positionMs >= line.endMs -> LyricLinePhase.AFTER
        else -> LyricLinePhase.MOVING
    }

    fun lineProgress(line: LyricLine, positionMs: Long): Float {
        if (line.endMs <= line.startMs) return if (positionMs >= line.startMs) 1f else 0f
        return ((positionMs - line.startMs).toFloat() / (line.endMs - line.startMs).toFloat()).coerceIn(0f, 1f)
    }

    fun isInstrumentalGap(prev: LyricLine?, next: LyricLine?, positionMs: Long): Boolean {
        if (prev == null || next == null) return false
        val gap = next.startMs - prev.endMs
        return gap >= FaserfGlassTokens.LyricsInstrumentalGapMs && positionMs in prev.endMs until next.startMs
    }

    fun activeLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        val exact = lines.indexOfFirst { positionMs in it.startMs until it.endMs }
        if (exact >= 0) return exact
        val lastBefore = lines.indexOfLast { it.startMs <= positionMs }
        return lastBefore.coerceAtLeast(0)
    }
}

/**
 * Synchronized Karaoke lyrics view per Wave 6A spec 01:
 * - `BEFORE / MOVING / AFTER` redraw gate (static dim/bright lines, 3-pass feathered sweep on active)
 * - Original + `0.53×` Romanization pill + `0.67×` Translation
 * - `>5000ms` 3-dot pulsing instrumental break
 * - `37%` anchor + `25s` manual scroll auto-resume pill
 */
@Composable
fun SweptKaraokeLyricsView(
    lines: List<LyricLine>,
    positionMs: Long,
    onSeekMs: (Long) -> Unit,
    modifier: Modifier = Modifier,
    baseFontSize: TextUnit = 24.sp,
    accentColor: Color = Color(0xFF38BDF8),
    selectedIndices: Set<Int> = emptySet(),
    onToggleSelect: ((Int) -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    val reducedMotion = rememberIsReducedMotion()
    val tier = LocalFaserfGlassTier.current
    val staticMode = reducedMotion || tier == FaserfGlassTier.OLED_ZERO_BLUR
    val disableLiveSweep = staticMode || tier == FaserfGlassTier.TV_TONAL_GLASS
    val activeIdx = remember(lines, positionMs / 250L) { LyricPhaseResolver.activeLineIndex(lines, positionMs) }
    var userScrolling by remember { mutableStateOf(false) }
    var lastManualScrollMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            userScrolling = true
            lastManualScrollMs = System.currentTimeMillis()
        }
    }
    LaunchedEffect(userScrolling, lastManualScrollMs) {
        if (userScrolling) {
            delay(FaserfGlassTokens.LyricsResumeSec * 1000L)
            userScrolling = false
        }
    }
    LaunchedEffect(activeIdx, userScrolling, staticMode) {
        if (!userScrolling && activeIdx >= 0 && activeIdx < lines.size) {
            val target = (activeIdx - 1).coerceAtLeast(0)
            if (staticMode) {
                listState.scrollToItem(target)
            } else {
                listState.animateScrollToItem(target)
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(vertical = 84.dp, horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(lines, key = { idx, line -> "${idx}_${line.startMs}" }) { idx, line ->
                val phase = LyricPhaseResolver.phaseOf(line, positionMs)
                val progress = if (phase == LyricLinePhase.MOVING) LyricPhaseResolver.lineProgress(line, positionMs) else 0f
                val prev = lines.getOrNull(idx - 1)
                val showGap = LyricPhaseResolver.isInstrumentalGap(prev, line, positionMs)
                val isSelected = idx in selectedIndices

                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isSelected) accentColor.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable { if (onToggleSelect != null) onToggleSelect(idx) else onSeekMs(line.startMs) }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    if (showGap) InstrumentalBreakDots(color = accentColor, staticDots = staticMode)
                    val color = when (phase) {
                        LyricLinePhase.MOVING -> Color.White
                        LyricLinePhase.AFTER -> Color.White.copy(alpha = 0.72f)
                        LyricLinePhase.BEFORE -> Color.White.copy(alpha = 0.36f)
                    }
                    val wipeMod = if (phase == LyricLinePhase.MOVING && !disableLiveSweep) {
                        Modifier
                            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                            .drawWithContent {
                                drawContent()
                                val feather = FaserfGlassTokens.LyricsWipeFeatherDp.dp.toPx()
                                val x = size.width * progress
                                val brush = Brush.horizontalGradient(
                                    colors = listOf(Color.White, Color.White, Color.White.copy(alpha = 0.38f)),
                                    startX = (x - feather).coerceAtLeast(0f),
                                    endX = (x + feather).coerceAtMost(size.width.coerceAtLeast(1f)),
                                )
                                drawRect(brush = brush, blendMode = BlendMode.Modulate)
                            }
                    } else {
                        Modifier
                    }
                    BasicText(
                        text = line.text,
                        style = TextStyle(
                            color = color,
                            fontSize = if (phase == LyricLinePhase.MOVING) baseFontSize * 1.08f else baseFontSize,
                            fontWeight = if (phase == LyricLinePhase.MOVING) FontWeight.Bold else FontWeight.Medium,
                        ),
                        modifier = wipeMod,
                    )
                    if (!line.romanization.isNullOrBlank()) {
                        BasicText(
                            text = line.romanization,
                            style = TextStyle(color = Color(0xCCCBD5E1), fontSize = baseFontSize * 0.53f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    if (!line.translation.isNullOrBlank()) {
                        BasicText(
                            text = line.translation,
                            style = TextStyle(color = Color(0xB394A3B8), fontSize = baseFontSize * 0.67f),
                        )
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = userScrolling && activeIdx >= 0,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(accentColor.copy(alpha = 0.90f))
                    .clickable { userScrolling = false }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                BasicText(stringResource(R.string.ds_sync_lyrics), style = TextStyle(color = Color(0xFF020617), fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
            }
        }
    }
}

@Composable
private fun InstrumentalBreakDots(color: Color, staticDots: Boolean) {
    if (staticDots) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            repeat(3) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(color.copy(alpha = 0.75f)))
            }
        }
        return
    }
    val transition = rememberInfiniteTransition(label = "instrumental_dots")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        repeat(3) { idx ->
            val alpha by transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(700, delayMillis = idx * 180),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "dot_$idx",
            )
            Box(Modifier.size(10.dp).clip(CircleShape).background(color.copy(alpha = alpha)))
        }
    }
}
