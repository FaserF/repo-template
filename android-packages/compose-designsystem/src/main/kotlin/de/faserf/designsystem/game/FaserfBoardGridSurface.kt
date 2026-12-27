// SPDX-License-Identifier: MIT
package de.faserf.designsystem.game

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus

/** Responsive D-Pad focusable & touch clickable grid container for couch board games. */
@Composable
fun FaserfBoardGridSurface(
    rows: Int,
    cols: Int,
    modifier: Modifier = Modifier,
    frameColor: Color = Color(0xFF141126),
    cellSpacing: Dp = 4.dp,
    borderColor: Color = Color(0x33A78BFA),
    cellContent: @Composable BoxScope.(row: Int, col: Int) -> Unit,
    onCellClick: (row: Int, col: Int) -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = frameColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(cellSpacing),
        ) {
            for (r in 0 until rows) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(cellSpacing),
                ) {
                    for (c in 0 until cols) {
                        val shape = RoundedCornerShape(8.dp)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clip(shape)
                                .background(Color(0x18FFFFFF))
                                .faserfFocus(shape)
                                .clickable { onCellClick(r, c) },
                            contentAlignment = Alignment.Center,
                        ) {
                            cellContent(r, c)
                        }
                    }
                }
            }
        }
    }
}
