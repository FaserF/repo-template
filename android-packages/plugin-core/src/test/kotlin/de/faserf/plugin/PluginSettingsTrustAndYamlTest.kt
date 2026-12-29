// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSettingsTrustAndYamlTest {
    @Test
    fun `parses settings_placement and settings_ui from config yaml`() {
        val yaml = """
            slug: demo-addon
            name: "Demo Addon"
            version: "1.0.0"
            schema_version: "2.1"
            builtin: false
            removable: true
            capabilities:
              - settings_panel
              - inline_preview
            settings_placement:
              target_group: appearance
              mount_mode: inline
              order: 150
              title: "Demo Style"
              subtitle: "Customize demo cards"
              icon_key: palette
              keywords:
                - demo
                - cards
            settings_ui:
              - type: form_section
                title: "Display"
                fields:
                  - key: compact_mode
                    label: "Compact mode"
                    type: bool
                    value: "true"
              - type: badge
                text: "Community"
                tone: info
        """.trimIndent()

        val manifest = PluginYamlParser.parseManifest(yaml)
        assertTrue(PluginCapability.INLINE_PREVIEW in manifest.capabilities)
        val placement = manifest.settingsPlacement
        assertNotNull(placement)
        assertEquals("appearance", placement!!.targetGroup)
        assertEquals(PluginSettingsMountMode.INLINE, placement.mountMode)
        assertEquals(150, placement.order)
        assertEquals("Demo Style", placement.title)
        assertEquals("Customize demo cards", placement.subtitle)
        assertEquals("palette", placement.iconKey)
        assertEquals(listOf("demo", "cards"), placement.keywords)

        assertEquals(2, manifest.settingsUi.size)
        val form = manifest.settingsUi[0] as PluginUiNode.FormSection
        assertEquals("Display", form.title)
        assertEquals(1, form.fields.size)
        assertEquals("compact_mode", form.fields[0].key)
        assertEquals(PluginOptionType.BOOL, form.fields[0].type)
        val badge = manifest.settingsUi[1] as PluginUiNode.Badge
        assertEquals("Community", badge.text)
        assertEquals("info", badge.tone)

        // Round-trip through JSON serialization
        val roundTripped = PluginManifest.fromJson(manifest.toJson())
        assertEquals(placement, roundTripped.settingsPlacement)
        assertEquals(2, roundTripped.settingsUi.size)
    }

    @Test
    fun `trust policy blocks os_settings clamps order converts section and namespaces ids`() {
        val community = PluginManifest(
            slug = "community-ext",
            name = "Community Ext",
            version = "1.0.0",
            builtin = false,
            removable = true,
            coreProtected = false,
        )
        assertTrue(PluginSettingsTrustPolicy.isCommunity(community))

        val enforced = PluginSettingsTrustPolicy.enforcePlacement(
            community,
            PluginSettingsPlacement(
                targetGroup = "OS_SETTINGS",
                mountMode = PluginSettingsMountMode.SECTION,
                order = 5,
            ),
        )
        assertEquals("connections", enforced.targetGroup)
        assertEquals(PluginSettingsMountMode.SUBPAGE, enforced.mountMode)
        assertEquals(PluginSettingsTrustPolicy.COMMUNITY_MIN_ORDER, enforced.order)

        val unknownGroup = PluginSettingsTrustPolicy.enforcePlacement(
            community,
            PluginSettingsPlacement(targetGroup = "security_core", mountMode = PluginSettingsMountMode.INLINE, order = 200),
        )
        assertEquals("connections", unknownGroup.targetGroup)
        assertEquals(PluginSettingsMountMode.INLINE, unknownGroup.mountMode)
        assertEquals(200, unknownGroup.order)

        val id1 = PluginSettingsTrustPolicy.namespaceId("community-ext", "theme_color")
        val id2 = PluginSettingsTrustPolicy.namespaceId("community-ext", id1)
        assertEquals("plugin:community-ext:theme_color", id1)
        assertEquals(id1, id2)

        val contribution = PluginSettingsTrustPolicy.enforceContribution(
            community,
            PluginSettingsContribution(
                id = "main",
                pluginSlug = "spoofed-slug",
                placement = PluginSettingsPlacement(targetGroup = "os_settings", order = 1),
                title = "Ext",
                isCommunityPlugin = false,
            ),
        )
        assertEquals("plugin:community-ext:main", contribution.id)
        assertEquals("community-ext", contribution.pluginSlug)
        assertEquals("connections", contribution.placement.targetGroup)
        assertEquals(100, contribution.placement.order)
        assertTrue(contribution.isCommunityPlugin)
    }

    @Test
    fun `trust policy allows builtin protected plugins to mount os_settings sections`() {
        val core = PluginManifest(
            slug = "core-display",
            name = "Core Display",
            version = "1.0.0",
            builtin = true,
            removable = false,
            coreProtected = true,
        )
        assertFalse(PluginSettingsTrustPolicy.isCommunity(core))
        val enforced = PluginSettingsTrustPolicy.enforcePlacement(
            core,
            PluginSettingsPlacement(
                targetGroup = "os_settings",
                mountMode = PluginSettingsMountMode.SECTION,
                order = 10,
            ),
        )
        assertEquals("os_settings", enforced.targetGroup)
        assertEquals(PluginSettingsMountMode.SECTION, enforced.mountMode)
        assertEquals(10, enforced.order)
    }

    @Test
    fun `sandboxed plugin exposes declarative settingsFacet`() {
        val manifest = PluginManifest(
            slug = "decl-plugin",
            name = "Declarative Plugin",
            version = "1.0.0",
            settingsPlacement = PluginSettingsPlacement(targetGroup = "os_settings", order = 2),
            settingsUi = listOf(PluginUiNode.Badge(text = "Hello", tone = "ok")),
        )
        val plugin = SandboxedLauncherPlugin(manifest = manifest, source = "")
        val facet = plugin.settingsFacet()
        assertNotNull(facet)
        assertEquals("connections", facet!!.placement().targetGroup)
        assertEquals(100, facet.placement().order)

        val host = object : LauncherPluginHost {
            override fun getOption(slug: String, key: String): Any? = null
            override fun getOptions(slug: String): Map<String, Any?> = emptyMap()
            override fun getSecret(slug: String, key: String): String? = null
            override suspend fun httpGet(slug: String, url: String, headers: Map<String, String>): Result<String> =
                Result.failure(UnsupportedOperationException())
            override fun log(slug: String, level: String, message: String) = Unit
        }
        val items = facet.buildSettingsContributions(host)
        assertEquals(1, items.size)
        assertEquals("plugin:decl-plugin:main", items[0].id)
        assertTrue(items[0].isCommunityPlugin)
        assertEquals(1, items[0].uiNodes.size)
    }
}
