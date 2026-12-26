// SPDX-License-Identifier: MIT
package de.faserf.configbackup

import org.json.JSONObject

/**
 * Computes compact, human-readable per-section summaries and diffs for UI restore previews.
 */
object LauncherConfigDiff {
    fun summarize(doc: LauncherConfigDocument, current: LauncherConfigDocument? = null): ConfigDiffSummary {
        val phone = doc.sections.optJSONObject("phone")
        val workspace = phone?.optJSONObject("workspace")
        val items = workspace?.optJSONArray("items")
        var smartWidgets = 0
        var osWidgets = 0
        if (items != null) {
            for (i in 0 until items.length()) {
                when (items.optJSONObject(i)?.optString("type")) {
                    "smart_widget" -> smartWidgets++
                    "widget" -> osWidgets++
                }
            }
        }
        val tv = doc.sections.optJSONObject("tv")
        val tvChannels = tv?.optJSONObject("homeChannels")?.optJSONArray("channels")?.length() ?: 0
        val plugins = doc.sections.optJSONObject("plugins")
        val pluginCount = plugins?.optJSONArray("enabledIds")?.length()
            ?: plugins?.optJSONArray("installedIds")?.length()
            ?: 0

        val entries = ConfigSection.entries.mapNotNull { section ->
            val incomingFiltered = LauncherConfigCodec.filterSections(doc, setOf(section))
            if (incomingFiltered.length() == 0) return@mapNotNull null
            val currentFiltered = current?.let { LauncherConfigCodec.filterSections(it, setOf(section)) } ?: JSONObject()
            val changed = countChangedLeaves(currentFiltered, incomingFiltered)
            val label = when (section) {
                ConfigSection.LAYOUT -> when (doc.meta.platform) {
                    ConfigPlatform.ANDROID_PHONE -> "${workspace?.optInt("pageCount", 1) ?: 1} pages, ${items?.length() ?: 0} items, $smartWidgets smart widgets, $osWidgets OS widgets"
                    ConfigPlatform.ANDROID_TV -> "$tvChannels TV channels / rows"
                    ConfigPlatform.WEB_PWA -> "Navigation & layout overrides"
                    ConfigPlatform.WINDOWS_DESKTOP -> "Desktop layout"
                }
                ConfigSection.SETTINGS -> "Appearance, preferences & theme ($changed changed)"
                ConfigSection.SERVICES -> "Service endpoints & integrations ($changed changed)"
                ConfigSection.PLUGINS -> "$pluginCount plugins ($changed changed)"
                ConfigSection.WALLPAPER -> "${doc.assets.size} embedded image(s), wallpaper settings"
            }
            SectionDiffEntry(section, label, changed)
        }

        return ConfigDiffSummary(
            platform = doc.meta.platform,
            incomingDeviceId = doc.meta.deviceId,
            incomingAppVersion = doc.meta.appVersion,
            phonePages = workspace?.optInt("pageCount", 0) ?: 0,
            phoneItems = items?.length() ?: 0,
            smartWidgets = smartWidgets,
            osWidgets = osWidgets,
            tvChannels = tvChannels,
            pluginCount = pluginCount,
            assetCount = doc.assets.size,
            hasEncryptedSecrets = doc.secretsEnc != null,
            hasPlaintextSecrets = doc.secrets != null && doc.secrets.length() > 0,
            sections = entries,
            notices = doc.notices,
        )
    }

    private fun countChangedLeaves(cur: JSONObject, inc: JSONObject): Int {
        var count = 0
        val keys = inc.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val iv = inc.opt(k)
            val cv = cur.opt(k)
            if (iv is JSONObject && cv is JSONObject) {
                count += countChangedLeaves(cv, iv)
            } else if (iv?.toString() != cv?.toString()) {
                count++
            }
        }
        return count
    }
}
