// SPDX-License-Identifier: MIT
package de.faserf.desktop.linux

import de.faserf.tvshell.TvRemoteAction
import java.io.Closeable
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-JVM Linux joystick (`/dev/input/js*`) reader mapping Bluetooth/USB controllers
 * (Xbox, PlayStation, 8BitDo, Shield/FireTV remotes) to canonical [TvRemoteAction] events.
 */
class LinuxGamepadInput(
    private val onAction: (TvRemoteAction) -> Unit,
    private val inputDir: Path = Path.of("/dev/input"),
) : Closeable {
    private val running = AtomicBoolean(false)
    private val threads = mutableListOf<Thread>()
    @Volatile private var lastHatX = 0
    @Volatile private var lastHatY = 0

    fun start() {
        if (!running.compareAndSet(false, true)) return
        if (!Files.isDirectory(inputDir)) return
        val jsDevices = runCatching {
            Files.list(inputDir).use { stream ->
                stream.filter { it.fileName.toString().startsWith("js") && Files.isReadable(it) }.toList()
            }
        }.getOrDefault(emptyList())
        for (dev in jsDevices) {
            val t = Thread({ readJsDevice(dev) }, "shl-js-${dev.fileName}").apply { isDaemon = true }
            threads += t
            t.start()
        }
    }

    private fun readJsDevice(device: Path) {
        val buf = ByteArray(8)
        runCatching {
            Files.newInputStream(device).use { stream ->
                while (running.get()) {
                    val read = readFully(stream, buf)
                    if (read < 8) break
                    val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
                    bb.int // timestamp ms
                    val value = bb.short.toInt()
                    val type = bb.get().toInt() and 0x7F
                    val number = bb.get().toInt() and 0xFF
                    when (type) {
                        JS_EVENT_BUTTON -> if (value == 1) mapButton(number)?.let(onAction)
                        JS_EVENT_AXIS -> mapAxis(number, value)?.let(onAction)
                    }
                }
            }
        }
    }

    internal fun mapButton(button: Int): TvRemoteAction? = when (button) {
        0 -> TvRemoteAction.SELECT // A / Cross
        1 -> TvRemoteAction.BACK // B / Circle
        3 -> TvRemoteAction.PLAY_PAUSE // Y / Triangle
        6 -> TvRemoteAction.BACK // Back / Select
        7 -> TvRemoteAction.MENU // Start / Options
        8 -> TvRemoteAction.HOME // Guide / Xbox / PS
        else -> null
    }

    internal fun mapAxis(axis: Int, value: Int): TvRemoteAction? {
        val dir = when {
            value < -AXIS_THRESHOLD -> -1
            value > AXIS_THRESHOLD -> 1
            else -> 0
        }
        return when (axis) {
            0, 6 -> {
                if (dir == lastHatX) return null
                lastHatX = dir
                when (dir) {
                    -1 -> TvRemoteAction.DPAD_LEFT
                    1 -> TvRemoteAction.DPAD_RIGHT
                    else -> null
                }
            }
            1, 7 -> {
                if (dir == lastHatY) return null
                lastHatY = dir
                when (dir) {
                    -1 -> TvRemoteAction.DPAD_UP
                    1 -> TvRemoteAction.DPAD_DOWN
                    else -> null
                }
            }
            else -> null
        }
    }

    private fun readFully(stream: InputStream, dst: ByteArray): Int {
        var offset = 0
        while (offset < dst.size) {
            val n = stream.read(dst, offset, dst.size - offset)
            if (n < 0) return if (offset == 0) -1 else offset
            offset += n
        }
        return offset
    }

    override fun close() {
        running.set(false)
        threads.forEach { it.interrupt() }
        threads.clear()
    }

    private companion object {
        const val JS_EVENT_BUTTON = 0x01
        const val JS_EVENT_AXIS = 0x02
        const val AXIS_THRESHOLD = 18000
    }
}

/**
 * Dual-layer HDMI-CEC bridge supporting native `/dev/cec*` (`cec-ctl --monitor`) and
 * USB-CEC adapters (`/dev/ttyACM*`, `cec-client` / libcec). No-ops cleanly when absent
 * so Home Assistant / Android TV / Smartphone `:8765` software remote bridges take over.
 */
