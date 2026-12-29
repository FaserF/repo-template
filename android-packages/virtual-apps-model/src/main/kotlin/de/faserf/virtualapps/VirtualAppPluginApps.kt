// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

/** Optional plugin-backed virtual sub-apps separated to keep [VirtualAppRegistry] concise. */
internal fun buildPluginVirtualApps(): List<VirtualAppManifest> = listOf(
    VirtualAppManifest(
        id = VirtualAppRegistry.PLUGIN_SWITCHCRAFT,
        virtualPackage = "de.faserf.virtual.switchcraft",
        title = "SwitchCraft",
        subtitle = "Silent installer packaging, WinGet & Intune tools",
        category = VirtualAppCategory.PLUGIN,
        iconKey = "switchcraft",
        aliasClassName = "de.faserf.virtualapps.alias.SwitchCraftAlias",
        supportsPhone = true,
        supportsTv = false,
        supportsOffline = false,
        defaultAliasOnPhone = false,
        defaultAliasOnTv = false,
        enabledByDefault = false,
        pluginSlug = "switchcraft",
        accentColorArgb = 0xFFD64938.toInt(),
        pwaSubdomainSlug = "switchcraft",
        hasSystemAlias = true,
        quickActions = listOf(
            VirtualAppQuickAction("switchcraft_open", "Open SwitchCraft", "faserf-app://switchcraft"),
            VirtualAppQuickAction("switchcraft_wizard", "Packaging Wizard", "faserf-app://switchcraft?tab=wizard"),
            VirtualAppQuickAction("switchcraft_winget", "WinGet Search", "faserf-app://switchcraft?tab=winget"),
        ),
    ),
    VirtualAppManifest(
        id = VirtualAppRegistry.PLUGIN_MORPHE,
        virtualPackage = "de.faserf.virtual.morphe",
        title = "Morphe",
        subtitle = "Managed APK patching, updates & fleet sync",
        category = VirtualAppCategory.PLUGIN,
        iconKey = "morphe",
        aliasClassName = "de.faserf.virtualapps.alias.MorpheAlias",
        supportsPhone = true,
        supportsTv = false,
        supportsOffline = false,
        defaultAliasOnPhone = false,
        defaultAliasOnTv = false,
        enabledByDefault = false,
        pluginSlug = "morphe",
        accentColorArgb = 0xFFA855F7.toInt(),
        pwaSubdomainSlug = "morphe",
        hasSystemAlias = false,
        quickActions = listOf(
            VirtualAppQuickAction("morphe_open", "Patch Manager", "faserf-app://integrations"),
        ),
    ),
)
