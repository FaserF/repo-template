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
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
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
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * Icon, vibrant solid-pastel circular badge tint, and segmented corner helpers
 * shared by Pixel Android 17 Expressive & Google TV shells.
 */
object SettingsIconsAndPalette {
    /** High-contrast dark ink glyph rendered inside muted pastel circular icon containers. */
    private val PastelGlyphInk = Color(0xFF14181F)

    /** Calm Google Pixel Android 16/17 low-chroma neutral charcoal fallback scheme (dark). */
    val PixelNeutralDarkScheme: ColorScheme = darkColorScheme(
        primary = Color(0xFFA8C7FA),
        onPrimary = Color(0xFF062E6F),
        primaryContainer = Color(0xFF283A5A),
        onPrimaryContainer = Color(0xFFD3E3FD),
        secondary = Color(0xFFC2C7D0),
        onSecondary = Color(0xFF2A2F38),
        secondaryContainer = Color(0xFF333842),
        onSecondaryContainer = Color(0xFFE0E3EB),
        background = Color(0xFF121316),
        onBackground = Color(0xFFE6E8EE),
        surface = Color(0xFF121316),
        onSurface = Color(0xFFE6E8EE),
        surfaceVariant = Color(0xFF252830),
        onSurfaceVariant = Color(0xFFA7AEBC),
        surfaceContainerLowest = Color(0xFF121316),
        surfaceContainerLow = Color(0xFF181A1F),
        surfaceContainer = Color(0xFF1D2025),
        surfaceContainerHigh = Color(0xFF252830),
        surfaceContainerHighest = Color(0xFF2D313B),
        outline = Color(0xFF474C59),
        outlineVariant = Color(0xFF353944),
        error = Color(0xFFF2B8B5),
        onError = Color(0xFF601410),
    )

    /** Calm Google Pixel Android 16/17 neutral fallback scheme (light). */
    val PixelNeutralLightScheme: ColorScheme = lightColorScheme(
        primary = Color(0xFF1A56DB),
        onPrimary = Color(0xFFFFFFFF),
        background = Color(0xFFF4F5F8),
        onBackground = Color(0xFF191C21),
        surface = Color(0xFFF4F5F8),
        onSurface = Color(0xFF191C21),
        surfaceVariant = Color(0xFFE6E9F0),
        onSurfaceVariant = Color(0xFF565D6B),
        surfaceContainerLowest = Color(0xFFF4F5F8),
        surfaceContainerLow = Color(0xFFFAFBFD),
        surfaceContainer = Color(0xFFFFFFFF),
        surfaceContainerHigh = Color(0xFFECEFF4),
        surfaceContainerHighest = Color(0xFFE2E6EE),
        outline = Color(0xFF7B8291),
        outlineVariant = Color(0xFFD2D7E2),
    )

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
        "extension", "plugin", "plugins", "plugins_updates" -> Icons.Rounded.Extension
        "edit", "text" -> Icons.Rounded.Edit
        "key", "secret", "password" -> Icons.Rounded.Key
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
        val pastelBg = if (isDark) {
            when (tone) {
                SettingsTone.PRIMARY -> Color(0xFF8AB4F8)
                SettingsTone.INFO -> Color(0xFF93C5FD)
                SettingsTone.TEAL -> Color(0xFF7AD3C6)
                SettingsTone.SUCCESS -> Color(0xFF8FD9A8)
                SettingsTone.WARNING, SettingsTone.AMBER -> Color(0xFFF3C38B)
                SettingsTone.PURPLE -> Color(0xFFC5B3F2)
                SettingsTone.CORAL -> Color(0xFFF2ADC6)
                SettingsTone.ERROR -> Color(0xFFF2A3A0)
                SettingsTone.DEFAULT -> Color(0xFFB8C0CC)
            }
        } else {
            when (tone) {
                SettingsTone.PRIMARY -> Color(0xFFD3E3FD)
                SettingsTone.INFO -> Color(0xFFCFE0FF)
                SettingsTone.TEAL -> Color(0xFFC7EFE8)
                SettingsTone.SUCCESS -> Color(0xFFCEF0DA)
                SettingsTone.WARNING, SettingsTone.AMBER -> Color(0xFFFFE5C7)
                SettingsTone.PURPLE -> Color(0xFFE6DDFB)
                SettingsTone.CORAL -> Color(0xFFFBDCE8)
                SettingsTone.ERROR -> Color(0xFFFCDAD8)
                SettingsTone.DEFAULT -> Color(0xFFE3E7EF)
            }
        }
        return pastelBg to PastelGlyphInk
    }

    /** Thematic Pixel-style root grouping key for cleaner 4-5 card group separation. */
    fun inferCategoryGroup(section: SettingsSection): String {
        section.categoryGroup?.takeIf { it.isNotBlank() }?.let { return it }
        val key = section.id.lowercase()
        return when {
            key.contains("launcher") || key.contains("wallpaper") || key.contains("style") || key.contains("preset") || key.contains("appearance") -> "personalization"
            key.contains("home") || key.contains("device") || key.contains("remote") || key.contains("cast") || key.contains("network") || key.contains("os") -> "devices"
            key.contains("hermes") || key.contains("ai") || key.contains("media") || key.contains("store") || key.contains("app") || key.contains("plugin") || key.contains("cinema") || key.contains("music") -> "services"
            key.contains("update") || key.contains("about") || key.contains("privacy") || key.contains("security") || key.contains("backup") -> "system"
            else -> "general"
        }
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
