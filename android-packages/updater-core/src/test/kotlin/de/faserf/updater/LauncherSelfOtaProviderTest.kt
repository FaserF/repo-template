// SPDX-License-Identifier: MIT
package de.faserf.updater

import de.faserf.plugin.PluginUpdateActionResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherSelfOtaProviderTest {
    @Test
    fun emitsPinnedHeroWithChannelPolicyAndDelegatesCallbacks() = runTest {
        val called = mutableListOf<String>()
        val provider = LauncherSelfOtaProvider(
            checkSelfOta = {
                SelfOtaSnapshot(
                    installedVersion = "1.5.0",
                    latestVersion = "1.6.0-beta.1",
                    channel = UpdateChannel.BETA,
                    autoPolicy = UpdateAutoPolicy.AUTO_INSTALL,
                    releaseNotes = "Beta release notes",
                    releaseUrl = "https://github.com/FaserF/Cevlon/releases/tag/v1.6.0-beta.1",
                    downloadUrl = "https://example.invalid/app.apk",
                    sha256 = "abcdef1234567890",
                    assetSizeBytes = 12_582_912L,
                )
            },
            onInstall = { _, _, _ -> called += "install"; PluginUpdateActionResult(ok = true) },
            onSkip = { called += "skip"; PluginUpdateActionResult(ok = true) },
            onClearSkip = { called += "clearSkip"; PluginUpdateActionResult(ok = true) },
            onCancel = { called += "cancel"; PluginUpdateActionResult(ok = true) },
        )

        val items = provider.checkUpdates(UpdateCheckContext(deviceId = "d1", deviceName = "Phone"))
        assertEquals(1, items.size)
        val hero = items.single()
        assertEquals(BuiltInUpdateCatalog.ID_LAUNCHER, hero.id)
        assertEquals(LauncherSelfOtaProvider.PROVIDER_ID, hero.providerId)
        assertEquals(LauncherSelfOtaProvider.CATEGORY_ID, hero.categoryId)
        assertEquals(UpdateTargetKind.LAUNCHER, hero.kind)
        assertTrue(hero.hasUpdate)
        assertTrue(hero.autoUpdate)
        assertEquals("true", hero.metadata[LauncherSelfOtaProvider.METADATA_PINNED_HERO])
        assertEquals("beta", hero.metadata[LauncherSelfOtaProvider.METADATA_CHANNEL])
        assertEquals("auto_install", hero.metadata[LauncherSelfOtaProvider.METADATA_AUTO_POLICY])
        assertEquals(InstallPhase.AVAILABLE, hero.phase)
        assertEquals("Beta release notes", provider.fetchReleaseNotes(hero))

        assertTrue(provider.installUpdate(hero).ok)
        assertTrue(provider.skipUpdate(hero).ok)
        assertTrue(provider.clearSkip(hero).ok)
        assertTrue(provider.cancelUpdate(hero).ok)
        assertEquals(listOf("install", "skip", "clearSkip", "cancel"), called)
    }
}
