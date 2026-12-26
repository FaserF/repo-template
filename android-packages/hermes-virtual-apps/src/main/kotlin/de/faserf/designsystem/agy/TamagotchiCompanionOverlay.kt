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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.agy.mascot.MascotHat
import de.faserf.agy.mascot.MascotMood
import de.faserf.agy.mascot.MascotReaction
import de.faserf.agy.mascot.TamagotchiSoulEngine
import de.faserf.agy.mascot.TamagotchiSoulState
import de.faserf.agy.mascot.ZeroGSeason
import de.faserf.agy.mascot.ZeroGWeather
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Global opt-in Tamagotchi companion overlay.
 *
 * - On **Android TV** (`isTv = true`), the passive edge sprite keeps `canFocus = false` so it
 *   NEVER steals D-Pad focus.
 * - On **Touch / Phone** (`isTv = false`), tracks root-space deltas synchronously to prevent drag
 *   jitter, clears the dock via `bottomClearanceDp`, supports single-tap Hub, double-tap direct
 *   pet, long-press edge-tuck handle, and persists position via callbacks.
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
    bottomClearanceDp: Dp = if (isTv) 24.dp else 180.dp,
    initialEdgeRight: Boolean = true,
    initialVerticalFraction: Float = 0f,
    initialTucked: Boolean = false,
    onPositionChanged: ((edgeRight: Boolean, verticalFraction: Float) -> Unit)? = null,
    onTuckedChanged: ((Boolean) -> Unit)? = null,
    statusSummary: String = "",
    statusAlert: Boolean = false,
    quickActions: List<CompanionQuickAction> = emptyList(),
    onEquipHat: ((MascotHat) -> Unit)? = null,
    onHideCompanion: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val spriteSizeDp = if (isTv) 68.dp else 58.dp
    val edgePadDp = if (isTv) 24.dp else 12.dp
    val topSafeDp = 56.dp

    var edgeRight by remember(initialEdgeRight) { mutableStateOf(initialEdgeRight) }
    var tucked by remember(initialTucked) { mutableStateOf(initialTucked) }
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val snapAnimX = remember { Animatable(0f) }
    var isDraggingNow by remember { mutableStateOf(false) }

    var reaction by remember { mutableStateOf(MascotReaction.NONE) }
    var reactionNonce by remember { mutableIntStateOf(0) }
    var xpBadgeText by remember { mutableStateOf<String?>(null) }
    var xpBadgeToken by remember { mutableIntStateOf(0) }
    var lastTapMs by remember { mutableLongStateOf(0L) }
    var pendingSingleTapJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var prevLevel by remember { mutableIntStateOf(soul.level) }
    val popScale = remember { Animatable(1f) }

    val mood = soul.mood
    val bubbleText = quipOverride?.takeIf { it.isNotBlank() }
        ?: soul.lastQuip.takeIf { it.isNotBlank() }
        ?: TamagotchiSoulEngine.defaultQuip(mood, lang)
    val de = lang.startsWith("de", ignoreCase = true)

    fun fireReaction(kind: MascotReaction, badge: String? = null) {
        reaction = kind
        reactionNonce++
        if (!badge.isNullOrBlank()) {
            xpBadgeText = badge
            xpBadgeToken++
        }
        scope.launch {
            popScale.snapTo(if (kind == MascotReaction.LEVEL_UP) 1.24f else 1.16f)
            popScale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
        }
    }

    LaunchedEffect(soul.level) {
        if (soul.level > prevLevel) {
            fireReaction(MascotReaction.LEVEL_UP, "Lv. ${soul.level}!")
        }
        prevLevel = soul.level
    }

    LaunchedEffect(xpBadgeToken) {
        if (xpBadgeToken > 0 && xpBadgeText != null) {
            delay(1_150L)
            xpBadgeText = null
        }
    }

    val performPet: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        fireReaction(MascotReaction.PET, "+12 XP ♥")
        onPet()
    }
    val performFeed: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        fireReaction(MascotReaction.FEED, "+25 XP ⚡")
        onFeedCube()
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val maxWpx = with(density) { (maxWidth - spriteSizeDp - edgePadDp * 2).coerceAtLeast(0.dp).toPx() }
        val maxYSpanPx = with(density) { (maxHeight - spriteSizeDp - topSafeDp - bottomClearanceDp).coerceAtLeast(0.dp).toPx() }
        val minYpx = -maxYSpanPx

        LaunchedEffect(maxWpx, maxYSpanPx, initialEdgeRight, initialVerticalFraction) {
            val baseX = if (initialEdgeRight) 0f else -maxWpx
            dragOffsetX = baseX
            snapAnimX.snapTo(baseX)
            dragOffsetY = -(maxYSpanPx * initialVerticalFraction.coerceIn(0f, 1f))
        }

        val currentX = if (isDraggingNow) dragOffsetX else snapAnimX.value
        val currentY = dragOffsetY.coerceIn(minYpx, 0f)

        if (tucked && !isTv) {
            val handleShape = if (edgeRight) RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp) else RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp)
            Box(
                modifier = Modifier
                    .align(if (edgeRight) Alignment.BottomEnd else Alignment.BottomStart)
                    .padding(bottom = bottomClearanceDp)
                    .offset { IntOffset(0, currentY.roundToInt()) }
                    .width(22.dp)
                    .height(52.dp)
                    .clip(handleShape)
                    .background(if (statusAlert) cs.errorContainer.copy(alpha = 0.9f) else cs.surfaceContainerHigh.copy(alpha = 0.88f))
                    .border(BorderStroke(1.dp, if (statusAlert) cs.error else cs.primary.copy(alpha = 0.5f)), handleShape)
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        tucked = false
                        onTuckedChanged?.invoke(false)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (statusAlert) "!" else if (edgeRight) "‹" else "›",
                    color = if (statusAlert) cs.onErrorContainer else cs.primary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        } else {
            // Full-size transparent gesture layer prevents shifted local coordinate jitter during drag.
            val spriteLeftDp = with(density) { (maxWidth - edgePadDp - spriteSizeDp + currentX.toDp()).coerceAtLeast(0.dp) }
            val spriteTopDp = with(density) { (maxHeight - bottomClearanceDp - spriteSizeDp + currentY.toDp()).coerceAtLeast(0.dp) }

            Box(
                modifier = Modifier
                    .offset(x = spriteLeftDp, y = spriteTopDp)
                    .graphicsLayer {
                        scaleX = popScale.value
                        scaleY = popScale.value
                    }
                    .focusProperties { canFocus = false }
                    .let { base ->
                        if (isTv) {
                            base
                        } else {
                            base.pointerInput(maxWpx, maxYSpanPx) {
                                val slop = viewConfiguration.touchSlop
                                val longPressMs = viewConfiguration.longPressTimeoutMillis
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val downTime = System.currentTimeMillis()
                                    var prevScreenX = down.position.x
                                    var prevScreenY = down.position.y
                                    var accX = 0f
                                    var accY = 0f
                                    var dragging = false
                                    var longPressed = false
                                    val lpJob = scope.launch {
                                        delay(longPressMs)
                                        if (!dragging) {
                                            longPressed = true
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            tucked = true
                                            onTuckedChanged?.invoke(true)
                                        }
                                    }
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) {
                                            change.consume()
                                            break
                                        }
                                        val dx = change.position.x - prevScreenX
                                        val dy = change.position.y - prevScreenY
                                        prevScreenX = change.position.x
                                        prevScreenY = change.position.y
                                        accX += dx
                                        accY += dy
                                        if (!dragging && !longPressed && hypot(accX, accY) > slop) {
                                            dragging = true
                                            lpJob.cancel()
                                            isDraggingNow = true
                                            dragOffsetX = snapAnimX.value
                                        }
                                        if (dragging) {
                                            change.consume()
                                            val nextX = (dragOffsetX + dx).coerceIn(-maxWpx, 0f)
                                            val nextY = (dragOffsetY + dy).coerceIn(minYpx, 0f)
                                            val appliedDx = nextX - dragOffsetX
                                            val appliedDy = nextY - dragOffsetY
                                            dragOffsetX = nextX
                                            dragOffsetY = nextY
                                            // Keep prevScreen relative to the freshly shifted local origin
                                            prevScreenX -= appliedDx
                                            prevScreenY -= appliedDy
                                        }
                                    }
                                    lpJob.cancel()
                                    if (longPressed) return@awaitEachGesture
                                    if (dragging) {
                                        val snapRight = dragOffsetX >= -maxWpx / 2f
                                        val targetX = if (snapRight) 0f else -maxWpx
                                        val vFrac = if (maxYSpanPx > 0f) (-dragOffsetY / maxYSpanPx).coerceIn(0f, 1f) else 0f
                                        edgeRight = snapRight
                                        isDraggingNow = false
                                        scope.launch {
                                            snapAnimX.snapTo(dragOffsetX)
                                            snapAnimX.animateTo(targetX, spring(dampingRatio = Spring.DampingRatioLowBouncy))
                                            dragOffsetX = targetX
                                        }
                                        onPositionChanged?.invoke(snapRight, vFrac)
                                    } else {
                                        val now = System.currentTimeMillis()
                                        if (now - downTime < longPressMs) {
                                            if (now - lastTapMs <= 270L) {
                                                pendingSingleTapJob?.cancel()
                                                lastTapMs = 0L
                                                performPet()
                                            } else {
                                                lastTapMs = now
                                                pendingSingleTapJob?.cancel()
                                                pendingSingleTapJob = scope.launch {
                                                    delay(260L)
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    fireReaction(MascotReaction.TAP)
                                                    onToggleMenu(!menuOpen)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
            ) {
                Column(horizontalAlignment = if (edgeRight) Alignment.End else Alignment.Start, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    AnimatedVisibility(
                        visible = !xpBadgeText.isNullOrBlank() || statusAlert || mood == MascotMood.ALERT_AGENT || mood == MascotMood.SULKY,
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = when {
                                !xpBadgeText.isNullOrBlank() -> cs.primaryContainer
                                mood == MascotMood.SULKY || statusAlert -> Color(0xCC3F1D2E)
                                else -> cs.surfaceContainerHigh.copy(alpha = 0.92f)
                            },
                            border = BorderStroke(
                                1.dp,
                                when {
                                    !xpBadgeText.isNullOrBlank() -> cs.primary.copy(alpha = 0.6f)
                                    mood == MascotMood.SULKY || statusAlert -> Color(0xFFFB7185)
                                    else -> cs.primary.copy(alpha = 0.5f)
                                },
                            ),
                        ) {
                            Text(
                                text = when {
                                    !xpBadgeText.isNullOrBlank() -> xpBadgeText.orEmpty()
                                    mood == MascotMood.SULKY -> if (de) "Hmpf..." else "Hmph..."
                                    else -> "!"
                                },
                                color = if (!xpBadgeText.isNullOrBlank()) cs.onPrimaryContainer else Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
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
                        reaction = reaction,
                        reactionNonce = reactionNonce,
                    )
                }
            }
        }

        if (menuOpen) {
            TamagotchiCompanionHubDialog(
                soul = soul,
                bubbleText = bubbleText,
                season = season,
                weather = weather,
                de = de,
                lang = lang,
                reducedMotion = reducedMotion,
                reaction = reaction,
                reactionNonce = reactionNonce,
                xpBadgeText = xpBadgeText,
                statusSummary = statusSummary,
                statusAlert = statusAlert,
                quickActions = quickActions,
                onPet = performPet,
                onFeedCube = performFeed,
                onEquipHat = onEquipHat,
                onOpenWardrobe = onOpenWardrobe,
                onOpenAgents = onOpenAgents,
                onTuckToEdge = if (isTv) null else ({ tucked = true; onTuckedChanged?.invoke(true) }),
                onHideCompanion = onHideCompanion,
                onOpenSettings = onOpenSettings,
                onDismiss = { onToggleMenu(false) },
            )
        }
    }
}
