package de.faserf.designsystem.motion

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import de.faserf.designsystem.tokens.FaserfMotionTokens
import kotlin.math.abs

/**
 * Pure helper determining whether remaining fling travel falls below the 2.dp settle cutoff.
 */
object FlingSettle {
    fun shouldCancelTail(remainingPx: Float, settlePx: Float): Boolean =
        abs(remainingPx) < settlePx
}

/**
 * FlingBehavior that cancels sub-2.dp invisible spline tails so taps register immediately.
 */
class SettledFlingBehavior(
    private val decay: DecayAnimationSpec<Float>,
    private val settlePx: Float,
) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        if (abs(initialVelocity) <= 1f) return initialVelocity
        val target = decay.calculateTargetValue(0f, initialVelocity)
        if (FlingSettle.shouldCancelTail(target, settlePx)) return 0f
        var lastValue = 0f
        var remaining = initialVelocity
        AnimationState(initialValue = 0f, initialVelocity = initialVelocity).animateDecay(decay) {
            val delta = value - lastValue
            val consumed = scrollBy(delta)
            lastValue = value
            remaining = velocity
            val rest = target - value
            if (abs(delta - consumed) > 0.5f || FlingSettle.shouldCancelTail(rest, settlePx)) {
                cancelAnimation()
            }
        }
        return remaining
    }
}

@Composable
fun rememberSettledFlingBehavior(): FlingBehavior {
    val decay = rememberSplineBasedDecay<Float>()
    val settlePx = with(LocalDensity.current) { FaserfMotionTokens.FlingSettleDp * density }
    return remember(decay, settlePx) { SettledFlingBehavior(decay, settlePx) }
}
