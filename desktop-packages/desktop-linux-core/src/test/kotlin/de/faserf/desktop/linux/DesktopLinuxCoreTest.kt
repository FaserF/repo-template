// SPDX-License-Identifier: MIT
package de.faserf.desktop.linux

import de.faserf.tvshell.TvRemoteAction
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopLinuxCoreTest {
    @Test
    fun `secret store round-trips encrypted bytes`() {
        val tmp = Files.createTempDirectory("shl-linux-secret")
        try {
            val store = LinuxSecretStore(tmp)
            val payload = "super-secret-plugin-token".toByteArray(Charsets.UTF_8)
            store.put("plugin:test:api_key", payload)
            assertEquals("super-secret-plugin-token", store.get("plugin:test:api_key")?.toString(Charsets.UTF_8))
            val rawFile = Files.readString(tmp.resolve("vault.enc.json"))
            assertFalse("plaintext leaked", rawFile.contains("super-secret-plugin-token"))
            store.delete("plugin:test:api_key")
            assertNull(store.get("plugin:test:api_key"))
        } finally {
            tmp.toFile().deleteRecursively()
        }
    }

    @Test
    fun `platform detects iMac12,2 and enables opengl fallback`() {
        assertTrue(LinuxPlatform.isImac12("iMac12,2"))
        val profile = LinuxPlatform.detectProfile(productName = "iMac12,2")
        assertEquals(LinuxHardwareProfile.IMAC_12, profile)
        assertTrue(LinuxPlatform.shouldUseOpenGlFallback(profile, emptyMap()))
        assertEquals("opengl", LinuxPlatform.mpvOptionsFor(profile)["gpu-api"])
        assertTrue(LinuxPlatform.hasBootableMacOsEntry("Boot0001* OpenCore\nBoot0002* Debian"))
    }

    @Test
    fun `system control parses bluetooth, wifi, pipewire, and wlr-randr outputs`() {
        val runner = LinuxCommandRunner { cmd, _ ->
            when {
                cmd.take(3) == listOf("bluetoothctl", "devices", "Paired") ->
                    CommandResult(0, "Device AA:BB:CC:DD:EE:01 Xbox Wireless Controller\n")
                cmd.take(3) == listOf("bluetoothctl", "devices", "Connected") ->
                    CommandResult(0, "Device AA:BB:CC:DD:EE:01 Xbox Wireless Controller\n")
                cmd.take(2) == listOf("bluetoothctl", "devices") ->
                    CommandResult(0, "Device AA:BB:CC:DD:EE:01 Xbox Wireless Controller\nDevice 11:22:33:44:55:66 BT Keyboard\n")
                cmd.firstOrNull() == "wpctl" ->
                    CommandResult(
                        0,
                        """
                        Audio
                         ├─ Sinks:
                         │  * 42. Built-in Audio Analog Stereo [vol: 0.70]
                         │    55. HDMI / DisplayPort 1 Output [vol: 1.00]
                         └─ Sources:
                        """.trimIndent(),
                    )
                cmd.firstOrNull() == "wlr-randr" ->
                    CommandResult(
                        0,
                        """
                        eDP-1 "Dell Panel"
                          Enabled: no
                        HDMI-A-1 "Living Room TV"
                          Enabled: yes
                          1920x1080 px, 60.000000 Hz (preferred, current)
                        """.trimIndent(),
                    )
                cmd.take(3) == listOf("nmcli", "-t", "-f") ->
                    CommandResult(0, "*:HomeNet:88:WPA2\n:GuestNet:45:Open\n")
                else -> CommandResult(0, "")
            }
        }
        val ctl = LinuxSystemControl(runner)
        val bt = ctl.listBluetoothDevices()
        assertEquals(2, bt.size)
        assertTrue(bt.first().connected)
        val sinks = ctl.listAudioSinks()
        assertEquals(2, sinks.size)
        assertTrue(sinks.last().isHdmi)
        val displays = ctl.listDisplays()
        assertEquals(2, displays.size)
        assertFalse(displays.first().enabled)
        assertTrue(displays.last().isHdmi)
        assertEquals("HomeNet", ctl.listWifiNetworks().first().ssid)
        assertEquals(2, ctl.pairBluetoothDevice("not-a-mac").exitCode)
    }

    @Test
    fun `gamepad, cec, ota, and app catalog helpers parse cleanly`() {
        val actions = mutableListOf<TvRemoteAction>()
        val pad = LinuxGamepadInput(onAction = actions::add)
        assertEquals(TvRemoteAction.HOME, pad.mapButton(8))
        assertEquals(TvRemoteAction.DPAD_RIGHT, pad.mapAxis(6, 30000))
        val cec = LinuxCecBridge(onAction = actions::add)
        assertEquals(TvRemoteAction.SELECT, cec.parseKeyLine("TRAFFIC: key pressed: select (0)"))
        assertEquals(TvRemoteAction.BACK, cec.parseKeyLine("Event: ui command: exit (0x0d)"))
        var woke = 0
        var standby = 0
        val cecPower = LinuxCecBridge(onAction = actions::add, onTvWake = { woke++ }, onTvStandby = { standby++ })
        cecPower.parseEventLine("TRAFFIC: received Standby (opcode: 0x36)")
        cecPower.parseEventLine("TRAFFIC: Active Source (0x82)")
        cecPower.parseEventLine("TRAFFIC: key pressed: up (0)")
        assertEquals(1, standby)
        assertEquals(2, woke)

        val cmds = mutableListOf<List<String>>()
        var now = 1_000_000L
        var activeClaims = 0
        val pm = LinuxPowerManager(
            idleSleepMinutes = 5,
            allowSystemSuspend = false,
            isPlaybackActive = { false },
            runCmd = { c -> cmds += c; true },
            listHdmiOutputs = { listOf("HDMI-A-2") },
            onClaimActiveSource = { activeClaims++ },
            clockMs = { now },
        )
        assertFalse(pm.evaluateIdle(now + 60_000L))
        assertTrue(pm.evaluateIdle(now + 300_001L))
        assertEquals(LinuxPowerMode.IDLE_BLANKED, pm.mode.value)
        assertTrue(pm.isIdlePaused.value)
        assertEquals(listOf("wlr-randr", "--output", "HDMI-A-2", "--off"), cmds.first())
        assertFalse(cmds.any { it.contains("systemctl") })
        pm.wake("cec")
        assertEquals(LinuxPowerMode.ACTIVE, pm.mode.value)
        assertFalse(pm.isIdlePaused.value)
        assertEquals(listOf("wlr-randr", "--output", "HDMI-A-2", "--on"), cmds.last())
        assertEquals(1, activeClaims)

        val ota = LinuxOtaUpdater().parseAptUpgradable(
            "Listing... Done\ncevlon-launcher/stable 0.9.1 amd64 [upgradable from: 0.9.0]\nopenssl/stable 3.5.1 amd64\n",
            "cevlon-launcher",
        )
        assertTrue(ota.launcherUpdateAvailable)
        assertEquals(2, ota.osUpdatesCount)
        assertNotNull(LinuxWebKioskLauncher().buildCommand("/usr/bin/chromium", "https://example.com").find { it == "--kiosk" })
    }
}
