// SPDX-License-Identifier: MIT
package de.faserf.designsystem.launcher

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp

/** Brand-clean v12.3 analog clock icon wrapper preserving binary compatibility. */
@Composable
fun FaserfClockIconRenderer(
    shape: Shape,
    themed: Boolean,
    size: Dp,
    contentDesc: String,
    modifier: Modifier = Modifier,
) = GoogleClockIconRenderer(
    shape = shape,
    themed = themed,
    size = size,
    contentDesc = contentDesc,
    modifier = modifier,
)
