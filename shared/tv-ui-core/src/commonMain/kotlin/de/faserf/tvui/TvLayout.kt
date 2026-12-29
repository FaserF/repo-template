// SPDX-License-Identifier: MIT
package de.faserf.tvui

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Canonical 10-ft TV layout geometry shared 1:1 across Android TV, Linux TV OS, and Windows TV Mode. */
object TvLayout {
    val SafeHorizontal = 40.dp
    val SafeVertical = 22.dp
    val AppDockBottom = 44.dp
    val HomeRowPadding = 6.dp
    val TopActionSize = 34.dp
    val PanelWidth = 320.dp
    val PanelPadding = 24.dp
    val PanelContentPadding = 4.dp
    val RowHeight = 40.dp
    val TwoLineRowHeight = 56.dp
    val RowHorizontalPadding = 12.dp
    val RowIconSize = 18.dp
    val Gap = 12.dp
    val RowTextInset = RowHorizontalPadding + RowIconSize + Gap
    val PanelHeadingInset = PanelContentPadding + RowHorizontalPadding
    val SectionGap = 16.dp
    val ClockFont = 46.sp
    val ClockLineHeight = 50.sp
    val CardRadius = 20.dp
    val RowRadius = 12.dp
    val DialogRadius = 24.dp
    val SubTabTopInset = 92.dp
    const val SubTabScrimAlpha = 0.48f

    fun appTileWidth(compact: Boolean) = if (compact) 112.dp else 132.dp
}
