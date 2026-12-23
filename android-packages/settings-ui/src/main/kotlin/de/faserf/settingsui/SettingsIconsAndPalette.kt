// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DisplaySettings
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.List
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
import de.faserf.designsystem.tokens.FaserfEcoAccents

/**
 * Icon, tonal tint, and segmented corner helpers shared by Pixel & Google TV shells.
 */
object SettingsIconsAndPalette {
    fun iconFor(iconKey: String): ImageVector = when (iconKey.lowercase()) {
        "android_settings", "os" -> Icons.Rounded.Android
        "wifi", "network" -> Icons.Rounded.Wifi
        "display", "display_and_sound", "sound" -> Icons.Rounded.DisplaySettings
        "bluetooth", "remotes" -> Icons.Rounded.Bluetooth
        "screensaver", "wallpaper" -> Icons.Rounded.Wallpaper
        "launcher", "home" -> Icons.Rounded.Home
        "tv_remote", "remote" -> Icons.Rounded.SettingsRemote
        "media_hub", "media" -> Icons.Rounded.PlayCircle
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

    /** Returns `(containerColor, iconTint)` for circular 40.dp settings icons. */
    fun tintPair(tone: SettingsTone, isDark: Boolean): Pair<Color, Color> {
        val accent = when (tone) {
            SettingsTone.PRIMARY -> FaserfEcoAccents.App.accent
            SettingsTone.SUCCESS -> if (isDark) Color(0xFF4AC06C) else Color(0xFF006C28)
            SettingsTone.WARNING, SettingsTone.AMBER -> if (isDark) Color(0xFFF5A91F) else Color(0xFF9D5400)
            SettingsTone.ERROR, SettingsTone.CORAL -> FaserfEcoAccents.Switchcraft.accent
            SettingsTone.INFO -> FaserfEcoAccents.Ha.accent
            SettingsTone.TEAL -> FaserfEcoAccents.Infra.accent
            SettingsTone.PURPLE -> FaserfEcoAccents.Jellyfin.accent
            SettingsTone.DEFAULT -> if (isDark) Color(0xFF9FA9B6) else Color(0xFF454E5A)
        }
        val bgAlpha = if (isDark) 0.22f else 0.14f
        return accent.copy(alpha = bgAlpha) to accent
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
