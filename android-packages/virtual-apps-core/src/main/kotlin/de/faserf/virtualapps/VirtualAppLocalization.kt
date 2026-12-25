// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import android.content.Context

/**
 * Resolves concise localized display titles (never truncating in 4-column drawers)
 * and subtitles for all 23 virtual apps while keeping English defaults on [VirtualAppManifest].
 */
object VirtualAppLocalization {
    fun localizedTitle(context: Context, app: VirtualAppManifest): String {
        val resId = when (app.id) {
            VirtualAppRegistry.CORE_SETTINGS -> R.string.vapp_core_settings_title
            VirtualAppRegistry.CORE_TV_REMOTE -> R.string.vapp_core_remote_title
            VirtualAppRegistry.CORE_MEDIA -> R.string.vapp_core_media_title
            VirtualAppRegistry.CORE_MUSIC -> R.string.vapp_core_music_title
            VirtualAppRegistry.CORE_SHORTS -> R.string.vapp_core_shorts_title
            VirtualAppRegistry.CORE_HERMES -> R.string.vapp_core_hermes_title
            VirtualAppRegistry.CORE_AGENTS -> R.string.vapp_core_agents_title
            VirtualAppRegistry.CORE_INTEGRATIONS -> R.string.vapp_core_integrations_title
            VirtualAppRegistry.CORE_UPDATES -> R.string.vapp_core_updates_title
            VirtualAppRegistry.CORE_STORE -> R.string.vapp_core_store_title
            VirtualAppRegistry.CORE_MESSAGING_HUB -> R.string.vapp_core_messaging_hub_title
            VirtualAppRegistry.CORE_GOOGLE_HOME -> R.string.vapp_core_google_home_title
            VirtualAppRegistry.CORE_VIRTUAL_ANDROID -> R.string.vapp_core_virtual_android_title
            VirtualAppRegistry.HERMES_CHATS -> R.string.vapp_hermes_chats_title
            VirtualAppRegistry.HERMES_MONITOR -> R.string.vapp_hermes_monitor_title
            VirtualAppRegistry.HERMES_AUTOMATIONS -> R.string.vapp_hermes_automations_title
            VirtualAppRegistry.HERMES_NEWS -> R.string.vapp_hermes_news_title
            VirtualAppRegistry.HERMES_CODING_FLEET -> R.string.vapp_hermes_coding_title
            VirtualAppRegistry.HERMES_TEAM_AGORA -> R.string.vapp_hermes_agora_title
            VirtualAppRegistry.HERMES_KNOWLEDGE_MEMORY -> R.string.vapp_hermes_memory_title
            VirtualAppRegistry.HERMES_FINANCE -> R.string.vapp_hermes_finance_title
            VirtualAppRegistry.HERMES_GAMESEERR -> R.string.vapp_hermes_gameseerr_title
            VirtualAppRegistry.HERMES_SHOP_STUDIO -> R.string.vapp_hermes_shop_title
            VirtualAppRegistry.HERMES_OMNIDESK -> R.string.vapp_hermes_omnidesk_title
            VirtualAppRegistry.HERMES_PWA_HOST -> R.string.vapp_hermes_pwa_title
            else -> return app.title
        }
        return context.getString(resId)
    }

    fun localizedSubtitle(context: Context, app: VirtualAppManifest): String {
        val resId = when (app.id) {
            VirtualAppRegistry.CORE_SETTINGS -> R.string.vapp_core_settings_sub
            VirtualAppRegistry.CORE_TV_REMOTE -> R.string.vapp_core_remote_sub
            VirtualAppRegistry.CORE_MEDIA -> R.string.vapp_core_media_sub
            VirtualAppRegistry.CORE_MUSIC -> R.string.vapp_core_music_sub
            VirtualAppRegistry.CORE_SHORTS -> R.string.vapp_core_shorts_sub
            VirtualAppRegistry.CORE_HERMES -> R.string.vapp_core_hermes_sub
            VirtualAppRegistry.CORE_AGENTS -> R.string.vapp_core_agents_sub
            VirtualAppRegistry.CORE_INTEGRATIONS -> R.string.vapp_core_integrations_sub
            VirtualAppRegistry.CORE_UPDATES -> R.string.vapp_core_updates_sub
            VirtualAppRegistry.CORE_STORE -> R.string.vapp_core_store_sub
            VirtualAppRegistry.CORE_MESSAGING_HUB -> R.string.vapp_core_messaging_hub_sub
            VirtualAppRegistry.CORE_GOOGLE_HOME -> R.string.vapp_core_google_home_sub
            VirtualAppRegistry.CORE_VIRTUAL_ANDROID -> R.string.vapp_core_virtual_android_sub
            else -> return app.subtitle
        }
        return context.getString(resId)
    }
}