class LinuxCecBridge(
    private val onAction: (TvRemoteAction) -> Unit,
    private val onTvWake: () -> Unit = {},
    private val onTvStandby: () -> Unit = {},
    private val devRoot: Path = Path.of("/dev"),
) : Closeable {
    private val running = AtomicBoolean(false)
    @Volatile private var process: Process? = null
    @Volatile private var nativeCecDevice: Path? = null

    fun detectBackend(): String {
        val native = findDevice("cec")
        if (native != null) {
            nativeCecDevice = native
            return "native:${native.fileName}"
        }
        if (findDevice("ttyACM") != null && commandExists("cec-client")) {
            return "usb-cec"
        }
        return "none"
    }

    fun isAvailable(): Boolean = detectBackend() != "none"

    private fun findDevice(prefix: String): Path? = runCatching {
        Files.list(devRoot).use { stream ->
            stream.filter { it.fileName.toString().startsWith(prefix) }.findFirst().orElse(null)
        }
    }.getOrNull()

    private fun commandExists(cmd: String): Boolean = runCatching {
        ProcessBuilder("sh", "-c", "command -v $cmd >/dev/null 2>&1").start().waitFor() == 0
    }.getOrDefault(false)

    fun start(): Boolean {
        val backend = detectBackend()
        if (backend == "none" || !running.compareAndSet(false, true)) return false
        val cmd = if (backend.startsWith("native:") && commandExists("cec-ctl")) {
            listOf("cec-ctl", "-d", nativeCecDevice.toString(), "--monitor")
        } else {
            listOf("cec-client", "-t", "p", "-d", "1")
        }
        val proc = runCatching {
            ProcessBuilder(cmd).redirectErrorStream(true).start()
        }.getOrNull() ?: run {
            running.set(false)
            return false
        }
        process = proc
        Thread({
            runCatching {
                proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        if (!running.get()) break
                        parseEventLine(line)
                    }
                }
            }
        }, "shl-cec-bridge").apply { isDaemon = true }.start()
        return true
    }

    fun claimActiveSource(): Boolean {
        val backend = detectBackend()
        if (backend == "none") return false
        return runCatching {
            if (backend.startsWith("native:") && commandExists("cec-ctl")) {
                val dev = nativeCecDevice.toString()
                ProcessBuilder("cec-ctl", "-d", dev, "--to", "0", "--image-view-on").start().waitFor()
                ProcessBuilder("cec-ctl", "-d", dev, "--active-source", "phys-addr=1.0.0.0").start().waitFor() == 0
            } else {
                val p = ProcessBuilder("sh", "-c", "printf 'on 0\\nas\\n' | cec-client -s -d 1").start()
                p.waitFor() == 0
            }
        }.getOrDefault(false)
    }

    internal fun parseEventLine(line: String): TvRemoteAction? {
        val low = line.lowercase()
        if (low.contains("standby") && (low.contains("received") || low.contains("opcode: 0x36") || low.contains("cec_msg_standby"))) {
            onTvStandby()
            return null
        }
        if (low.contains("active source") || low.contains("image view on") || low.contains("cec_msg_active_source")) {
            onTvWake()
        }
        val action = parseKeyLine(line)
        if (action != null) {
            onTvWake()
            onAction(action)
        }
        return action
    }

    internal fun parseKeyLine(line: String): TvRemoteAction? {
        val keyPart = when {
            line.contains("key pressed:", ignoreCase = true) ->
                line.substringAfter("key pressed:", "").substringBefore('(').trim().lowercase()
            line.contains("ui command:", ignoreCase = true) ->
                line.substringAfter("ui command:", "").substringBefore('(').trim().lowercase()
            else -> return null
        }
        return when (keyPart) {
            "up" -> TvRemoteAction.DPAD_UP
            "down" -> TvRemoteAction.DPAD_DOWN
            "left" -> TvRemoteAction.DPAD_LEFT
            "right" -> TvRemoteAction.DPAD_RIGHT
            "select", "enter" -> TvRemoteAction.SELECT
            "exit", "return", "back" -> TvRemoteAction.BACK
            "root menu", "home" -> TvRemoteAction.HOME
            "setup menu", "options" -> TvRemoteAction.MENU
            "play", "pause", "play-pause" -> TvRemoteAction.PLAY_PAUSE
            "stop" -> TvRemoteAction.STOP
            "fast forward", "fast-forward" -> TvRemoteAction.SEEK_FORWARD
            "rewind" -> TvRemoteAction.SEEK_BACKWARD
            "volume up", "volume-up" -> TvRemoteAction.VOL_UP
            "volume down", "volume-down" -> TvRemoteAction.VOL_DOWN
            "mute" -> TvRemoteAction.MUTE
            else -> null
        }
    }

    override fun close() {
        running.set(false)
        process?.destroy()
        process = null
    }
}
