// SPDX-License-Identifier: MIT
package de.faserf.desktop.linux

import java.nio.file.Files
import java.nio.file.Path

/** Detected Linux hardware profile focused strictly on supported target families. */
enum class LinuxHardwareProfile(val wire: String) {
    IMAC_12("imac12_2"),
    INTEL_NVIDIA_HYBRID("intel_nvidia_hdmi"),
    INTEL_GENERIC("intel_generic"),
    GENERIC("generic"),
}

/** Injectable command runner for testable BlueZ/nmcli/wpctl/wlr-randr/helper adapters. */
data class CommandResult(val exitCode: Int, val stdout: String, val stderr: String = "")

fun interface LinuxCommandRunner {
    fun run(command: List<String>, timeoutSeconds: Long): CommandResult
}

object DefaultLinuxCommandRunner : LinuxCommandRunner {
    override fun run(command: List<String>, timeoutSeconds: Long): CommandResult = try {
        val process = ProcessBuilder(command).redirectErrorStream(false).start()
        val stdout = process.inputStream.bufferedReader(Charsets.UTF_8).readText()
        val stderr = process.errorStream.bufferedReader(Charsets.UTF_8).readText()
        val finished = process.waitFor(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            CommandResult(124, stdout, "Command timed out after ${timeoutSeconds}s")
        } else {
            CommandResult(process.exitValue(), stdout, stderr)
        }
    } catch (ex: java.io.IOException) {
        CommandResult(127, "", ex.message ?: "IOException executing ${command.firstOrNull()}")
    }
}

/** Lightweight Linux OS, DMI, and DRM capability detection (zero bloat, zero external deps). */
object LinuxPlatform {
    fun isLinux(osName: String = System.getProperty("os.name").orEmpty()): Boolean =
        osName.startsWith("Linux", ignoreCase = true)

    fun readDmiProductName(dmiRoot: Path = Path.of("/sys/class/dmi/id")): String {
        val file = dmiRoot.resolve("product_name")
        return if (Files.isRegularFile(file)) runCatching { Files.readString(file, Charsets.UTF_8).trim() }.getOrDefault("") else ""
    }

    fun isImac12(productName: String = readDmiProductName()): Boolean =
        productName.equals("iMac12,2", ignoreCase = true) || productName.startsWith("iMac12,", ignoreCase = true)

    fun detectProfile(
        productName: String = readDmiProductName(),
        drmRoot: Path = Path.of("/sys/class/drm"),
    ): LinuxHardwareProfile {
        if (isImac12(productName)) return LinuxHardwareProfile.IMAC_12
        val drivers = readDrmDrivers(drmRoot)
        return when {
            "i915" in drivers && "nvidia" in drivers -> LinuxHardwareProfile.INTEL_NVIDIA_HYBRID
            "i915" in drivers -> LinuxHardwareProfile.INTEL_GENERIC
            else -> LinuxHardwareProfile.GENERIC
        }
    }

    fun shouldUseOpenGlFallback(
        profile: LinuxHardwareProfile = detectProfile(),
        env: Map<String, String> = System.getenv(),
    ): Boolean {
        val forced = env["SKIKO_RENDER_API"]?.trim()?.uppercase()
        if (forced == "OPENGL" || forced == "SOFTWARE") return true
        return profile == LinuxHardwareProfile.IMAC_12
    }

    fun listDrmConnectors(drmRoot: Path = Path.of("/sys/class/drm")): Map<String, String> {
        if (!Files.isDirectory(drmRoot)) return emptyMap()
        return runCatching {
            Files.list(drmRoot).use { stream ->
                stream
                    .map { it.fileName.toString() }
                    .filter { it.matches(Regex("card\\d+-.+")) }
                    .sorted()
                    .toList()
                    .associateWith { name ->
                        val statusFile = drmRoot.resolve(name).resolve("status")
                        if (Files.isRegularFile(statusFile)) Files.readString(statusFile, Charsets.UTF_8).trim() else "unknown"
                    }
            }
        }.getOrDefault(emptyMap())
    }

    fun hasConnectedHdmi(drmRoot: Path = Path.of("/sys/class/drm")): Boolean =
        listDrmConnectors(drmRoot).any { (name, status) ->
            name.contains("HDMI", ignoreCase = true) && status.equals("connected", ignoreCase = true)
        }

    fun readDrmDrivers(drmRoot: Path = Path.of("/sys/class/drm")): Set<String> {
        if (!Files.isDirectory(drmRoot)) return emptySet()
        return runCatching {
            Files.list(drmRoot).use { stream ->
                stream
                    .map { it.fileName.toString() }
                    .filter { it.matches(Regex("card\\d+")) }
                    .mapNotNull { card ->
                        val uevent = drmRoot.resolve(card).resolve("device").resolve("uevent")
                        if (!Files.isRegularFile(uevent)) return@mapNotNull null
                        Files.readAllLines(uevent, Charsets.UTF_8)
                            .firstOrNull { it.startsWith("DRIVER=") }
                            ?.substringAfter('=')
                            ?.trim()
                    }
                    .toSet()
            }
        }.getOrDefault(emptySet())
    }

    fun mpvOptionsFor(profile: LinuxHardwareProfile = detectProfile()): Map<String, String> = when (profile) {
        LinuxHardwareProfile.IMAC_12 -> mapOf(
            "vo" to "gpu",
            "gpu-api" to "opengl",
            "hwdec" to "no",
            "ao" to "pipewire,pulse,alsa",
            "profile" to "fast",
        )
        LinuxHardwareProfile.INTEL_NVIDIA_HYBRID, LinuxHardwareProfile.INTEL_GENERIC -> mapOf(
            "vo" to "gpu",
            "hwdec" to "auto-safe",
            "ao" to "pipewire,pulse,alsa",
        )
        LinuxHardwareProfile.GENERIC -> mapOf(
            "vo" to "gpu",
            "hwdec" to "auto-safe",
            "ao" to "pipewire,pulse,alsa",
        )
    }

    fun hasBootableMacOsEntry(efibootOutput: String): Boolean =
        efibootOutput.contains("OpenCore", ignoreCase = true) ||
            efibootOutput.contains("Mac OS", ignoreCase = true) ||
            efibootOutput.contains("macOS", ignoreCase = true)
}
