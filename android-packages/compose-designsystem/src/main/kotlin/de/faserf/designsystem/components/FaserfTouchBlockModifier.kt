// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Blocks empty-space taps and drag gestures from leaking to scrims, pagers, or buttons
 * underneath overlay cards and bottom sheets, without cancelling child `clickable` /
 * scrollable handlers on [PointerEventPass.Main] during sub-slop touch jitter.
 *
 * Unlike `Modifier.clickable(enabled = false) {}` or an unconditional
 * `awaitPointerEvent(PointerEventPass.Main)` consume loop, this lets child controls
 * win on `Main` first while still swallowing unhandled taps and post-slop drags.
 */
fun Modifier.faserfBlockUnderlyingTouches(): Modifier = this.pointerInput(Unit) {
    val touchSlop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
        val startPos = down.position
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            for (change in event.changes) {
                if (change.isConsumed) continue
                if (change.changedToUpIgnoreConsumed()) {
                    change.consume()
                } else if ((change.position - startPos).getDistance() > touchSlop) {
                    change.consume()
                }
            }
            if (event.changes.none { it.pressed }) break
        }
    }
}
