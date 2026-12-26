// SPDX-License-Identifier: MIT
package de.faserf.tvremote

import de.faserf.tvremote.apps.ApkBundleInstaller
import de.faserf.tvremote.apps.HomeLauncherSwitcher
import de.faserf.tvremote.apps.InstallActionKind
import de.faserf.tvremote.apps.InstallRefusal
import de.faserf.tvremote.debloat.DebloatEngine
import de.faserf.tvremote.debloat.ProtectedPackagesGuard
import de.faserf.tvremote.debloat.TvDebloatDevicesCatalog
import de.faserf.tvremote.debloat.TvHistoryAndRestore
import de.faserf.tvremote.devices.InMemoryTvKeyValueStore
import de.faserf.tvremote.files.TvFileManager
import de.faserf.tvremote.input.StreamingPresets
import de.faserf.tvremote.monitor.TvAdvancedMonitor
import de.faserf.tvremote.transport.AdbWirelessPairing
import de.faserf.tvremote.transport.CompanionWsTransport
import de.faserf.tvremote.transport.GamepadEvent
import de.faserf.tvremote.transport.PointerEvent
import de.faserf.tvremote.transport.RemoteKey
import de.faserf.tvremote.transport.ShellResult
import de.faserf.tvremote.transport.TvWolHelper
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

