// SPDX-License-Identifier: MIT
package de.faserf.designsystem.game

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus

/** Tactile die composable drawing true pip patterns (1..6) with hold/lock ring. */
@Composable
fun FaserfPipDieTile(
    value: Int,
    modifier: Modifier = Modifier,
    dieColor: Color = Color(0xFFF8FAFC),
    pipColor: Color = Color(0xFF0F172A),
    locked: Boolean = false,
    size: Dp = 46.dp,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(10.dp)
    val clickMod = if (onClick != null) Modifier.faserfFocus(shape).clickable(onClick = onClick) else Modifier
    val safeVal = value.coerceIn(1, 6)
    Surface(
        modifier = modifier.size(size).then(clickMod),
        shape = shape,
        color = dieColor,
        border = BorderStroke(
            width = if (locked) 2.5.dp else 1.dp,
            color = if (locked) Color(0xFFF59E0B) else Color(0x440F172A),
        ),
        shadowElevation = if (locked) 6.dp else 2.dp,
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            val r = w * 0.095f
            val lo = 0.25f
            val mid = 0.50f
            val hi = 0.75f
            val coords = when (safeVal) {
                1 -> listOf(mid to mid)
                2 -> listOf(lo to lo, hi to hi)
                3 -> listOf(lo to lo, mid to mid, hi to hi)
                4 -> listOf(lo to lo, hi to lo, lo to hi, hi to hi)
                5 -> listOf(lo to lo, hi to lo, mid to mid, lo to hi, hi to hi)
                else -> listOf(lo to lo, hi to lo, lo to mid, hi to mid, lo to hi, hi to hi)
            }
            coords.forEach { (fx, fy) ->
                drawCircle(color = pipColor, radius = r, center = Offset(w * fx, h * fy))
            }
        }
    }
}
