// SPDX-License-Identifier: MIT
package de.faserf.desktop.linux

import org.json.JSONArray
import org.json.JSONObject

data class LinuxBluetoothDevice(
    val address: String,
    val name: String,
    val paired: Boolean = false,
    val connected: Boolean = false,
    val trusted: Boolean = false,
)

data class LinuxWifiNetwork(
    val ssid: String,
    val signal: Int,
    val security: String,
    val connected: Boolean,
)

data class LinuxAudioSink(
    val id: String,
    val name: String,
    val isDefault: Boolean,
    val isHdmi: Boolean,
)

data class LinuxDisplayOutput(
    val name: String,
    val enabled: Boolean,
    val mode: String,
    val isHdmi: Boolean,
)

/**
 * Unified Linux TV OS system adapter wrapping BlueZ (`bluetoothctl`), NetworkManager (`nmcli`),
 * PipeWire (`wpctl`), Wayland (`wlr-randr`), and narrowly scoped privileged actions (`cevlon-os-helper`).
 */
class LinuxSystemControl(
    private val runner: LinuxCommandRunner = DefaultLinuxCommandRunner,
    private val helperPath: String = "/usr/local/bin/cevlon-os-helper",
) {
    fun listBluetoothDevices(): List<LinuxBluetoothDevice> {
        val pairedRes = runner.run(listOf("bluetoothctl", "devices", "Paired"), 5)
        val allRes = runner.run(listOf("bluetoothctl", "devices"), 5)
        val connectedRes = runner.run(listOf("bluetoothctl", "devices", "Connected"), 5)
        val paired = parseBtMacs(pairedRes.stdout)
        val connected = parseBtMacs(connectedRes.stdout)
        val devices = LinkedHashMap<String, LinuxBluetoothDevice>()
        for (line in (pairedRes.stdout + "\n" + allRes.stdout).lineSequence()) {
            val m = BT_DEVICE_RE.find(line.trim()) ?: continue
            val mac = m.groupValues[1].uppercase()
            val name = m.groupValues[2].trim().ifEmpty { mac }
            devices[mac] = LinuxBluetoothDevice(
                address = mac,
                name = name,
                paired = mac in paired,
                connected = mac in connected,
                trusted = mac in paired,
            )
        }
        return devices.values.sortedWith(compareByDescending<LinuxBluetoothDevice> { it.connected }.thenByDescending { it.paired }.thenBy { it.name })
    }

    fun startBluetoothPairingBeacon(durationSeconds: Int = 120): Boolean {
        val safeSec = durationSeconds.coerceIn(10, 600)
        val script = "power on\npairable on\ndiscoverable-timeout $safeSec\ndiscoverable on\nscan on\n"
        val res = runner.run(listOf("bluetoothctl", "--timeout", "4", "power", "on"), 8)
        runner.run(listOf("bluetoothctl", "pairable", "on"), 5)
        runner.run(listOf("bluetoothctl", "discoverable-timeout", safeSec.toString()), 5)
        val disc = runner.run(listOf("bluetoothctl", "discoverable", "on"), 5)
        if (res.exitCode != 0 && script.isNotEmpty()) {
            return disc.exitCode == 0
        }
        return disc.exitCode == 0
    }

    fun pairBluetoothDevice(address: String): CommandResult {
        if (!MAC_RE.matches(address.trim())) return CommandResult(2, "", "Invalid MAC address")
        val mac = address.trim().uppercase()
        runner.run(listOf("bluetoothctl", "pair", mac), 20)
        runner.run(listOf("bluetoothctl", "trust", mac), 8)
        return runner.run(listOf("bluetoothctl", "connect", mac), 15)
    }

    fun removeBluetoothDevice(address: String): CommandResult {
        if (!MAC_RE.matches(address.trim())) return CommandResult(2, "", "Invalid MAC address")
        return runner.run(listOf("bluetoothctl", "remove", address.trim().uppercase()), 10)
    }

    fun listWifiNetworks(): List<LinuxWifiNetwork> {
        val res = runner.run(listOf("nmcli", "-t", "-f", "IN-USE,SSID,SIGNAL,SECURITY", "dev", "wifi", "list"), 10)
        if (res.exitCode != 0) return emptyList()
        return res.stdout.lineSequence()
            .mapNotNull { line ->
                val parts = line.split(':')
                if (parts.size < 4 || parts[1].isBlank()) return@mapNotNull null
                LinuxWifiNetwork(
                    ssid = parts[1],
                    signal = parts[2].toIntOrNull() ?: 0,
                    security = parts[3].ifBlank { "Open" },
                    connected = parts[0].trim() == "*",
                )
            }
            .distinctBy { it.ssid }
            .sortedWith(compareByDescending<LinuxWifiNetwork> { it.connected }.thenByDescending { it.signal })
            .toList()
    }

    fun isEthernetConnected(): Boolean {
        val res = runner.run(listOf("nmcli", "-t", "-f", "TYPE,STATE", "dev", "status"), 5)
        return res.exitCode == 0 && res.stdout.lineSequence().any {
            val parts = it.split(':')
            parts.size >= 2 && parts[0] == "ethernet" && parts[1] == "connected"
        }
    }

    fun connectWifi(ssid: String, password: String): CommandResult {
        if (ssid.isBlank()) return CommandResult(2, "", "SSID cannot be blank")
        val cmd = if (password.isBlank()) {
            listOf("nmcli", "dev", "wifi", "connect", ssid)
        } else {
            listOf("nmcli", "dev", "wifi", "connect", ssid, "password", password)
        }
        return runner.run(cmd, 25)
    }

    fun listAudioSinks(): List<LinuxAudioSink> {
        val res = runner.run(listOf("wpctl", "status"), 6)
        if (res.exitCode != 0) return emptyList()
        val sinks = mutableListOf<LinuxAudioSink>()
        var inSinks = false
        for (raw in res.stdout.lineSequence()) {
            val line = raw.trim()
            if (line.contains("Sinks:")) {
                inSinks = true
                continue
            }
            if (inSinks && (line.isEmpty() || line.endsWith(":") || line.startsWith("├") || line.startsWith("└"))) {
                if (line.contains("Sources:") || line.contains("Filters:") || line.contains("Streams:")) {
                    inSinks = false
                }
                continue
            }
            if (!inSinks) continue
            val m = WPCTL_SINK_RE.find(line) ?: continue
            val isDefault = m.groupValues[1].contains('*')
            val id = m.groupValues[2]
            val name = m.groupValues[3].trim()
            sinks += LinuxAudioSink(
                id = id,
                name = name,
                isDefault = isDefault,
                isHdmi = name.contains("HDMI", ignoreCase = true) || name.contains("DisplayPort", ignoreCase = true),
            )
        }
        return sinks
    }

    fun setDefaultAudioSink(sinkId: String): CommandResult =
        runner.run(listOf("wpctl", "set-default", sinkId), 5)

    fun preferHdmiAudioSink(): Boolean {
        val hdmi = listAudioSinks().firstOrNull { it.isHdmi } ?: return false
        if (hdmi.isDefault) return true
        return setDefaultAudioSink(hdmi.id).exitCode == 0
    }

    fun adjustVolumePercent(deltaPercent: Int): CommandResult {
        val sign = if (deltaPercent >= 0) "+" else "-"
        val mag = kotlin.math.abs(deltaPercent).coerceIn(1, 50)
        return runner.run(listOf("wpctl", "set-volume", "-l", "1.0", "@DEFAULT_AUDIO_SINK@", "${mag}%$sign"), 4)
    }

    fun toggleMute(): CommandResult =
        runner.run(listOf("wpctl", "set-mute", "@DEFAULT_AUDIO_SINK@", "toggle"), 4)

    fun listDisplays(): List<LinuxDisplayOutput> {
        val res = runner.run(listOf("wlr-randr"), 5)
        if (res.exitCode != 0) {
            return LinuxPlatform.listDrmConnectors().map { (k, status) ->
                val short = k.substringAfter('-')
                LinuxDisplayOutput(short, status == "connected", status, short.contains("HDMI", ignoreCase = true))
            }
        }
        val outputs = mutableListOf<LinuxDisplayOutput>()
        var currentName = ""
        var enabled = true
        var mode = ""
        fun flush() {
            if (currentName.isNotEmpty()) {
                outputs += LinuxDisplayOutput(currentName, enabled, mode, currentName.contains("HDMI", ignoreCase = true))
            }
        }
        for (line in res.stdout.lineSequence()) {
            if (!line.startsWith(' ') && line.isNotBlank()) {
                flush()
                currentName = line.substringBefore(' ').trim()
                enabled = true
                mode = ""
            } else if (line.trim().startsWith("Enabled:")) {
                enabled = line.contains("yes", ignoreCase = true)
            } else if (line.contains("current", ignoreCase = true) && mode.isEmpty()) {
                mode = line.trim().substringBefore(" px") + "px"
            }
        }
        flush()
        return outputs
    }

    fun enforceHdmiOnly(): CommandResult {
        val outputs = listDisplays()
        val hasActiveHdmi = outputs.any { it.isHdmi }
        if (!hasActiveHdmi) return CommandResult(0, "No HDMI output reported; leaving display state untouched.")
        val args = mutableListOf("wlr-randr")
        outputs.filter { it.name.startsWith("eDP", ignoreCase = true) }.forEach {
            args.addAll(listOf("--output", it.name, "--off"))
        }
        outputs.filter { it.isHdmi }.forEach {
            args.addAll(listOf("--output", it.name, "--on"))
        }
        return runner.run(args, 6)
    }

    fun detectMacOsBootAvailable(): Boolean {
        val res = runner.run(listOf("efibootmgr"), 5)
        return res.exitCode == 0 && LinuxPlatform.hasBootableMacOsEntry(res.stdout)
    }

    fun executeHelper(action: String, args: List<String> = emptyList()): CommandResult =
        runner.run(listOf("sudo", "-n", helperPath, action) + args, 120)

    /** Handles unified Companion `:8765` `/system/action` calls on Linux. */
    fun executeAction(action: String, params: JSONObject = JSONObject()): JSONObject {
        val res = when (action.lowercase()) {
            "sleep", "suspend" -> executeHelper("power-sleep")
            "reboot" -> executeHelper("power-reboot")
            "shutdown", "poweroff" -> executeHelper("power-off")
            "reboot_macos" -> executeHelper("reboot-macos")
            "volume_up" -> adjustVolumePercent(params.optInt("delta", 5))
            "volume_down" -> adjustVolumePercent(-params.optInt("delta", 5))
            "mute", "toggle_mute" -> toggleMute()
            "bt_beacon" -> if (startBluetoothPairingBeacon(params.optInt("seconds", 120))) CommandResult(0, "ok") else CommandResult(1, "", "bt failed")
            "hdmi_only" -> enforceHdmiOnly()
            "prefer_hdmi_audio" -> if (preferHdmiAudioSink()) CommandResult(0, "ok") else CommandResult(1, "", "no hdmi sink")
            "status" -> {
                val obj = JSONObject()
                    .put("ok", true)
                    .put("profile", LinuxPlatform.detectProfile().wire)
                    .put("ethernet", isEthernetConnected())
                    .put("bt_count", listBluetoothDevices().size)
                    .put("macos_boot", detectMacOsBootAvailable())
                    .put("displays", JSONArray(listDisplays().map { JSONObject().put("name", it.name).put("enabled", it.enabled).put("mode", it.mode) }))
                return obj
            }
            else -> return JSONObject().put("ok", false).put("error", "Unsupported Linux action: $action")
        }
        return JSONObject()
            .put("ok", res.exitCode == 0)
            .put("exit_code", res.exitCode)
            .put("stdout", res.stdout.take(1024))
            .put("stderr", res.stderr.take(1024))
    }

    private fun parseBtMacs(stdout: String): Set<String> =
        stdout.lineSequence().mapNotNull { BT_DEVICE_RE.find(it.trim())?.groupValues?.get(1)?.uppercase() }.toSet()

    private companion object {
        val BT_DEVICE_RE = Regex("^Device\\s+([0-9A-Fa-f:]{17})\\s*(.*)$")
        val MAC_RE = Regex("^[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}$")
        val WPCTL_SINK_RE = Regex("^\\│?\\s*(\\*?)\\s*(\\d+)\\.\\s+([^\\[]+)")
    }
}