class Wave4ParityTest {
    @Test
    fun parsesReportsArrayInCatalogIndexJson() {
        val raw = """
            {
              "devices": [
                {
                  "id": "sony-x90l",
                  "name": "Sony Bravia X90L",
                  "file": "sony/x90l.json",
                  "reports": [
                    {
                      "manufacturer": "Sony",
                      "model": "XR-65X90L",
                      "device": "BRAVIA_VU3",
                      "product": "BRAVIA_VU3_EU",
                      "codes": ["vu3_alt"],
                      "names": ["X90L EU"]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val entries = TvDebloatDevicesCatalog.parseIndexJson(raw)
        assertEquals(1, entries.size)
        val e = entries.single()
        assertTrue("XR-65X90L" in e.matchModels)
        assertTrue("X90L EU" in e.matchModels)
        assertTrue("BRAVIA_VU3" in e.matchDevices)
        assertTrue("BRAVIA_VU3_EU" in e.matchDevices)
        assertTrue("vu3_alt" in e.matchDevices)
        assertTrue("Sony" in e.matchManufacturers)
    }

    @Test
    fun computesMd5ColonHexFingerprintMatchingAndroidTvDialog() {
        val rawBytes = byteArrayOf(0x40, 0x00, 0x00, 0x00, 0x11, 0x22, 0x33, 0x44)
        val b64 = Base64.getEncoder().encodeToString(rawBytes)
        val expected = MessageDigest.getInstance("MD5").digest(rawBytes)
            .joinToString(":") { "%02X".format(it) }
        assertEquals(expected, AdbWirelessPairing.computeAdbKeyFingerprint("$b64 user@host"))
    }

    @Test
    fun safetyRule1UsesPmUninstallWithoutUserFlagForUserApps() = runTest {
        val store = InMemoryTvKeyValueStore()
        val engine = DebloatEngine(ProtectedPackagesGuard(), TvHistoryAndRestore(store), store)
        val transport = FakeTvTransport { Result.success(ShellResult("Success")) }
        val res = engine.uninstallUserPackage(
            tvId = "tv1",
            transport = transport,
            packageName = "com.example.userapp",
            userPackages = setOf("com.example.userapp"),
            confirmedByUser = true,
        )
        assertTrue(res.succeeded)
        assertEquals("pm uninstall com.example.userapp", res.commandExecuted)
    }

    @Test
    fun expandedProtectedPackagesGuardProtectsWifiBtHdmiImeOta() {
        val guard = ProtectedPackagesGuard()
        assertTrue(guard.isProtected("com.android.wifi.resources"))
        assertTrue(guard.isProtected("com.android.bluetooth"))
        assertTrue(guard.isProtected("com.vendor.hdmi.control"))
        assertTrue(guard.isProtected("com.vendor.keyboard.ime"))
        assertTrue(guard.isProtected("com.tcl.fota.service"))
        assertTrue(guard.isProtected("com.custom.home", homePackages = setOf("com.custom.home")))
        assertFalse(guard.isProtected("com.android.providers.calendar"))
        assertFalse(guard.isProtected("me.efesser.flauncher", isUserApp = true))
    }

    @Test
    fun classifiesAllInstallFailuresAndReinstallAction() {
        assertEquals(InstallActionKind.REINSTALL, ApkBundleInstaller.classifyInstallAction(10, 10))
        assertEquals(InstallRefusal.SIGNATURE, ApkBundleInstaller.classifyInstallFailure("INSTALL_FAILED_UPDATE_INCOMPATIBLE"))
        assertEquals(InstallRefusal.DOWNGRADE, ApkBundleInstaller.classifyInstallFailure("INSTALL_FAILED_VERSION_DOWNGRADE"))
        assertEquals(InstallRefusal.NO_SPACE, ApkBundleInstaller.classifyInstallFailure("INSTALL_FAILED_INSUFFICIENT_STORAGE"))
        assertEquals(InstallRefusal.WRONG_CPU, ApkBundleInstaller.classifyInstallFailure("INSTALL_FAILED_NO_MATCHING_ABIS"))
        assertEquals(InstallRefusal.TV_TOO_OLD, ApkBundleInstaller.classifyInstallFailure("INSTALL_FAILED_OLDER_SDK"))
        assertEquals(InstallRefusal.APP_TOO_OLD, ApkBundleInstaller.classifyInstallFailure("INSTALL_FAILED_DEPRECATED_SDK_VERSION"))
        assertEquals(InstallRefusal.TEST_ONLY, ApkBundleInstaller.classifyInstallFailure("INSTALL_FAILED_TEST_ONLY"))
        assertEquals(InstallRefusal.MISSING_PARTS, ApkBundleInstaller.classifyInstallFailure("INSTALL_FAILED_MISSING_SPLIT"))
        assertEquals(InstallRefusal.CONFLICT, ApkBundleInstaller.classifyInstallFailure("INSTALL_FAILED_CONFLICTING_PROVIDER"))
        assertEquals(InstallRefusal.BROKEN, ApkBundleInstaller.classifyInstallFailure("INSTALL_PARSE_FAILED_NOT_APK"))
    }

    @Test
    fun companionWsPayloadsMatchServerContract() {
        val keyJson = CompanionWsTransport.buildKeyPayload(RemoteKey.DPAD_UP)
        assertEquals("key", keyJson.getString("type"))
        assertEquals("DPAD_UP", keyJson.getString("key"))
        assertEquals(19, keyJson.getInt("code"))

        val txtJson = CompanionWsTransport.buildTextPayload("hello")
        assertEquals("text", txtJson.getString("type"))
        assertEquals("hello", txtJson.getString("text"))

        val scrollJson = CompanionWsTransport.buildPointerPayload(PointerEvent.Scroll(1f, -2f))
        assertEquals("scroll", scrollJson.getString("type"))

        val gpJson = CompanionWsTransport.buildGamepadPayload(GamepadEvent(RemoteKey.BUTTON_A, true))
        assertEquals("gamepad", gpJson.getString("type"))
        assertEquals("BUTTON_A", gpJson.getString("key"))
        assertTrue(gpJson.getBoolean("pressed"))

        val launchJson = CompanionWsTransport.buildAppLaunchPayload("org.jellyfin.androidtv")
        assertEquals("app_launch", launchJson.getString("type"))
        assertEquals("org.jellyfin.androidtv", launchJson.getString("package"))
    }

    @Test
    fun wolMagicPacketAndArpParsingWork() {
        val arp = """
            IP address       HW type     Flags       HW address            Mask     Device
            192.0.2.10       0x1         0x2         aa:bb:cc:dd:ee:ff     *        wlan0
        """.trimIndent()
        assertEquals("AA:BB:CC:DD:EE:FF", TvWolHelper.parseMacFromArpTable(arp, "192.0.2.10"))
        val pkt = TvWolHelper.buildMagicPacket("AA:BB:CC:DD:EE:FF")
        assertEquals(102, pkt.size)
        for (i in 0 until 6) assertEquals(0xFF.toByte(), pkt[i])
        assertEquals(0xAA.toByte(), pkt[6])
        assertEquals(0xFF.toByte(), pkt[101])
    }

    @Test
    fun computesTwoSampleCpuDeltaAndHomeComponentParsing() {
        val s1 = TvAdvancedMonitor.parseCpuCounters("cpu  100 0 100 800 0 0 0 0")!!
        val s2 = TvAdvancedMonitor.parseCpuCounters("cpu  150 0 150 900 0 0 0 0")!!
        val pct = TvAdvancedMonitor.computeCpuDeltaPercent(s1.first, s1.second, s2.first, s2.second)
        assertEquals(50f, pct, 0.5f)
        assertEquals(0f, TvAdvancedMonitor.computeCpuDeltaPercent(null, null, s2.first, s2.second), 0.01f)

        val queryOut = """
            priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true
            com.overdevs.at4k/.MainActivity
            com.klevico.monet/.HomeActivity
        """.trimIndent()
        assertEquals("com.overdevs.at4k/.MainActivity", HomeLauncherSwitcher.findHomeComponentForPackage(queryOut, "com.overdevs.at4k"))
        assertEquals("com.klevico.monet", HomeLauncherSwitcher.parseComponentPackage("com.klevico.monet/.HomeActivity"))
    }

    @Test
    fun streamingPresetsHasSixtyPlusServicesAndCollisionSafeFileNaming() {
        assertTrue(StreamingPresets.all.size >= 60)
        assertEquals("movie (2).mkv", TvFileManager.resolveCollisionFreeName("movie.mkv", setOf("movie.mkv", "movie (1).mkv")))
    }
}
