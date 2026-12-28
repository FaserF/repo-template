// SPDX-License-Identifier: MIT
package de.faserf.designsystem.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Live M3 Expressive Calendar icon displaying the current weekday & day-of-month
 * in unified themed (`secondaryContainer` / `onSecondaryContainer`) or classic blue/white style.
 */
@Composable
fun DynamicCalendarIconRenderer(
    shape: Shape,
    themed: Boolean,
    size: Dp,
    contentDesc: String,
    modifier: Modifier = Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var dayTick by remember { mutableIntStateOf(Calendar.getInstance().get(Calendar.DAY_OF_YEAR)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                dayTick = Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activeLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0] ?: Locale.ENGLISH
    val (dayNum, weekday) = remember(dayTick, activeLocale) {
        val cal = Calendar.getInstance()
        val wd = SimpleDateFormat("EEE", activeLocale).format(cal.time).uppercase(activeLocale).take(3)
        cal.get(Calendar.DAY_OF_MONTH).toString() to wd
    }

    val cs = MaterialTheme.colorScheme
    val bgColor = if (themed) cs.secondaryContainer else Color(0xFFFFFFFF)
    val accentColor = if (themed) cs.onSecondaryContainer.copy(alpha = 0.78f) else Color(0xFF1A73E8)
    val numColor = if (themed) cs.onSecondaryContainer else Color(0xFF1F2937)
    val numSp = (size.value * 0.42f).coerceIn(14f, 34f).sp
    val wdSp = (size.value * 0.145f).coerceIn(6.5f, 12f).sp

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(bgColor)
            .semantics { contentDescription = contentDesc },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = weekday,
                color = accentColor,
                fontSize = wdSp,
                lineHeight = wdSp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                maxLines = 1,
            )
            Text(
                text = dayNum,
                color = numColor,
                fontSize = numSp,
                lineHeight = numSp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}
