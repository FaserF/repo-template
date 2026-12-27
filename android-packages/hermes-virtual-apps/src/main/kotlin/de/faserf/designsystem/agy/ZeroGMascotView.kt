// SPDX-License-Identifier: MIT
package de.faserf.designsystem.agy

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import de.faserf.agy.mascot.MascotHat
import de.faserf.agy.mascot.MascotMood
import de.faserf.agy.mascot.MascotReaction
import de.faserf.agy.mascot.ZeroGSceneMath
import de.faserf.agy.mascot.ZeroGSeason
import de.faserf.agy.mascot.ZeroGWeather
import de.faserf.designsystem.glass.rememberIsLifecycleAtLeast
import de.faserf.designsystem.glass.rememberIsPowerSaveMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Animated Compose port of the Zero-G Levitation Pod mascot with mood poses
 * (happy, focused, vibing to music, sleepy cinema, alert, sulky/pouting),
 * weather/seasonal accessories, and Level 1..10 unlockable cosmetic hats.
 */
@Composable
fun ZeroGMascotView(
    modifier: Modifier = Modifier,
    mood: MascotMood = MascotMood.HAPPY,
    hat: MascotHat = MascotHat.SEASONAL_AUTO,
    season: ZeroGSeason = ZeroGSeason.WINTER,
    weather: ZeroGWeather = ZeroGWeather.CLEAR,
    reducedMotion: Boolean = false,
    patrolAmplitude: Float = 0.25f,
    isActive: Boolean = true,
    reaction: MascotReaction = MascotReaction.NONE,
    reactionNonce: Int = 0,
) {
    val accent = remember(season) { ZeroGSceneMath.seasonAccent(season) }
    val isResumed = rememberIsLifecycleAtLeast()
    val powerSave = rememberIsPowerSaveMode()
    val staticMode = reducedMotion || !isActive || !isResumed || powerSave
    var elapsedSec by remember { mutableFloatStateOf(0f) }
    val burst = remember { Animatable(0f) }

    LaunchedEffect(staticMode) {
        if (staticMode) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                elapsedSec = (now - start) / 1_000_000_000f
            }
        }
    }

    LaunchedEffect(reactionNonce) {
        if (reactionNonce > 0 && reaction != MascotReaction.NONE) {
            burst.snapTo(0f)
            burst.animateTo(1f, tween(if (reducedMotion) 280 else 650, easing = FastOutSlowInEasing))
            burst.snapTo(0f)
        }
    }

    val burstT = burst.value
    val burstActive = burstT > 0f && reaction != MascotReaction.NONE
    val hopWave = if (burstActive && !reducedMotion) sin(burstT * PI.toFloat()) else 0f
    val reactScaleX = 1f + hopWave * (if (reaction == MascotReaction.LEVEL_UP) 0.14f else 0.08f)
    val reactScaleY = 1f + hopWave * (if (reaction == MascotReaction.LEVEL_UP) 0.18f else 0.12f)
    val reactLiftY = -hopWave * (if (reaction == MascotReaction.LEVEL_UP) 16f else 10f)

    val pose = ZeroGSceneMath.computePose(elapsedSec, mood, staticMode, patrolAmplitude)
    val primary = Color(ZeroGSceneMath.PRIMARY_HEX)
    val link = Color(ZeroGSceneMath.LINK_HEX)
    val codeFg = Color(ZeroGSceneMath.CODE_FG_HEX)
    val card = Color(ZeroGSceneMath.CARD_HEX)
    val fg = Color(ZeroGSceneMath.FG_HEX)
    val blush = Color(ZeroGSceneMath.BLUSH_HEX)
    val accentColor = Color(accent.accentHex)
    val secondaryColor = Color(accent.secondaryHex)
    val propColor = Color(accent.propHex)
    val eyeColor = when (mood) {
        MascotMood.SULKY -> Color(ZeroGSceneMath.SULKY_TINT_HEX)
        MascotMood.ALERT_AGENT -> Color(ZeroGSceneMath.ALERT_TINT_HEX)
        else -> codeFg
    }

    Canvas(modifier = modifier) {
        val unit = minOf(size.width, size.height) / 160f
        translate(
            left = size.width * 0.5f + pose.patrolX * unit,
            top = size.height * 0.50f + (pose.patrolY + pose.bobY + reactLiftY) * unit,
        ) {
            rotate(degrees = pose.patrolRotDeg, pivot = Offset.Zero) {
                scale(
                    scaleX = pose.scaleX * reactScaleX * unit,
                    scaleY = pose.scaleY * reactScaleY * unit,
                    pivot = Offset.Zero,
                ) {
                    // Ambient halo
                    val haloBoost = if (burstActive) 0.26f * (1f - burstT) else 0f
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(
                                (if (reaction == MascotReaction.LEVEL_UP && burstActive) Color(0xFFFDE047) else link).copy(alpha = (0.42f + haloBoost).coerceAtMost(0.8f)),
                                primary.copy(alpha = 0.16f + haloBoost * 0.5f),
                                Color.Transparent,
                            ),
                            center = Offset.Zero,
                            radius = 78f + haloBoost * 24f,
                        ),
                        radius = 78f + haloBoost * 24f,
                    )

                    // Tractor beam + floating code cubes
                    val beam = Path().apply {
                        moveTo(-28f, 34f); lineTo(28f, 34f); lineTo(50f, 82f); lineTo(-50f, 82f); close()
                    }
                    drawPath(beam, Brush.verticalGradient(listOf(eyeColor.copy(alpha = 0.28f), Color.Transparent), 34f, 82f))
                    drawCube(-24f, 52f + pose.cube1.yOffset * 0.5f, 9f, pose.cube1.rotationDeg, accentColor.copy(alpha = pose.cube1.alpha))
                    drawCube(3f, 58f + pose.cube2.yOffset * 0.5f, 7.5f, pose.cube2.rotationDeg, codeFg.copy(alpha = pose.cube2.alpha))
                    drawCube(24f, 50f + pose.cube3.yOffset * 0.5f, 8f, pose.cube3.rotationDeg, link.copy(alpha = pose.cube3.alpha))

                    // Spinning halo ring
                    val orbAngle = pose.haloAngleDeg * (PI / 180.0)
                    drawOval(
                        color = eyeColor.copy(alpha = 0.55f),
                        topLeft = Offset(-52f, 28f),
                        size = Size(104f, 22f),
                        style = Stroke(width = 2.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(20f, 8f), phase = pose.haloAngleDeg)),
                    )
                    drawCircle(accentColor, 3.6f, Offset((cos(orbAngle) * 52.0).toFloat(), 39f + (sin(orbAngle) * 11.0).toFloat()))

                    // Side fins
                    rotate(pose.finLeftDeg, pivot = Offset(-46f, 2f)) {
                        drawRoundRect(link.copy(alpha = 0.55f), Offset(-62f, -4f), Size(18f, 11f), CornerRadius(5.5f, 5.5f))
                    }
                    rotate(pose.finRightDeg, pivot = Offset(46f, 2f)) {
                        drawRoundRect(link.copy(alpha = 0.55f), Offset(44f, -4f), Size(18f, 11f), CornerRadius(5.5f, 5.5f))
                    }

                    // Levitation Pod Shell
                    val pod = Path().apply {
                        moveTo(-46f, 6f)
                        cubicTo(-46f, -34f, -26f, -48f, 0f, -48f)
                        cubicTo(26f, -48f, 46f, -34f, 46f, 6f)
                        cubicTo(46f, 28f, 28f, 38f, 0f, 38f)
                        cubicTo(-28f, 38f, -46f, 28f, -46f, 6f)
                        close()
                    }
                    drawPath(pod, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.28f), primary.copy(alpha = 0.34f), card.copy(alpha = 0.96f)), Offset(-46f, -48f), Offset(46f, 38f)))
                    drawPath(pod, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.68f), link.copy(alpha = 0.52f), codeFg.copy(alpha = 0.38f)), Offset(-46f, -48f), Offset(46f, 38f)), style = Stroke(2.4f))

                    // Visor & blush
                    drawRoundRect(Color(ZeroGSceneMath.VISOR_HEX).copy(alpha = 0.95f), Offset(-34f, -22f), Size(68f, 30f), CornerRadius(15f, 15f))
                    drawOval(blush.copy(alpha = if (mood == MascotMood.SULKY) 0.72f else 0.48f), Offset(-29f, -3f), Size(10f, 5f))
                    drawOval(blush.copy(alpha = if (mood == MascotMood.SULKY) 0.72f else 0.48f), Offset(19f, -3f), Size(10f, 5f))

                    // Eyes & mouth
                    translate(left = pose.eyeOffsetX, top = 0f) {
                        val happyArc = burstActive && (reaction == MascotReaction.PET || reaction == MascotReaction.LEVEL_UP)
                        if (happyArc) {
                            val leftArc = Path().apply { moveTo(-20f, -6f); quadraticTo(-14f, -15f, -8f, -6f) }
                            val rightArc = Path().apply { moveTo(8f, -6f); quadraticTo(14f, -15f, 20f, -6f) }
                            drawPath(leftArc, eyeColor, style = Stroke(3.2f, cap = StrokeCap.Round))
                            drawPath(rightArc, eyeColor, style = Stroke(3.2f, cap = StrokeCap.Round))
                        } else {
                            val eh = (13f * pose.eyeScaleY).coerceAtLeast(2f)
                            drawOval(eyeColor, Offset(-19f, -9f - eh * 0.5f), Size(10f, eh))
                            drawOval(eyeColor, Offset(9f, -9f - eh * 0.5f), Size(10f, eh))
                            if (pose.eyeScaleY > 0.4f) {
                                drawCircle(Color.White, 2f, Offset(-12.5f, -11.5f))
                                drawCircle(Color.White, 2f, Offset(15.5f, -11.5f))
                            }
                        }
                        val mouth = Path().apply {
                            when (mood) {
                                MascotMood.SULKY -> {
                                    moveTo(-6f, 2f); quadraticTo(0f, -3.5f, 6f, 2f)
                                }
                                MascotMood.ALERT_AGENT -> {
                                    moveTo(-4f, 0f); lineTo(4f, 0f)
                                }
                                else -> {
                                    moveTo(-5.5f, -1f); quadraticTo(0f, 4.5f, 5.5f, -1f)
                                }
                            }
                        }
                        drawPath(mouth, eyeColor, style = Stroke(2f, cap = StrokeCap.Round))
                    }

                    // Chest chevron & gem
                    val chevron = Path().apply { moveTo(-10f, 20f); lineTo(0f, 12f); lineTo(10f, 20f) }
                    drawPath(chevron, fg.copy(alpha = 0.86f), style = Stroke(2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawCircle(accentColor, 2.3f, Offset(0f, 24f))

                    // Mood badges (Alert ! / Music note / Sulky pout mark)
                    if (mood == MascotMood.ALERT_AGENT) {
                        drawCircle(Color(0xFFF59E0B), 9f, Offset(44f, -38f))
                        drawLine(Color(0xFF0F172A), Offset(44f, -43f), Offset(44f, -37f), 2.4f, StrokeCap.Round)
                        drawCircle(Color(0xFF0F172A), 1.4f, Offset(44f, -33.5f))
                    } else if (mood == MascotMood.SULKY) {
                        drawCircle(Color(ZeroGSceneMath.SULKY_TINT_HEX).copy(alpha = 0.9f), 3f, Offset(40f, -34f))
                        drawLine(Color(ZeroGSceneMath.SULKY_TINT_HEX), Offset(45f, -39f), Offset(50f, -34f), 2f, StrokeCap.Round)
                        drawLine(Color(ZeroGSceneMath.SULKY_TINT_HEX), Offset(50f, -39f), Offset(45f, -34f), 2f, StrokeCap.Round)
                    } else if (mood == MascotMood.VIBING_MUSIC) {
                        drawCircle(accentColor, 3.6f, Offset(44f, -30f))
                        drawLine(accentColor, Offset(47f, -30f), Offset(47f, -44f), 2f, StrokeCap.Round)
                        drawLine(accentColor, Offset(47f, -44f), Offset(54f, -40f), 2f, StrokeCap.Round)
                    }

                    // Hat / accessory layer
                    drawHatOrSeasonal(hat, season, weather, accentColor, secondaryColor, propColor)

                    // Interactive reaction particle bursts
                    if (burstActive && !reducedMotion) {
                        drawReactionParticles(reaction, burstT, accentColor, codeFg, blush)
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawReactionParticles(
    reaction: MascotReaction,
    t: Float,
    accent: Color,
    codeFg: Color,
    blush: Color,
) {
    val alpha = (1f - t).coerceIn(0f, 1f)
    when (reaction) {
        MascotReaction.PET -> {
            drawMiniHeart(-36f, -34f - t * 34f, 7f, blush.copy(alpha = alpha))
            drawMiniHeart(34f, -42f - t * 40f, 8f, blush.copy(alpha = alpha))
            drawMiniHeart(0f, -54f - t * 30f, 6f, Color(0xFFFDA4AF).copy(alpha = alpha))
        }
        MascotReaction.FEED -> {
            drawCube(-30f, -26f - t * 36f, 9f, t * 140f, codeFg.copy(alpha = alpha))
            drawCube(32f, -30f - t * 42f, 8f, -t * 120f, accent.copy(alpha = alpha))
            drawCube(0f, -52f - t * 32f, 7f, t * 90f, Color(0xFFFDE047).copy(alpha = alpha))
        }
        MascotReaction.LEVEL_UP -> {
            drawCircle(
                color = Color(0xFFFDE047).copy(alpha = alpha * 0.9f),
                radius = 48f + t * 44f,
                center = Offset.Zero,
                style = Stroke(width = 4f * alpha + 1f),
            )
            drawMiniHeart(-40f, -38f - t * 36f, 7.5f, Color(0xFFFDE047).copy(alpha = alpha))
            drawCube(40f, -36f - t * 36f, 8.5f, t * 160f, accent.copy(alpha = alpha))
        }
        MascotReaction.TAP -> {
            drawCircle(accent.copy(alpha = alpha * 0.65f), radius = 42f + t * 28f, center = Offset.Zero, style = Stroke(2.5f))
        }
        MascotReaction.NONE -> Unit
    }
}

private fun DrawScope.drawMiniHeart(cx: Float, cy: Float, s: Float, color: Color) {
    val path = Path().apply {
        moveTo(cx, cy + s * 0.8f)
        cubicTo(cx - s * 1.4f, cy - s * 0.1f, cx - s * 0.9f, cy - s * 1.1f, cx, cy - s * 0.35f)
        cubicTo(cx + s * 0.9f, cy - s * 1.1f, cx + s * 1.4f, cy - s * 0.1f, cx, cy + s * 0.8f)
        close()
    }
    drawPath(path, color)
}

private fun DrawScope.drawCube(cx: Float, cy: Float, s: Float, rot: Float, color: Color) {
    rotate(rot, pivot = Offset(cx, cy)) {
        drawRoundRect(color, Offset(cx - s * 0.5f, cy - s * 0.5f), Size(s, s), CornerRadius(2f, 2f))
    }
}

private fun DrawScope.drawHatOrSeasonal(
    hat: MascotHat,
    season: ZeroGSeason,
    weather: ZeroGWeather,
    accent: Color,
    secondary: Color,
    prop: Color,
) {
    when (hat) {
        MascotHat.NONE -> Unit
        MascotHat.ROYAL_CROWN, MascotHat.GRANDMASTER_CROWN -> {
            val crown = Path().apply {
                moveTo(-24f, -42f); lineTo(-28f, -64f); lineTo(-11f, -52f)
                lineTo(0f, -68f); lineTo(11f, -52f); lineTo(28f, -64f); lineTo(24f, -42f); close()
            }
            drawPath(crown, Color(0xFFFBBF24))
            drawCircle(Color(0xFFFB7185), 3.2f, Offset(0f, -48f))
        }
        MascotHat.WIZARD_HAT -> {
            val brim = Path().apply { moveTo(-38f, -42f); lineTo(0f, -84f); lineTo(38f, -42f); close() }
            drawPath(brim, Color(0xFF6D28D9))
            drawOval(Color(0xFF4C1D95), Offset(-42f, -47f), Size(84f, 11f))
            drawCircle(Color(0xFFFCD34D), 3f, Offset(-6f, -60f))
        }
        MascotHat.PROPELLER_CAP -> {
            drawRoundRect(Color(0xFF38BDF8), Offset(-28f, -52f), Size(56f, 14f), CornerRadius(7f, 7f))
            drawLine(Color(0xFFF8FAFC), Offset(0f, -52f), Offset(0f, -62f), 2.5f, StrokeCap.Round)
            drawRoundRect(Color(0xFFF43F5E), Offset(-20f, -65f), Size(40f, 5f), CornerRadius(2.5f, 2.5f))
        }
        MascotHat.DJ_HEADPHONES, MascotHat.GAMER_HEADSET -> {
            drawArc(Color(0xFFE2E8F0), 180f, 180f, false, Offset(-48f, -56f), Size(96f, 68f), style = Stroke(5f))
            drawRoundRect(accent, Offset(-53f, -18f), Size(12f, 26f), CornerRadius(6f, 6f))
            drawRoundRect(accent, Offset(41f, -18f), Size(12f, 26f), CornerRadius(6f, 6f))
        }
        MascotHat.CYBER_VISOR, MascotHat.PIXEL_SHADES -> {
            val col = if (hat == MascotHat.CYBER_VISOR) Color(0xFF22D3EE) else Color(0xFF0F172A)
            drawRoundRect(col, Offset(-32f, -18f), Size(28f, 14f), CornerRadius(4f, 4f))
            drawRoundRect(col, Offset(4f, -18f), Size(28f, 14f), CornerRadius(4f, 4f))
            drawLine(accent, Offset(-4f, -11f), Offset(4f, -11f), 2.5f)
        }
        MascotHat.HALO_CROWN -> {
            drawOval(Color(0xFFFDE047), Offset(-28f, -66f), Size(56f, 12f), style = Stroke(4f))
        }
        MascotHat.ASTRONAUT_HELMET -> {
            drawCircle(Color.White.copy(alpha = 0.20f), 54f, Offset(0f, -6f))
            drawCircle(Color.White.copy(alpha = 0.65f), 54f, Offset(0f, -6f), style = Stroke(2.2f))
        }
        MascotHat.PIRATE_BANDANA -> {
            drawRoundRect(Color(0xFFDC2626), Offset(-42f, -44f), Size(84f, 16f), CornerRadius(8f, 8f))
            drawCircle(Color.White, 3f, Offset(0f, -36f))
        }
        MascotHat.GAMER_HEADSET -> {
            drawArc(Color(0xFF0F172A), 180f, 180f, false, Offset(-48f, -56f), Size(96f, 68f), style = Stroke(5.5f))
            drawRoundRect(Color(0xFF22D3EE), Offset(-53f, -18f), Size(12f, 26f), CornerRadius(6f, 6f))
            drawRoundRect(Color(0xFF22D3EE), Offset(41f, -18f), Size(12f, 26f), CornerRadius(6f, 6f))
            drawLine(Color(0xFF94A3B8), Offset(45f, 4f), Offset(18f, 14f), 2.5f, StrokeCap.Round)
            drawCircle(Color(0xFF22D3EE), 2.8f, Offset(18f, 14f))
        }
        MascotHat.GRANDMASTER_CROWN -> {
            val crown = Path().apply {
                moveTo(-28f, -42f); lineTo(-32f, -68f); lineTo(-13f, -54f)
                lineTo(0f, -74f); lineTo(13f, -54f); lineTo(32f, -68f); lineTo(28f, -42f); close()
            }
            drawPath(crown, Color(0xFFF59E0B))
            drawOval(Color(0xFFFDE047), Offset(-26f, -80f), Size(52f, 8f), style = Stroke(2.5f))
            drawCircle(Color(0xFF38BDF8), 3.6f, Offset(0f, -50f))
        }
        MascotHat.SEASONAL_AUTO -> {
            when {
                weather == ZeroGWeather.RAIN || weather == ZeroGWeather.STORM -> {
                    val umb = Path().apply { moveTo(-46f, -56f); quadraticTo(0f, -92f, 46f, -56f); close() }
                    drawPath(umb, Color(0xFF3B5BDB))
                    drawLine(Color(0xFFCBD5E1), Offset(0f, -56f), Offset(0f, -42f), 2f)
                }
                season == ZeroGSeason.WINTER -> {
                    val beanie = Path().apply { moveTo(-38f, -30f); quadraticTo(0f, -68f, 38f, -30f); close() }
                    drawPath(beanie, secondary)
                    drawRoundRect(Color(0xFFE2E8F0), Offset(-42f, -34f), Size(84f, 10f), CornerRadius(5f, 5f))
                    drawCircle(Color(0xFFF8FAFC), 7f, Offset(0f, -60f))
                }
                season == ZeroGSeason.SPRING -> {
                    drawOval(Color(0xFF4ADE80), Offset(-18f, -68f), Size(14f, 7f))
                    drawOval(Color(0xFF86EFAC), Offset(2f, -66f), Size(12f, 6f))
                }
                season == ZeroGSeason.SUMMER -> {
                    drawRoundRect(Color(0xFF0F172A), Offset(-31f, -17f), Size(25f, 13f), CornerRadius(4f, 4f))
                    drawRoundRect(Color(0xFF0F172A), Offset(6f, -17f), Size(25f, 13f), CornerRadius(4f, 4f))
                    drawLine(accent, Offset(-6f, -10f), Offset(6f, -10f), 2f)
                }
                season == ZeroGSeason.AUTUMN -> {
                    drawOval(prop, Offset(-38f, -48f), Size(76f, 14f))
                }
            }
        }
    }
}
