// SPDX-License-Identifier: MIT
package de.faserf.tvremote

import de.faserf.tvremote.debloat.CatalogDeviceEntry
import de.faserf.tvremote.debloat.DebloatEngine
import de.faserf.tvremote.debloat.ProtectedPackagesGuard
import de.faserf.tvremote.debloat.TvHistoryAndRestore
import de.faserf.tvremote.devices.InMemoryTvKeyValueStore
import de.faserf.tvremote.transport.ShellResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DebloatSafetyRulesTest {
    @Test
    fun protectedGuardCannotBeRemovedByRemoteList() {
        val guard = ProtectedPackagesGuard(
            remoteProtected = mapOf("com.vendor.extra" to "tv_inputs_remote"),
        )
        assertTrue(guard.isProtected("com.android.settings"))
        assertTrue(guard.isProtected("com.google.android.gms"))
        assertTrue(guard.isProtected("de.fabiseitz.launcher"))
        assertTrue(guard.isProtected("de.faserf.customapp"))
        assertTrue(guard.isProtected("com.vendor.extra"))
        assertEquals("faserf_core", guard.protectionReason("de.fabiseitz.launcher"))
        assertEquals("settings", guard.protectionReason("com.android.settings"))
    }

    @Test
    fun builtInAppUsesOnlyDisableNeverUninstall() = runTest {
        val store = InMemoryTvKeyValueStore()
        val history = TvHistoryAndRestore(store)
        val engine = DebloatEngine(ProtectedPackagesGuard(), history, store)
        val transport = FakeTvTransport { cmd ->
            when {
                cmd == "pm list packages -d" -> Result.success(ShellResult(""))
                cmd.startsWith("pm disable-user") -> Result.success(ShellResult("Package new state: disabled-user"))
                else -> Result.success(ShellResult("Success"))
            }
        }

        val blocked = engine.uninstallUserPackage(
            tvId = "tv1",
            transport = transport,
            packageName = "com.example.systembloat",
            userPackages = emptySet(),
            confirmedByUser = true,
        )
        assertFalse(blocked.succeeded)
        assertEquals("system_app_uninstall_forbidden", blocked.blockedReason)
        assertTrue(transport.commands.none { it.startsWith("pm uninstall") })

        val disabled = engine.disablePackage("tv1", transport, "com.example.systembloat")
        assertTrue(disabled.succeeded)
        assertEquals("pm disable-user --user 0 com.example.systembloat", disabled.commandExecuted)
    }

    @Test
    fun protectedPackageDisableIsBlocked() = runTest {
        val store = InMemoryTvKeyValueStore()
        val engine = DebloatEngine(ProtectedPackagesGuard(), TvHistoryAndRestore(store), store)
        val transport = FakeTvTransport()

        val result = engine.disablePackage("tv1", transport, "com.android.vending")
        assertFalse(result.succeeded)
        assertTrue(transport.commands.isEmpty())
    }

    @Test
    fun modelMatchingFindsExactAndSuggestions() {
        val store = InMemoryTvKeyValueStore()
        val engine = DebloatEngine(ProtectedPackagesGuard(), TvHistoryAndRestore(store), store)
        val catalog = listOf(
            CatalogDeviceEntry("gtv", "Google TV Streamer", "google/streamer.json", "", listOf("Google TV Streamer"), listOf("kirkwood"), listOf("Google")),
            CatalogDeviceEntry("ccwgtv", "Chromecast 4K", "google/sabrina.json", "", listOf("Chromecast"), listOf("sabrina"), listOf("Google")),
        )
        val match = engine.matchModel(catalog, "Google", "Google TV Streamer", "kirkwood")
        assertEquals("gtv", match.exact?.id)
        assertEquals(2, match.suggestions.size)
    }

    @Test
    fun userAppUninstallRequiresExplicitConfirmation() = runTest {
        val store = InMemoryTvKeyValueStore()
        val engine = DebloatEngine(ProtectedPackagesGuard(), TvHistoryAndRestore(store), store)
        val transport = FakeTvTransport { Result.success(ShellResult("Success")) }

        val rejected = engine.uninstallUserPackage(
            tvId = "tv1",
            transport = transport,
            packageName = "com.example.game",
            userPackages = setOf("com.example.game"),
            confirmedByUser = false,
        )
        assertFalse(rejected.succeeded)
        assertEquals("confirmation_required", rejected.blockedReason)

        val ok = engine.uninstallUserPackage(
            tvId = "tv1",
            transport = transport,
            packageName = "com.example.game",
            userPackages = setOf("com.example.game"),
            confirmedByUser = true,
        )
        assertTrue(ok.succeeded)
    }
}
