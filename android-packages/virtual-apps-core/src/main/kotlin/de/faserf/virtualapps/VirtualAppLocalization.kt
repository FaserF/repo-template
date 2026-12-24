// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import android.content.Context

/**
 * Resolves localized display titles and subtitles for core virtual apps while preserving
 * English defaults on [VirtualAppManifest] for JVM tests and non-Android callers.
 */
object VirtualAppLocalization {
    fun localizedTitle(context: Context, app: VirtualAppManifest): String {
        val resId = when (app.id) {
            VirtualAppRegistry.CORE_SETTINGS -> R.string.vapp_core_settings_title
            VirtualAppRegistry.CORE_TV_REMOTE -> R.string.vapp_core_remote_title
            VirtualAppRegistry.CORE_CINEMA -> R.string.vapp_core_cinema_title
            VirtualAppRegistry.CORE_MUSIC -> R.string.vapp_core_music_title
            VirtualAppRegistry.CORE_VIDEO -> R.string.vapp_core_video_title
            VirtualAppRegistry.CORE_HERMES -> R.string.vapp_core_hermes_title
            VirtualAppRegistry.CORE_AGENTS -> R.string.vapp_core_agents_title
            VirtualAppRegistry.CORE_INTEGRATIONS -> R.string.vapp_core_integrations_title
            VirtualAppRegistry.CORE_UPDATES -> R.string.vapp_core_updates_title
            else -> return app.title
        }
        return context.getString(resId)
    }

    fun localizedSubtitle(context: Context, app: VirtualAppManifest): String {
        val resId = when (app.id) {
            VirtualAppRegistry.CORE_SETTINGS -> R.string.vapp_core_settings_sub
            VirtualAppRegistry.CORE_TV_REMOTE -> R.string.vapp_core_remote_sub
            VirtualAppRegistry.CORE_CINEMA -> R.string.vapp_core_cinema_sub
            VirtualAppRegistry.CORE_MUSIC -> R.string.vapp_core_music_sub
            VirtualAppRegistry.CORE_VIDEO -> R.string.vapp_core_video_sub
            VirtualAppRegistry.CORE_HERMES -> R.string.vapp_core_hermes_sub
            VirtualAppRegistry.CORE_AGENTS -> R.string.vapp_core_agents_sub
            VirtualAppRegistry.CORE_INTEGRATIONS -> R.string.vapp_core_integrations_sub
            VirtualAppRegistry.CORE_UPDATES -> R.string.vapp_core_updates_sub
            else -> return app.subtitle
        }
        return context.getString(resId)
    }
}
