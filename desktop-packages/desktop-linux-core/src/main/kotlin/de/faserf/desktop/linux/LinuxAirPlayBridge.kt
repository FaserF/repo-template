// SPDX-License-Identifier: MIT
package de.faserf.desktop.linux

import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Optional managed wrapper for the `uxplay` AirPlay 2 / RAOP receiver on Linux TV OS & HA Add-on.
 *
 * Gracefully degrades when `uxplay` is not installed (`isInstalled() == false`), so images without
 * AirPlay dependencies run identically without errors.
 */
class LinuxAirPlayBridge(
    private val deviceName: String = "Cevlon TV",
    private val videoSink: String = "waylandsink",
    private val audioSink: String = "pipewiresink",
    private val binaryPathOverride: String? = null,
) : Closeable {
    private val running = AtomicBoolean(false)
    @Volatile private var process: Process? = null

    fun resolveBinary(): File? {
        binaryPathOverride?.let { override ->
            val f = File(override)
            if (f.isFile && f.canExecute()) return f
            return null
        }
        val pathEntries = System.getenv("PATH").orEmpty().split(File.pathSeparator)
        for (dir in pathEntries) {
            if (dir.isBlank()) continue
            val candidate = File(dir, "uxplay")
            if (candidate.isFile && candidate.canExecute()) return candidate
        }
        return listOf("/usr/bin/uxplay", "/usr/local/bin/uxplay")
            .map(::File)
            .firstOrNull { it.isFile && it.canExecute() }
    }

    fun isInstalled(): Boolean = resolveBinary() != null

    fun isRunning(): Boolean = running.get() && process?.isAlive == true

    fun buildCommand(binary: File): List<String> = listOf(
        binary.absolutePath,
        "-n", deviceName,
        "-p",
        "-vs", videoSink,
        "-as", audioSink,
    )

    fun start(): Result<Boolean> {
        if (isRunning()) return Result.success(true)
        val binary = resolveBinary() ?: return Result.success(false)
        return runCatching {
            val pb = ProcessBuilder(buildCommand(binary))
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            process = pb.start()
            running.set(true)
            true
        }
    }

    fun stop() {
        running.set(false)
        val proc = process
        process = null
        if (proc != null && proc.isAlive) {
            proc.destroy()
            runCatching {
                if (!proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) proc.destroyForcibly()
            }
        }
    }

    override fun close() = stop()
}
