// SPDX-License-Identifier: MIT
package de.faserf.desktop.linux

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference

/**
 * Hybrid Chromium Wayland Kiosk launcher for streaming & web PWAs inside TV OS mode.
 * Exposes clean [closeActive] so `Home`/Companion remote cleanly returns focus to the TV Shell.
 */
class LinuxWebKioskLauncher(
    private val preferredBinary: String? = null,
    private val profileDir: Path = Path.of(System.getProperty("user.home"), ".local", "share", "cevlon-kiosk-browser"),
) {
    private val activeProcess = AtomicReference<Process?>(null)

    fun isRunning(): Boolean = activeProcess.get()?.isAlive == true

    fun findBrowserBinary(): String? {
        val candidates = buildList {
            preferredBinary?.takeIf { it.isNotBlank() }?.let(::add)
            addAll(listOf("/usr/bin/chromium", "/usr/bin/chromium-browser", "/usr/bin/google-chrome", "/usr/bin/google-chrome-stable"))
        }
        return candidates.firstOrNull { Files.isExecutable(Path.of(it)) }
    }

    fun hasWidevineCdm(): Boolean = listOf(
        "/usr/lib/chromium/libwidevinecdm.so",
        "/usr/lib/x86_64-linux-gnu/chromium/libwidevinecdm.so",
        "/opt/google/chrome/WidevineCdm/_platform_specific/linux_x64/libwidevinecdm.so",
    ).any { Files.isRegularFile(Path.of(it)) }

    fun buildCommand(binary: String, url: String, kiosk: Boolean = true, zoomFactor: Double = 1.25): List<String> = buildList {
        add(binary)
        add("--app=$url")
        if (kiosk) add("--kiosk")
        add("--ozone-platform=wayland")
        add("--enable-features=UseOzonePlatform,WebUIDarkMode")
        add("--force-dark-mode")
        add("--force-device-scale-factor=$zoomFactor")
        add("--no-first-run")
        add("--no-default-browser-check")
        add("--disable-infobars")
        add("--disable-session-crashed-bubble")
        add("--user-data-dir=${profileDir.toAbsolutePath()}")
        if (LinuxPlatform.shouldUseOpenGlFallback()) {
            add("--use-gl=angle")
            add("--use-angle=gl")
        }
    }

    fun launch(url: String, kiosk: Boolean = true, onExit: () -> Unit = {}): Result<Unit> = runCatching {
        val cleanUrl = url.trim()
        require(cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://")) {
            "Only http:// and https:// URLs are allowed in TV kiosk browser."
        }
        val binary = findBrowserBinary() ?: error("No Chromium/Chrome binary found on Linux host.")
        closeActive()
        Files.createDirectories(profileDir)
        val cmd = buildCommand(binary, cleanUrl, kiosk = kiosk)
        val proc = ProcessBuilder(cmd).inheritIO().start()
        activeProcess.set(proc)
        Thread({
            runCatching { proc.waitFor() }
            activeProcess.compareAndSet(proc, null)
            onExit()
        }, "shl-web-kiosk-wait").apply { isDaemon = true }.start()
    }

    fun closeActive() {
        val proc = activeProcess.getAndSet(null) ?: return
        runCatching {
            proc.destroy()
            if (!proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
                proc.destroyForcibly()
            }
        }
    }
}
