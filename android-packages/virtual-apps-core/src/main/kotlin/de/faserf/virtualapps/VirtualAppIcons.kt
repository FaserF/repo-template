// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.SlowMotionVideo
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import de.faserf.designsystem.tokens.FaserfEcoAccents

/**
 * Shared icon and accent mapping for virtual apps across Phone and TV hubs.
 */
object VirtualAppIcons {
    fun iconFor(iconKey: String): ImageVector = when (iconKey.lowercase()) {
        "settings" -> Icons.Rounded.Settings
        "tv_remote" -> Icons.Rounded.SettingsRemote
        "cinema", "media" -> Icons.Rounded.Movie
        "music" -> Icons.Rounded.MusicNote
        "shorts" -> Icons.Rounded.SlowMotionVideo
        "video" -> Icons.Rounded.SmartDisplay
        "media_hub" -> Icons.Rounded.PlayCircle
        "hermes" -> Icons.Rounded.SmartToy
        "chats" -> Icons.Rounded.ChatBubbleOutline
        "monitor" -> Icons.Rounded.MonitorHeart
        "agy", "agents" -> Icons.Rounded.AutoAwesome
        "integrations" -> Icons.Rounded.Extension
        "updates" -> Icons.Rounded.SystemUpdate
        "store" -> Icons.Rounded.ShoppingBag
        "streaming_hub" -> Icons.Rounded.LiveTv
        "messaging_hub" -> Icons.Rounded.Forum
        "google_home" -> Icons.Rounded.Home
        "virtual_android" -> Icons.Rounded.PhoneAndroid
        "automations" -> Icons.Rounded.Bolt
        "news" -> Icons.Rounded.Newspaper
        "coding_fleet" -> Icons.Rounded.Code
        "team_agora" -> Icons.Rounded.Groups
        "knowledge_memory" -> Icons.Rounded.Psychology
        "finance" -> Icons.Rounded.AccountBalanceWallet
        "gameseerr" -> Icons.Rounded.SportsEsports
        "shop_studio" -> Icons.Rounded.Storefront
        "omnidesk" -> Icons.Rounded.Keyboard
        "pwa_host" -> Icons.Rounded.Language
        "switchcraft" -> Icons.Rounded.Bolt
        "nexscore" -> Icons.Rounded.SportsEsports
        "morphe" -> Icons.Rounded.SystemUpdate
        else -> Icons.Rounded.Apps
    }

    fun accentFor(app: VirtualAppManifest): Color = when (app.id) {
        VirtualAppRegistry.CORE_SETTINGS -> FaserfEcoAccents.Infra.accent
        VirtualAppRegistry.CORE_TV_REMOTE -> FaserfEcoAccents.Ha.accent
        VirtualAppRegistry.CORE_MEDIA,
        VirtualAppRegistry.CORE_CINEMA,
        VirtualAppRegistry.CORE_MUSIC -> FaserfEcoAccents.Jellyfin.accent
        VirtualAppRegistry.CORE_SHORTS -> FaserfEcoAccents.Switchcraft.accent
        VirtualAppRegistry.CORE_VIDEO -> FaserfEcoAccents.Switchcraft.accent
        VirtualAppRegistry.CORE_HERMES,
        VirtualAppRegistry.CORE_AGENTS -> FaserfEcoAccents.App.accent
        VirtualAppRegistry.CORE_INTEGRATIONS -> FaserfEcoAccents.Ha.accent
        VirtualAppRegistry.CORE_UPDATES -> FaserfEcoAccents.Nexscore.accent
        VirtualAppRegistry.CORE_STORE -> FaserfEcoAccents.Nexscore.accent
        VirtualAppRegistry.CORE_STREAMING_HUB -> FaserfEcoAccents.Jellyfin.accent
        VirtualAppRegistry.CORE_MESSAGING_HUB -> FaserfEcoAccents.App.accent
        VirtualAppRegistry.CORE_GOOGLE_HOME -> FaserfEcoAccents.Ha.accent
        VirtualAppRegistry.CORE_VIRTUAL_ANDROID -> FaserfEcoAccents.Infra.accent
        VirtualAppRegistry.HERMES_FINANCE -> FaserfEcoAccents.Nexscore.accent
        VirtualAppRegistry.HERMES_GAMESEERR -> FaserfEcoAccents.Switchcraft.accent
        VirtualAppRegistry.HERMES_MONITOR,
        VirtualAppRegistry.HERMES_AUTOMATIONS,
        VirtualAppRegistry.HERMES_OMNIDESK,
        VirtualAppRegistry.HERMES_CODING_FLEET -> FaserfEcoAccents.Infra.accent
        VirtualAppRegistry.HERMES_NEWS,
        VirtualAppRegistry.HERMES_KNOWLEDGE_MEMORY -> FaserfEcoAccents.Ha.accent
        VirtualAppRegistry.HERMES_SHOP_STUDIO -> FaserfEcoAccents.Jellyfin.accent
        VirtualAppRegistry.PLUGIN_SWITCHCRAFT -> FaserfEcoAccents.Switchcraft.accent
        VirtualAppRegistry.PLUGIN_NEXSCORE -> FaserfEcoAccents.Nexscore.accent
        VirtualAppRegistry.PLUGIN_MORPHE -> FaserfEcoAccents.App.accent
        else -> FaserfEcoAccents.App.accent
    }
}
