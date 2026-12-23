package de.faserf.core.design

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/**
 * Shared Compose motion specs derived from generated [FaserfMotionTokens].
 */
object FaserfMotion {
    val EaseStandard = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)
    val EaseEmphasized = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
    val EaseSpring = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1.0f)

    fun <T> snappy(): SpringSpec<T> = spring(
        dampingRatio = FaserfMotionTokens.SpringSnappy.dampingRatio,
        stiffness = FaserfMotionTokens.SpringSnappy.stiffness,
    )

    fun <T> fluid(): SpringSpec<T> = spring(
        dampingRatio = FaserfMotionTokens.SpringFluid.dampingRatio,
        stiffness = FaserfMotionTokens.SpringFluid.stiffness,
    )

    fun <T> bouncy(): SpringSpec<T> = spring(
        dampingRatio = FaserfMotionTokens.SpringBouncy.dampingRatio,
        stiffness = FaserfMotionTokens.SpringBouncy.stiffness,
    )

    fun <T> fastTween(): TweenSpec<T> = tween(
        durationMillis = FaserfMotionTokens.DurationFastMs,
        easing = EaseStandard,
    )

    fun <T> baseTween(): TweenSpec<T> = tween(
        durationMillis = FaserfMotionTokens.DurationBaseMs,
        easing = EaseEmphasized,
    )

    fun <T> slowTween(): TweenSpec<T> = tween(
        durationMillis = FaserfMotionTokens.DurationSlowMs,
        easing = EaseEmphasized,
    )
}
