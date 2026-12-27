// SPDX-License-Identifier: MIT
package de.faserf.tvui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Input
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalDateTime

data class TvTopTabItem(
    val id: String,
    val label: String,
)

/** Borderless Apple-TV / Projectivy large clock (44.sp Light) + Date + Weather. */
@Composable
fun TvClockHeader(
    clock24: Boolean = true,
    language: String = "en",
    showWeather: Boolean = true,
    weatherTempC: Int? = null,
    weatherLabel: String = "",
    modifier: Modifier = Modifier,
) {
    val bridge = LocalTvPlatformBridge.current
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            val delayMs = (60_000L - (System.currentTimeMillis() % 60_000L)).coerceAtLeast(1_000L)
            delay(delayMs)
        }
    }
    val shadow = remember {
        Shadow(color = Color.Black.copy(alpha = 0.78f), offset = Offset(0f, 2f), blurRadius = 12f)
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = bridge.formatDate(language, now),
                style = TextStyle(color = Color(0xFFEAF0F8), fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, shadow = shadow),
                maxLines = 1,
            )
            if (showWeather && weatherTempC != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Default.Cloud, contentDescription = weatherLabel, tint = TvColors.Accent, modifier = Modifier.size(12.dp))
                    Text(
                        text = "${weatherTempC}°C",
                        style = TextStyle(color = TvColors.Accent, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, shadow = shadow),
                        maxLines = 1,
                    )
                }
            }
        }
        Text(
            text = bridge.formatTime(clock24, now),
            style = TextStyle(
                color = Color.White,
                fontSize = TvLayout.ClockFont,
                lineHeight = TvLayout.ClockLineHeight,
                fontWeight = FontWeight.Light,
                letterSpacing = (-1.2).sp,
                shadow = shadow,
            ),
            maxLines = 1,
        )
    }
}

/**
 * Exact Android TV `GoogleTvTopTabs`: plain text tabs with bottom underline indicator
 * on the left, circular action icons + borderless 44.sp clock on the right.
 */
@Composable
fun TvGoogleTopHeader(
    tabs: List<TvTopTabItem>,
    selectedTabId: String,
    onSelectTab: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenSearch: (() -> Unit)? = null,
    onOpenTvInputs: (() -> Unit)? = null,
    onOpenQuickRemote: (() -> Unit)? = null,
    onOpenProfiles: (() -> Unit)? = null,
    profileLabel: String = "",
    notificationCount: Int = 0,
    isScrolled: Boolean = false,
    clock24: Boolean = true,
    language: String = "en",
    showWeather: Boolean = true,
    weatherTempC: Int? = null,
    weatherLabel: String = "",
    modifier: Modifier = Modifier,
) {
    val bgBrush = remember(isScrolled) {
        Brush.verticalGradient(
            0.0f to Color.Black.copy(alpha = if (isScrolled) 0.56f else 0.34f),
            0.60f to Color.Black.copy(alpha = if (isScrolled) 0.24f else 0.11f),
            1.0f to Color.Transparent,
        )
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(bgBrush)
            .padding(horizontal = TvLayout.SafeHorizontal, vertical = TvLayout.SafeVertical),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onOpenProfiles != null) {
            TvProfileAvatarButton(label = profileLabel, onClick = onOpenProfiles)
            Spacer(Modifier.width(16.dp))
        }
        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(tabs, key = { it.id }) { tab ->
                TvHeaderTabItem(
                    label = tab.label,
                    selected = tab.id == selectedTabId,
                    onClick = { onSelectTab(tab.id) },
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onOpenSearch != null) TvAction("Search", Icons.Default.Search, onClick = onOpenSearch)
            if (onOpenTvInputs != null) TvAction("Inputs", Icons.AutoMirrored.Filled.Input, onClick = onOpenTvInputs)
            if (onOpenQuickRemote != null) TvAction("Remote", Icons.Default.SettingsRemote, onClick = onOpenQuickRemote)
            TvNotificationBell(count = notificationCount, onClick = onOpenNotifications)
            TvAction("Settings", Icons.Default.Settings, onClick = onOpenSettings)
            Spacer(Modifier.width(6.dp))
            TvClockHeader(
                clock24 = clock24,
                language = language,
                showWeather = showWeather,
                weatherTempC = weatherTempC,
                weatherLabel = weatherLabel,
            )
        }
    }
}

/** Exact ultra-minimal Classic dock header matching `docs/screenshots/home.png`. */
@Composable
fun TvClassicMinimalHeader(
    profileLabel: String = "",
    onOpenProfiles: () -> Unit,
    onOpenHomeAssistant: () -> Unit,
    onOpenSettings: () -> Unit,
    clock24: Boolean = true,
    language: String = "en",
    showWeather: Boolean = true,
    weatherTempC: Int? = null,
    weatherLabel: String = "",
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = TvLayout.SafeHorizontal, vertical = TvLayout.SafeVertical),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvProfileAvatarButton(label = profileLabel, onClick = onOpenProfiles)
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TvAction("Home Assistant", Icons.Default.Hub, onClick = onOpenHomeAssistant)
            TvAction("Settings", Icons.Default.Settings, onClick = onOpenSettings)
            Spacer(Modifier.width(8.dp))
            TvClockHeader(
                clock24 = clock24,
                language = language,
                showWeather = showWeather,
                weatherTempC = weatherTempC,
                weatherLabel = weatherLabel,
            )
        }
    }
}

@Composable
private fun TvHeaderTabItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    TvFocusSurface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        containerColor = Color.Transparent,
        focusedContainerColor = Color(0x33FFFFFF),
        focusedContentColor = Color.White,
        unfocusedContentColor = if (selected) Color.White else Color(0xFFC8D3E3),
        focusedScale = 1.05f,
        focusedBorderWidth = 1.dp,
        focusedBorderColor = Color(0xAAFFFFFF),
    ) { isFocused ->
        val indicatorColor by animateColorAsState(
            targetValue = when {
                isFocused -> Color.White
                selected -> TvColors.Accent
                else -> Color.Transparent
            },
            animationSpec = tween(180),
            label = "tab-indicator",
        )
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = if (selected || isFocused) FontWeight.SemiBold else FontWeight.Medium,
                    fontSize = 15.sp,
                ),
                maxLines = 1,
            )
            Spacer(Modifier.height(3.dp))
            Box(
                modifier = Modifier
                    .width(if (selected) 20.dp else 12.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(indicatorColor),
            )
        }
    }
}

@Composable
private fun TvProfileAvatarButton(label: String, onClick: () -> Unit) {
    TvFocusSurface(
        onClick = onClick,
        shape = CircleShape,
        containerColor = Color(0xFF284664),
        focusedScale = 1.12f,
        modifier = Modifier.size(38.dp),
    ) {
        val initials = label.trim().take(1).uppercase()
        if (initials.isNotEmpty()) {
            Text(
                text = initials,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.align(Alignment.Center),
            )
        } else {
            Icon(Icons.Default.Person, contentDescription = "Profile", modifier = Modifier.align(Alignment.Center).size(20.dp))
        }
    }
}

@Composable
private fun TvNotificationBell(count: Int, onClick: () -> Unit) {
    Box {
        TvAction("Notifications", Icons.Default.Notifications, onClick = onClick)
        if (count > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 2.dp, y = (-2).dp)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFEF4444)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (count > 9) "9+" else count.toString(),
                    style = TextStyle(color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}
