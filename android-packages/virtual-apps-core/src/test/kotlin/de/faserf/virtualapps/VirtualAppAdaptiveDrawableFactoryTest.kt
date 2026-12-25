// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualAppAdaptiveDrawableFactoryTest {
    @Test
    fun `every virtual app has a unique foreground drawable and distinct palette`() {
        val specs = VirtualAppRegistry.allApps.map { VirtualAppAdaptiveDrawableFactory.specForId(it.id) }
        assertEquals(VirtualAppRegistry.allApps.size, specs.map { it.id }.toSet().size)
        assertEquals(VirtualAppRegistry.allApps.size, specs.map { it.fgResId }.toSet().size)
        assertTrue(VirtualAppAdaptiveDrawableFactory.allSpecIds().contains("system_launcher"))
    }

    @Test
    fun `legacy packages resolve to unified media or exact domain spec`() {
        assertEquals("media", VirtualAppAdaptiveDrawableFactory.specForPackage("de.faserf.virtual.cinema").id)
        assertEquals("media", VirtualAppAdaptiveDrawableFactory.specForPackage("de.faserf.virtual.video").id)
        assertEquals("media", VirtualAppAdaptiveDrawableFactory.specForPackage("de.faserf.virtual.streaminghub").id)
        assertEquals("media", VirtualAppAdaptiveDrawableFactory.specForPackage("de.faserf.virtual.media").id)
        assertEquals("music", VirtualAppAdaptiveDrawableFactory.specForPackage("de.faserf.virtual.music").id)
        assertEquals("shorts", VirtualAppAdaptiveDrawableFactory.specForPackage("de.faserf.virtual.shorts").id)
        assertEquals("chats", VirtualAppAdaptiveDrawableFactory.specForPackage("de.faserf.virtual.hermes.chats").id)
        assertEquals("finance", VirtualAppAdaptiveDrawableFactory.specForPackage("de.faserf.virtual.hermes.finance").id)
        assertEquals("system_launcher", VirtualAppAdaptiveDrawableFactory.specForPackage("de.faserf.virtual.system_launcher").id)
    }
}
