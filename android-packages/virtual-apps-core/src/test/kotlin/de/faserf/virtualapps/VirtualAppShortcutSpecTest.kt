// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualAppShortcutSpecTest {
    @Test
    fun `shortcut builder populates stable id deep link and label limits`() {
        val app = VirtualAppRegistry.findById("knowledge_memory")!!
        val spec = ShortcutSpecBuilder.build(app, rank = 2)

        assertEquals("faserf_vapp_knowledge_memory", spec.shortcutId)
        assertEquals("knowledge_memory", spec.appId)
        assertEquals("faserf-app://knowledge_memory", spec.deepLinkUri)
        assertEquals(app.aliasClassName, spec.aliasClassName)
        assertEquals(2, spec.rank)
        assertTrue(spec.shortLabel.length <= ShortcutSpecBuilder.MAX_SHORT_LABEL_CHARS)
        assertTrue(spec.longLabel.length <= ShortcutSpecBuilder.MAX_LONG_LABEL_CHARS)
    }

    @Test
    fun `dynamic shortcut batch deduplicates and respects android max limit`() {
        val apps = VirtualAppRegistry.coreApps + VirtualAppRegistry.coreApps + VirtualAppRegistry.hermesDomainApps
        val batch = ShortcutSpecBuilder.buildDynamicBatch(apps)

        assertEquals(ShortcutSpecBuilder.MAX_DYNAMIC_SHORTCUTS, batch.size)
        assertEquals(listOf(0, 1, 2, 3), batch.map { it.rank })
        assertEquals(listOf("settings", "tv_remote", "media_hub", "hermes"), batch.map { it.appId })
    }

    @Test
    fun `default alias flags match phone and tv expectations`() {
        val tvRemote = VirtualAppRegistry.findById("tv_remote")!!
        assertTrue(tvRemote.defaultAliasEnabled(isTv = false))
        assertFalse(tvRemote.defaultAliasEnabled(isTv = true))

        val settings = VirtualAppRegistry.findById("settings")!!
        assertTrue(settings.defaultAliasEnabled(isTv = false))
        assertTrue(settings.defaultAliasEnabled(isTv = true))
    }

    @Test
    fun `deep link parser strips path and query suffixes`() {
        assertEquals("hermes", VirtualAppManifest.parseDeepLinkId("faserf-app://hermes/open?thread=1"))
        assertEquals("agy", VirtualAppManifest.parseDeepLinkId("faserf-app://agy"))
        assertEquals(null, VirtualAppManifest.parseDeepLinkId("faserf-app://"))
        assertEquals(null, VirtualAppManifest.parseDeepLinkId("intent://hermes"))
    }
}
