// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.designsystem.media

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tv.LocalFaserfTvGraphicsTier

/** UI-layer word-by-word lyric entry decoupled from `media-core` to keep module boundaries clean. */
@Immutable
data class ExpressiveLyricLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<ExpressiveLyricWord> = emptyList(),
    val isDuet: Boolean = false,
    val isBacking: Boolean = false,
)

@Immutable
data class ExpressiveLyricWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

/**
 * M3 Expressive morphing Play/Pause control transitioning between circle (paused)
 * and rounded squircle (playing) with spring feedback and TV D-pad focus support.
 */
@Composable
fun MorphingPlayPauseButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    isTv: Boolean = false,
) {
    val corner by animateDpAsState(
        targetValue = if (isPlaying) size * 0.28f else size * 0.5f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 420f),
        label = "morphPlayCorner",
    )
    val scale by animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.96f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 380f),
        label = "morphPlayScale",
    )
    val shape = RoundedCornerShape(corner)
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(accentColor)
            .let { if (isTv) it.faserfFocus(shape = shape, accent = Color.White) else it }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (isPlaying) "Pause" else "Play",
            tint = contentColor,
            modifier = Modifier.size(size * 0.52f),
        )
    }
}

/** 3-bar dancing equalizer indicator shown on the active track card/row. */
@Composable
fun AnimatedPlayingEqIcon(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val transition = rememberInfiniteTransition(label = "eqBars")
    val b1 by transition.animateFloat(0.30f, 1.0f, infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse), label = "b1")
    val b2 by transition.animateFloat(0.95f, 0.25f, infiniteRepeatable(tween(360, easing = LinearEasing), RepeatMode.Reverse), label = "b2")
    val b3 by transition.animateFloat(0.45f, 0.92f, infiniteRepeatable(tween(510, easing = LinearEasing), RepeatMode.Reverse), label = "b3")
    Row(
        modifier = modifier.height(14.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        listOf(if (isPlaying) b1 else 0.35f, if (isPlaying) b2 else 0.65f, if (isPlaying) b3 else 0.45f).forEach { frac ->
            Box(
                Modifier
                    .width(3.dp)
                    .height(14.dp * frac.coerceIn(0.2f, 1f))
                    .clip(RoundedCornerShape(2.dp))
                    .background(color),
            )
        }
    }
}

/**
 * Ambient beat-synced fluid radial backdrop that degrades automatically to a cheap
 * 2-stop static gradient on low-power TV hardware (`!supportsRenderEffectBlur`).
 */
@Composable
fun BeatSyncFluidBackdrop(
    primaryColor: Color,
    secondaryColor: Color,
    beatEnergy: Float = 0f,
    isTv: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val tier = LocalFaserfTvGraphicsTier.current
    val pulse = beatEnergy.coerceIn(0f, 1f)
    if (isTv && !tier.supportsRenderEffectBlur) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(primaryColor.copy(alpha = 0.42f + pulse * 0.12f), Color(0xFF06080F)),
                    ),
                ),
        )
        return
    }
    Canvas(modifier = modifier.fillMaxSize().background(Color(0xFF06080F))) {
        val w = size.width
        val h = size.height
        val r1 = maxOf(w, h) * (0.55f + pulse * 0.14f)
        val r2 = maxOf(w, h) * (0.48f + pulse * 0.10f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(primaryColor.copy(alpha = 0.50f + pulse * 0.18f), Color.Transparent),
                center = Offset(w * 0.22f, h * 0.28f),
                radius = r1,
            ),
            radius = r1,
            center = Offset(w * 0.22f, h * 0.28f),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(secondaryColor.copy(alpha = 0.42f + pulse * 0.14f), Color.Transparent),
                center = Offset(w * 0.80f, h * 0.68f),
                radius = r2,
            ),
            radius = r2,
            center = Offset(w * 0.80f, h * 0.68f),
        )
    }
}

/** Compact audiophile Signal Path badge (`BIT-PERFECT` / `LOSSLESS` / `DSP` + score). */
@Composable
fun SignalPathFidelityBadge(
    label: String,
    isBitPerfect: Boolean,
    score: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
) {
    val accent = if (isBitPerfect) Color(0xFF34D399) else Color(0xFF60A5FA)
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = accent.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
        modifier = modifier.let { if (isTv) it.faserfFocus(CircleShape, accent = accent) else it },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = if (isBitPerfect) Icons.Rounded.Verified else Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = "$label · $score",
                color = accent,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

/**
 * Word-by-word karaoke lyrics panel with duet alignment, tap/D-pad seek,
 * `+/- 100ms` sync offset editor, and quote share action.
 */
@Composable
fun WordByWordLyricsPanel(
    lines: List<ExpressiveLyricLine>,
    positionMs: Long,
    offsetMs: Long,
    onSeekMs: (Long) -> Unit,
    onAdjustOffsetMs: (Long) -> Unit,
    onShareLine: ((String) -> Unit)? = null,
    isTv: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val adjusted = positionMs + offsetMs
    val activeIdx = lines.indexOfLast { adjusted >= it.startMs }
    val listState = rememberLazyListState()
    LaunchedEffect(activeIdx) {
        if (activeIdx >= 0) runCatching { listState.animateScrollToItem((activeIdx - 2).coerceAtLeast(0)) }
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Sync ${if (offsetMs >= 0) "+$offsetMs" else "$offsetMs"} ms", color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onAdjustOffsetMs(-100L) }, modifier = Modifier.size(32.dp).let { if (isTv) it.faserfFocus(CircleShape, accent = Color.White) else it }) {
                    Icon(Icons.Rounded.Remove, "Lyrics -100ms", tint = Color.White, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = { onAdjustOffsetMs(+100L) }, modifier = Modifier.size(32.dp).let { if (isTv) it.faserfFocus(CircleShape, accent = Color.White) else it }) {
                    Icon(Icons.Rounded.Add, "Lyrics +100ms", tint = Color.White, modifier = Modifier.size(16.dp))
                }
                if (onShareLine != null && activeIdx in lines.indices) {
                    IconButton(onClick = { onShareLine(lines[activeIdx].text) }, modifier = Modifier.size(32.dp).let { if (isTv) it.faserfFocus(CircleShape, accent = Color.White) else it }) {
                        Icon(Icons.Rounded.Share, "Share lyric quote", tint = Color.White, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f),
        ) {
            itemsIndexed(lines, key = { i, l -> "${i}_${l.startMs}" }) { idx, line ->
                val isActive = idx == activeIdx
                val align = if (line.isDuet) TextAlign.End else TextAlign.Start
                val fg = when {
                    isActive -> Color.White
                    line.isBacking -> Color.White.copy(alpha = 0.42f)
                    else -> Color.White.copy(alpha = 0.52f)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .let { if (isTv) it.faserfFocus(RoundedCornerShape(10.dp), accent = Color.White) else it }
                        .clickable { onSeekMs(line.startMs) }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    if (isActive && line.words.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (line.isDuet) Arrangement.End else Arrangement.Start,
                        ) {
                            line.words.forEach { w ->
                                val passed = adjusted >= w.startMs
                                Text(
                                    text = "${w.text} ",
                                    color = if (passed) Color.White else Color.White.copy(alpha = 0.44f),
                                    fontSize = if (isTv) 20.sp else 17.sp,
                                    fontWeight = if (passed) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        Text(
                            text = line.text,
                            color = fg,
                            textAlign = align,
                            fontSize = if (isActive) (if (isTv) 21.sp else 18.sp) else (if (isTv) 16.sp else 14.sp),
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}
