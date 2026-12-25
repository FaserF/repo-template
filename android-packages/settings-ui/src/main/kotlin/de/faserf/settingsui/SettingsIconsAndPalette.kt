// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.DisplaySettings
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * Icon, vibrant solid-pastel circular badge tint, and segmented corner helpers
 * shared by Pixel Android 17 Expressive & Google TV shells.
 */
object SettingsIconsAndPalette {
    /** High-contrast dark ink glyph rendered inside solid-pastel circular icon containers. */
    private val PastelGlyphInk = Color(0xFF0B1221)

    fun iconFor(iconKey: String): ImageVector = when (iconKey.lowercase()) {
        "android_settings", "os" -> Icons.Rounded.Android
        "wifi", "network" -> Icons.Rounded.Wifi
        "display", "display_and_sound", "sound" -> Icons.Rounded.DisplaySettings
        "bluetooth", "remotes" -> Icons.Rounded.Bluetooth
        "screensaver", "wallpaper" -> Icons.Rounded.Wallpaper
        "launcher", "home" -> Icons.Rounded.Home
        "devices" -> Icons.Rounded.Devices
        "tv_remote", "remote" -> Icons.Rounded.SettingsRemote
        "media_hub", "media" -> Icons.Rounded.PlayCircle
        "music" -> Icons.Rounded.MusicNote
        "hermes", "assistant" -> Icons.Rounded.SmartToy
        "apps", "virtual_apps" -> Icons.Rounded.Apps
        "updates", "update" -> Icons.Rounded.SystemUpdate
        "about", "info" -> Icons.Rounded.Info
        "notifications" -> Icons.Rounded.Notifications
        "security", "privacy" -> Icons.Rounded.Security
        "palette", "theme" -> Icons.Rounded.Palette
        "tune", "sliders" -> Icons.Rounded.Tune
        "list" -> Icons.Rounded.List
        "bolt", "action" -> Icons.Rounded.Bolt
        "status" -> Icons.Rounded.CheckCircle
        else -> Icons.Rounded.Settings
    }

    /**
     * Returns `(containerColor, iconTint)` for Pixel Android 17 Expressive 40.dp circular icons:
     * a vibrant solid pastel circle paired with a crisp dark ink glyph (`#0B1221`).
     */
    fun tintPair(tone: SettingsTone, isDark: Boolean): Pair<Color, Color> {
        val pastelBg = when (tone) {
            SettingsTone.PRIMARY -> Color(0xFF68D5FF)
            SettingsTone.INFO -> Color(0xFF8AB8FF)
            SettingsTone.TEAL -> Color(0xFF5CE1CA)
            SettingsTone.SUCCESS -> Color(0xFF7BE4A3)
            SettingsTone.WARNING, SettingsTone.AMBER -> Color(0xFFFFB86C)
            SettingsTone.PURPLE -> Color(0xFFC4A5FF)
            SettingsTone.CORAL -> Color(0xFFFF9EC7)
            SettingsTone.ERROR -> Color(0xFFFF9B9B)
            SettingsTone.DEFAULT -> if (isDark) Color(0xFFB8C7DC) else Color(0xFFC8D5E6)
        }
        return pastelBg to PastelGlyphInk
    }

    fun segmentedShape(index: Int, count: Int): RoundedCornerShape {
        val c = SettingsSegmentedShapeSpec.cornersFor(index, count)
        return RoundedCornerShape(
            topStart = c.topStart.dp,
            topEnd = c.topEnd.dp,
            bottomEnd = c.bottomEnd.dp,
            bottomStart = c.bottomStart.dp,
        )
    }
}
