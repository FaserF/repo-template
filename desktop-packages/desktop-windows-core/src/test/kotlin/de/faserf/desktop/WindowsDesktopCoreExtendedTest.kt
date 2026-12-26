// SPDX-License-Identifier: MIT
package de.faserf.desktop

import de.faserf.desktop.windows.FileAssociationSpec
import de.faserf.desktop.windows.HotkeyRegistrationStatus
import de.faserf.desktop.windows.JumpListTask
import de.faserf.desktop.windows.ProtocolSchemeSpec
import de.faserf.desktop.windows.TaskbarProgressState
import de.faserf.desktop.windows.TaskbarThumbButton
import de.faserf.desktop.windows.WindowsClipboardListener
import de.faserf.desktop.windows.WindowsFileAndProtocolRegistrar
import de.faserf.desktop.windows.WindowsGlobalHotkeys
import de.faserf.desktop.windows.WindowsLifecycleBridge
import de.faserf.desktop.windows.WindowsPermissionsInspector
import de.faserf.desktop.windows.WindowsSessionEvent
import de.faserf.desktop.windows.WindowsSingleInstanceIpc
import de.faserf.desktop.windows.WindowsTaskbarBridge
import de.faserf.desktop.windows.WindowsToastBridge
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class WindowsDesktopCoreExtendedTest {
    @Test
    fun parsesAndValidatesGlobalHotkeys() {
        val spec = WindowsGlobalHotkeys.parseHotkeyCombo("alt + ctrl + space")
        assertNotNull(spec)
        assertEquals("CTRL+ALT+SPACE", spec!!.normalizedCombo)
        assertEquals(WindowsGlobalHotkeys.MOD_CONTROL or WindowsGlobalHotkeys.MOD_ALT, spec.modifiers)
        assertEquals(0x20, spec.virtualKey)
        assertNull(WindowsGlobalHotkeys.parseHotkeyCombo("SPACE"))
        assertNull(WindowsGlobalHotkeys.parseHotkeyCombo("CTRL+UNKNOWNKEY"))
    }

    @Test
    fun detectsHotkeyConflictsAndDispatches() {
        val hotkeys = WindowsGlobalHotkeys(isWindowsOverride = false)
        var fired = 0
        assertEquals(HotkeyRegistrationStatus.UNSUPPORTED_OS, hotkeys.register("hermes", "CTRL+ALT+H") { fired++ })
        assertEquals(HotkeyRegistrationStatus.CONFLICT, hotkeys.register("dup", "ALT+CTRL+H") {})
        assertTrue(hotkeys.dispatchForTest("hermes"))
        assertEquals(1, fired)
        assertEquals(HotkeyRegistrationStatus.UNSUPPORTED_OS, hotkeys.rebind("hermes", "CTRL+ALT+J"))
        assertEquals("CTRL+ALT+J", hotkeys.listBindings().single().combo)
        hotkeys.close()
    }

    @Test
    fun wakeLockReferenceCountsAndDispatchesSessionEvents() {
        val lastFlags = AtomicInteger(0)
        val events = mutableListOf<WindowsSessionEvent>()
        val bridge = WindowsLifecycleBridge(isWindowsOverride = false) { lastFlags.set(it) }
        bridge.addSessionListener { events.add(it) }

        assertEquals(1, bridge.acquireWakeLock("download", keepDisplayOn = false))
        assertTrue((lastFlags.get() and WindowsLifecycleBridge.ES_SYSTEM_REQUIRED) != 0)
        assertEquals(2, bridge.acquireWakeLock("cinema", keepDisplayOn = true))
        assertTrue((lastFlags.get() and WindowsLifecycleBridge.ES_DISPLAY_REQUIRED) != 0)
        assertEquals(1, bridge.releaseWakeLock("cinema"))
        assertEquals(0, lastFlags.get() and WindowsLifecycleBridge.ES_DISPLAY_REQUIRED)
        assertEquals(0, bridge.releaseWakeLock("download"))
        assertEquals(WindowsLifecycleBridge.ES_CONTINUOUS, lastFlags.get())

        bridge.onSessionChangeCode(WindowsLifecycleBridge.WTS_SESSION_LOCK)
        assertTrue(bridge.sessionLocked.value)
        bridge.onSessionChangeCode(WindowsLifecycleBridge.WTS_SESSION_UNLOCK)
        assertFalse(bridge.sessionLocked.value)
        assertEquals(listOf(WindowsSessionEvent.LOCK, WindowsSessionEvent.UNLOCK), events)
    }

    @Test
    fun clipboardListenerDedupsAndSuppressesSelfWrites() {
        val seq = AtomicInteger(10)
        val seen = mutableListOf<Int>()
        val watcher = WindowsClipboardListener(
            onClipboardChanged = { seen.add(it) },
            isWindowsOverride = false,
            sequenceSupplierForTest = { seq.get() },
        )
        assertFalse(watcher.checkOnce()) // initializes baseline
        seq.set(11)
        assertTrue(watcher.checkOnce())
        assertEquals(listOf(11), seen)
        assertFalse(watcher.checkOnce())
        watcher.markSelfWrite(2000L)
        seq.set(12)
        assertFalse(watcher.checkOnce())
        assertEquals(listOf(11), seen)
    }

    @Test
    fun singleInstanceIpcForwardsArgsToPrimary() {
        val tempDir = Files.createTempDirectory("faserf-ipc-test")
        val received = AtomicReference<List<String>>(emptyList())
        val latch = CountDownLatch(1)
        val primary = WindowsSingleInstanceIpc(tempDir, "unit-app") { args ->
            received.set(args)
            latch.countDown()
        }
        val secondary = WindowsSingleInstanceIpc(tempDir, "unit-app")
        try {
            assertTrue(primary.acquireOrForward(emptyList()))
            assertFalse(secondary.acquireOrForward(listOf("smarthome-launcher://hermes?q=hi")))
            assertTrue(latch.await(3, TimeUnit.SECONDS))
            assertEquals(listOf("smarthome-launcher://hermes?q=hi"), received.get())
        } finally {
            secondary.close()
            primary.close()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun buildsProtocolAndFileAssociationPlans() {
        val proto = WindowsFileAndProtocolRegistrar.planProtocolEntries(
            ProtocolSchemeSpec("smarthome-launcher://", "Smart Home Launcher", "C:\\App\\Launcher.exe"),
        )
        assertEquals(4, proto.size)
        assertEquals("Software\\Classes\\smarthome-launcher", proto.first().key)

        val assoc = WindowsFileAndProtocolRegistrar.planFileAssociationEntries(
            FileAssociationSpec("m3u8", "SmartHomeLauncher.M3U8", "Playlist", "C:\\App\\Launcher.exe"),
        )
        assertEquals(4, assoc.size)
        assertEquals("Software\\Classes\\.m3u8\\OpenWithProgids", assoc.last().key)
    }

    @Test
    fun buildsTaskbarJumpListAndProgressToastTransport() {
        WindowsTaskbarBridge.setProgressState(0L, TaskbarProgressState.NORMAL)
        WindowsTaskbarBridge.setProgressValue(0L, 42L, 100L)
        WindowsTaskbarBridge.setThumbnailButtons(0L, listOf(TaskbarThumbButton(1, "Play")))
        val json = WindowsTaskbarBridge.buildJumpListJson(
            "FaserF.SmartHomeLauncher",
            "C:\\App\\Launcher.exe",
            listOf(JumpListTask("Media Hub", "smarthome-launcher://media")),
        )
        assertTrue(json.contains("Media Hub"))
        assertTrue(json.contains("smarthome-launcher://media"))

        var updated = false
        val replyRef = AtomicReference("")
        WindowsToastBridge.setTransport(object : WindowsToastBridge.WinRtToastTransport {
            override fun sendToastXml(toastXml: String, appUserModelId: String, tag: String, group: String, suppressPopup: Boolean, expirationSeconds: Int?) = true
            override fun updateProgress(tag: String, group: String, progress: Double, statusText: String, valueText: String): Boolean {
                updated = progress == 0.5 && statusText == "Downloading"
                return true
            }
            override fun removeToast(tag: String, group: String, appUserModelId: String) = true
        })
        try {
            assertTrue(WindowsToastBridge.updateProgressToast("dl-1", "dl", 0.5, "Downloading"))
            assertTrue(updated)
            WindowsToastBridge.registerReplyCallback("msg-42") { action, reply -> replyRef.set("$action:$reply") }
            assertTrue(WindowsToastBridge.dispatchActionWithReply("msg-42", "reply", "On my way"))
            assertEquals("reply:On my way", replyRef.get())
        } finally {
            WindowsToastBridge.setTransport(null)
        }
    }

    @Test
    fun permissionsInspectorSupportsAsyncInspectionAndCacheInvalidation() = runTest {
        val inspector = WindowsPermissionsInspector(
            appName = "DemoApp",
            exeName = "DemoApp.exe",
            firewallCacheTtlMs = 5_000L,
        )
        val snapshot = inspector.inspectAsync(forceRefreshFirewall = true)
        assertTrue(snapshot.totalCount >= 4)
        assertFalse(inspector.areFirewallRulesInstalledAsync())
        inspector.invalidateFirewallCache()
    }
}
