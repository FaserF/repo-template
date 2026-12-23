package de.faserf.designsystem.motion

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import de.faserf.designsystem.tokens.FaserfMotionTokens
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Triggers [onPrefetch] once a pointer rests inside touchSlop for 80 ms before click release.
 */
fun Modifier.pressHint(onPrefetch: () -> Unit): Modifier = pointerInput(onPrefetch) {
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var fired = false
        coroutineScope {
            val job = launch {
                delay(FaserfMotionTokens.PressHintMs)
                fired = true
                onPrefetch()
            }
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed || (change.position - down.position).getDistance() > slop) {
                    if (!fired) job.cancel()
                    break
                }
            }
            job.cancel()
        }
    }
}
