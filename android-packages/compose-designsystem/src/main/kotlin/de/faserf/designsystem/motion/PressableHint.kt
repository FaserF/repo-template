package de.faserf.designsystem.motion

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import de.faserf.designsystem.tokens.FaserfMotionTokens

/**
 * Triggers [onPrefetch] once a pointer rests inside touchSlop for 80 ms before click release.
 */
fun Modifier.pressHint(onPrefetch: () -> Unit): Modifier = pointerInput(onPrefetch) {
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val releasedOrMoved = withTimeoutOrNull(FaserfMotionTokens.PressHintMs) {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                if (!change.pressed || (change.position - down.position).getDistance() > slop) {
                    return@withTimeoutOrNull true
                }
            }
            @Suppress("UNREACHABLE_CODE")
            false
        }
        if (releasedOrMoved == null) {
            onPrefetch()
        }
    }
}
