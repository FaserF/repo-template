// SPDX-License-Identifier: MIT
package de.faserf.updater

/**
 * Normalizes noisy or redundant Jellyfin plugin repository labels for compact UI/notification display.
 */
internal fun normalizePluginSourceLabel(pluginName: String, repoName: String): String {
    val clean = repoName.trim()
    val pName = pluginName.trim()
    if (clean.isEmpty()) return "Jellyfin"
    if (clean.equals(pName, ignoreCase = true)) return "Jellyfin"
    if (pName.length >= 4 && clean.contains(pName, ignoreCase = true)) return "Jellyfin"
    val lower = clean.lowercase()
    if (lower.startsWith("jellyfin-plugin-") || lower.startsWith("jellyfin_plugin_")) return "Jellyfin"
    if (clean.length > 22 || (clean.contains('-') && !clean.contains(' '))) return "Jellyfin"
    return clean
}
