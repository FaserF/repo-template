// SPDX-License-Identifier: MIT
package de.faserf.tvui.control

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.MeetingRoom
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.ui.graphics.vector.ImageVector

internal fun tvControlIcon(iconKey: String): ImageVector = when (iconKey.trim().lowercase()) {
    "light", "lights", "lamp", "lamps" -> Icons.Rounded.Lightbulb
    "switch", "switches", "plug", "power" -> Icons.Rounded.PowerSettingsNew
    "scene", "scenes", "script", "sparkles" -> Icons.Rounded.AutoAwesome
    "climate", "thermostat", "temp" -> Icons.Rounded.Thermostat
    "room", "rooms" -> Icons.Rounded.MeetingRoom
    "pinned", "pin" -> Icons.Rounded.PushPin
    "active", "bolt" -> Icons.Rounded.Bolt
    "hidden", "visibility_off" -> Icons.Rounded.VisibilityOff
    "ambilight", "sunny" -> Icons.Rounded.WbSunny
    "refresh" -> Icons.Rounded.Refresh
    "qr", "qrcode" -> Icons.Rounded.QrCode2
    "dashboard", "kiosk" -> Icons.Rounded.Dashboard
    "source", "home" -> Icons.Rounded.Home
    "devices", "pc" -> Icons.Rounded.Devices
    "tools", "tune" -> Icons.Rounded.Tune
    "settings" -> Icons.Rounded.Settings
    "play" -> Icons.Rounded.PlayArrow
    "close" -> Icons.Rounded.Close
    else -> Icons.Rounded.GridView
}
