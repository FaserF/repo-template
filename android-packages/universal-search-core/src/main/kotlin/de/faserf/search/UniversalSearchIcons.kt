// SPDX-License-Identifier: MIT
package de.faserf.search

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Blinds
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.MeetingRoom
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shop
import androidx.compose.material.icons.rounded.Shortcut
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.ui.graphics.vector.ImageVector

internal object UniversalSearchIcons {
    fun resolve(key: String, kind: SearchResultKind? = null): ImageVector = when (key.lowercase()) {
        "apps" -> Icons.Rounded.Apps
        "light", "lightbulb" -> Icons.Rounded.Lightbulb
        "switch", "power" -> Icons.Rounded.PowerSettingsNew
        "fan" -> Icons.Rounded.Air
        "climate", "thermostat" -> Icons.Rounded.Thermostat
        "cover", "blinds" -> Icons.Rounded.Blinds
        "media_player", "tv" -> Icons.Rounded.Tv
        "lock" -> Icons.Rounded.Lock
        "vacuum" -> Icons.Rounded.CleaningServices
        "scene", "script" -> Icons.Rounded.PlayCircle
        "area", "room" -> Icons.Rounded.MeetingRoom
        "scrum", "task", "board", "kanban" -> Icons.Rounded.TaskAlt
        "hermes", "memory" -> Icons.Rounded.Psychology
        "wiki", "openwiki" -> Icons.Rounded.MenuBook
        "integrations", "hub" -> Icons.Rounded.Extension
        "settings", "tune" -> Icons.Rounded.Settings
        "finance", "wallet" -> Icons.Rounded.AccountBalanceWallet
        "invoice", "bill" -> Icons.Rounded.ReceiptLong
        "document", "doc" -> Icons.Rounded.Description
        "pdf" -> Icons.Rounded.PictureAsPdf
        "music", "spotify", "ytm" -> Icons.Rounded.MusicNote
        "media", "movie", "jellyfin", "seerr" -> Icons.Rounded.Movie
        "play" -> Icons.Rounded.PlayArrow
        "store", "shop" -> Icons.Rounded.Shop
        "flashlight" -> Icons.Rounded.FlashlightOn
        "wifi" -> Icons.Rounded.Wifi
        "bluetooth" -> Icons.Rounded.Bluetooth
        "volume" -> Icons.Rounded.VolumeUp
        "dnd" -> Icons.Rounded.DoNotDisturbOn
        "timer", "alarm" -> Icons.Rounded.Timer
        "calc", "calculate" -> Icons.Rounded.Calculate
        "person", "contact" -> Icons.Rounded.Person
        "call" -> Icons.Rounded.Call
        "sms", "chat" -> Icons.Rounded.Chat
        "shortcut" -> Icons.Rounded.Shortcut
        "map", "maps" -> Icons.Rounded.Map
        "mail", "gmail" -> Icons.Rounded.Mail
        "calendar" -> Icons.Rounded.CalendarMonth
        "translate" -> Icons.Rounded.Translate
        "ai", "gemini", "sparkles" -> Icons.Rounded.AutoAwesome
        "open" -> Icons.Rounded.OpenInNew
        "google", "search" -> Icons.Rounded.Search
        else -> when (kind) {
            SearchResultKind.APP -> Icons.Rounded.Apps
            SearchResultKind.HA_DEVICE -> Icons.Rounded.Lightbulb
            SearchResultKind.HA_SCENE_SCRIPT -> Icons.Rounded.PlayCircle
            SearchResultKind.HA_AREA -> Icons.Rounded.MeetingRoom
            SearchResultKind.SCRUM_TASK -> Icons.Rounded.TaskAlt
            SearchResultKind.HERMES_MEMORY -> Icons.Rounded.Psychology
            SearchResultKind.HERMES_SESSION -> Icons.Rounded.Chat
            SearchResultKind.HERMES_WIKI -> Icons.Rounded.MenuBook
            SearchResultKind.INTEGRATED_APP -> Icons.Rounded.Extension
            SearchResultKind.LAUNCHER_SETTING -> Icons.Rounded.Settings
            SearchResultKind.FINANCE_METRIC -> Icons.Rounded.AccountBalanceWallet
            SearchResultKind.FINANCE_INVOICE -> Icons.Rounded.ReceiptLong
            SearchResultKind.PAPERLESS_DOC -> Icons.Rounded.Description
            SearchResultKind.MUSIC_TRACK -> Icons.Rounded.MusicNote
            SearchResultKind.MEDIA_ITEM -> Icons.Rounded.Movie
            SearchResultKind.STORE_APP -> Icons.Rounded.Shop
            SearchResultKind.CALCULATOR_CONVERTER -> Icons.Rounded.Calculate
            SearchResultKind.CONTACT -> Icons.Rounded.Person
            SearchResultKind.APP_SHORTCUT -> Icons.Rounded.Shortcut
            SearchResultKind.LOCAL_FILE -> Icons.Rounded.Description
            SearchResultKind.CALENDAR_EVENT -> Icons.Rounded.CalendarMonth
            SearchResultKind.INSTANT_ANSWER -> Icons.Rounded.AutoAwesome
            SearchResultKind.DIRECT_URL -> Icons.Rounded.OpenInNew
            SearchResultKind.SYSTEM_SETTING -> Icons.Rounded.Settings
            SearchResultKind.IN_APP_SEARCH -> Icons.Rounded.Search
            SearchResultKind.AI_ANSWER -> Icons.Rounded.AutoAwesome
            else -> Icons.Rounded.Search
        }
    }
}
