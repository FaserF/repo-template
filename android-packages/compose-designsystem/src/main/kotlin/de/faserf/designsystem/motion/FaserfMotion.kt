package de.faserf.designsystem.motion

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import de.faserf.designsystem.tokens.FaserfMotionTokens
import de.faserf.designsystem.tokens.FaserfSpringSpec
import de.faserf.designsystem.tokens.FaserfSprings

/**
 * Shared Compose motion specs backed by generated [FaserfSprings] & [FaserfMotionTokens].
 */
object FaserfMotion {
    val EaseStandard = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)
    val EaseEmphasized = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
    val EaseSpring = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1.0f)

    fun <T> specOf(s: FaserfSpringSpec): SpringSpec<T> =
        spring(dampingRatio = s.dampingRatio, stiffness = s.stiffness)

    fun <T> playerSheet(): SpringSpec<T> = specOf(FaserfSprings.PlayerSheet)
    fun <T> tabPill(): SpringSpec<T> = specOf(FaserfSprings.TabPill)
    fun <T> spatialSnappy(): SpringSpec<T> = specOf(FaserfSprings.SpatialSnappy)
    fun <T> spatialStandard(): SpringSpec<T> = specOf(FaserfSprings.SpatialStandard)
    fun <T> spatialGentle(): SpringSpec<T> = specOf(FaserfSprings.SpatialGentle)
    fun <T> pressScale(): SpringSpec<T> = specOf(FaserfSprings.PressScale)
    fun <T> pauseShrink(): SpringSpec<T> = specOf(FaserfSprings.PauseShrink)
    fun <T> containerMorph(): SpringSpec<T> = specOf(FaserfSprings.ContainerMorph)
    fun <T> focusGlide(): SpringSpec<T> = specOf(FaserfSprings.FocusGlide)
    fun <T> dragSettle(): SpringSpec<T> = specOf(FaserfSprings.DragSettle)
    fun <T> predictiveBack(): SpringSpec<T> = specOf(FaserfSprings.PredictiveBack)

    fun <T> snappy(): SpringSpec<T> = spatialSnappy()
    fun <T> fluid(): SpringSpec<T> = spatialGentle()

    fun <T> fastTween(): TweenSpec<T> = tween(FaserfMotionTokens.DurationFastMs, easing = EaseStandard)
    fun <T> baseTween(): TweenSpec<T> = tween(FaserfMotionTokens.DurationBaseMs, easing = EaseEmphasized)
    fun <T> morphTween(): TweenSpec<T> = tween(FaserfMotionTokens.DurationMorphMs, easing = EaseEmphasized)
    fun <T> previewFadeTween(): TweenSpec<T> = tween(FaserfMotionTokens.DurationPreviewFadeMs, easing = EaseStandard)
    fun <T> slowTween(): TweenSpec<T> = tween(FaserfMotionTokens.DurationSlowMs, easing = EaseEmphasized)
}
