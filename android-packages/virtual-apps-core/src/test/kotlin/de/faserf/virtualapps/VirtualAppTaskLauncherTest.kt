// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualAppTaskLauncherTest {
    @Test
    fun `deduplicated launch flags exclude MULTIPLE_TASK`() {
        val flags = VirtualAppTaskLauncher.DEDUPLICATED_LAUNCH_FLAGS
        assertTrue((flags and Intent.FLAG_ACTIVITY_NEW_DOCUMENT) != 0)
        assertTrue((flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertEquals(0, flags and Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
    }

    @Test
    fun `tv standalone policy respects toggle and system entry override`() {
        assertTrue(VirtualAppTaskLauncher.shouldLaunchStandaloneTask(isTv = false, tvStandaloneEnabled = false, isFromSystemEntry = false))
        assertTrue(VirtualAppTaskLauncher.shouldLaunchStandaloneTask(isTv = true, tvStandaloneEnabled = true, isFromSystemEntry = false))
        assertTrue(VirtualAppTaskLauncher.shouldLaunchStandaloneTask(isTv = true, tvStandaloneEnabled = false, isFromSystemEntry = true))
        assertFalse(VirtualAppTaskLauncher.shouldLaunchStandaloneTask(isTv = true, tvStandaloneEnabled = false, isFromSystemEntry = false))
    }

    @Test
    fun `core alias apps returns exactly the 15 core virtual apps with unique subdomain slugs`() {
        val coreAliases = VirtualAppRegistry.coreAliasApps()
        assertEquals(15, coreAliases.size)
        val slugs = VirtualAppRegistry.allApps.map { it.pwaSubdomainSlug }
        assertEquals(25, slugs.toSet().size)
        assertNotNull(VirtualAppRegistry.findBySubdomainSlug("music"))
        assertNotNull(VirtualAppRegistry.findBySubdomainSlug("webapps"))
        assertEquals("pwa_host", VirtualAppRegistry.findBySubdomainSlug("webapps")?.id)
        assertEquals("messaging_hub", VirtualAppRegistry.findBySubdomainSlug("messages")?.id)
        assertEquals("google_home", VirtualAppRegistry.findBySubdomainSlug("home")?.id)
    }

    @Test
    fun `live updates and bubbles flags match canonical sub-app spec`() {
        val liveIds = VirtualAppRegistry.allApps.filter { it.supportsLiveUpdates }.map { it.id }.toSet()
        assertEquals(setOf("media", "music", "updates", "coding_fleet", "monitor", "transit"), liveIds)
        val bubbleIds = VirtualAppRegistry.allApps.filter { it.supportsBubbles }.map { it.id }.toSet()
        assertEquals(setOf("messaging_hub", "chats", "hermes"), bubbleIds)
    }
}
