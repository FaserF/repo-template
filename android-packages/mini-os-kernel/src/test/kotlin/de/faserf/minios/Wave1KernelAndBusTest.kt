// SPDX-License-Identifier: MIT
package de.faserf.minios

import de.faserf.plugin.PluginHttpSecurity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class Wave1KernelAndBusTest {
    @Test
    fun officialCatalogHas89UniqueSlugs() {
        assertEquals(89, OfficialPluginCatalog.ALL.size)
        assertEquals(89, OfficialPluginCatalog.ALL_SLUGS.size)
        assertEquals("transit", OfficialPluginCatalog.BY_SLUG.getValue(OfficialPluginCatalog.SLUG_DBF_TRANSIT).virtualAppId)
        assertEquals("transit", OfficialPluginCatalog.BY_SLUG.getValue(OfficialPluginCatalog.SLUG_BAHNVORHERSAGE).virtualAppId)
        val appStore = OfficialPluginCatalog.BY_SLUG.getValue(OfficialPluginCatalog.SLUG_APP_STORE)
        assertTrue(appStore.coreProtected)
        assertTrue(OfficialPluginCatalog.toManifest(appStore).resolvedFacets().isNotEmpty())
        val nexScore = OfficialPluginCatalog.BY_SLUG.getValue(OfficialPluginCatalog.SLUG_NEXSCORE)
        assertFalse(nexScore.coreProtected)
        assertFalse(OfficialPluginCatalog.toManifest(nexScore).removable)
        assertFalse(OfficialPluginCatalog.normalizeManifest(OfficialPluginCatalog.toManifest(nexScore)).removable)
        val updateSources = OfficialPluginCatalog.ALL.filter { it.slug.startsWith("update-source-") }
        assertEquals(7, updateSources.size)
        assertTrue(updateSources.all { it.engine?.startsWith("native:") == true })
    }

    @Test
    fun deepLinkBusRoutesUnifiedAgentsAndMusicRecognize() {
        val coding = FaserfDeepLinkBus.parse("faserf-app://coding_fleet")
        assertEquals(FaserfDeepLinkTarget.VirtualApp("agents", tab = "coding"), coding)

        val agora = FaserfDeepLinkBus.parse("faserf-app://team_agora")
        assertEquals(FaserfDeepLinkTarget.VirtualApp("agents", tab = "agora"), agora)

        val integrations = FaserfDeepLinkBus.parse("faserf-app://feed/integrations")
        assertEquals(FaserfDeepLinkTarget.IntegrationsHub(""), integrations)

        val music = FaserfDeepLinkBus.parse("faserf-app://music?action=recognize")
        assertEquals(FaserfDeepLinkTarget.MusicAction(recognize = true), music)

        val handoff = HandoffContextState(route = "agents", tab = "coding", sessionId = "s42", positionMs = 1234L)
        val parsed = FaserfDeepLinkBus.parse(FaserfDeepLinkBus.buildHandoffUri(handoff))
        assertEquals(FaserfDeepLinkTarget.Handoff(handoff), parsed)
    }

    @Test
    fun ecosystemBusDispatchesActionAndRecordsReceipt() = runBlocking {
        FaserfEcosystemBus.clearForTesting()
        FaserfEcosystemBus.registerActionHandler("test.toggle") { req ->
            CrossAppActionReceipt(id = "r1", source = req.source, action = req.actionId, summary = "Toggled", rollbackId = "rb1")
        }
        val receipt = FaserfEcosystemBus.dispatchAction(CrossAppActionRequest("test.toggle", source = "voice"))
        assertNotNull(receipt)
        assertEquals(1, FaserfEcosystemBus.recentReceipts.value.size)
        FaserfEcosystemBus.markReceiptRolledBack("r1", ok = true)
        assertTrue(FaserfEcosystemBus.recentReceipts.value.isEmpty())
    }

    @Test
    fun pluginHttpSecurityAllowsPrivateNetOnlyWhenApprovedAndAlwaysBlocksMetadata() {
        val lan = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 10))
        val metadata = InetAddress.getByAddress(byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte()))
        val cgnat = InetAddress.getByAddress(byteArrayOf(100, 65, 0, 1))

        assertTrue(PluginHttpSecurity.isBlockedAddress(lan, allowPrivateNetwork = false))
        assertFalse(PluginHttpSecurity.isBlockedAddress(lan, allowPrivateNetwork = true))
        assertTrue(PluginHttpSecurity.isBlockedAddress(cgnat, allowPrivateNetwork = false))
        assertFalse(PluginHttpSecurity.isBlockedAddress(cgnat, allowPrivateNetwork = true))
        assertTrue(PluginHttpSecurity.isBlockedAddress(metadata, allowPrivateNetwork = false))
        assertTrue(PluginHttpSecurity.isBlockedAddress(metadata, allowPrivateNetwork = true))
    }
}
