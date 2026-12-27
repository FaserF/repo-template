// SPDX-License-Identifier: MIT
package de.faserf.desktop.linux

import java.nio.file.Files
import java.nio.file.Path

enum class LinuxAppSource(val wire: String, val label: String) {
    INSTALLED("installed", "Installed"),
    FLATPAK("flatpak", "Flathub"),
    APT("apt", "APT"),
}

data class LinuxCatalogApp(
    val id: String,
    val name: String,
    val summary: String,
    val source: LinuxAppSource,
    val execCommand: String = "",
    val installed: Boolean = false,
)

/**
 * Unified Linux App Store backend supporting:
 * 1. Installed `.desktop` applications (system + user + Flatpak exports)
 * 2. Full Flathub Flatpak catalog (search/install/remove)
 * 3. Full Debian APT catalog (search/install/remove)
 *
 * Privileged install/remove actions always route through the allow-listed `cevlon-os-helper`.
 */
class LinuxAppCatalog(
    private val systemControl: LinuxSystemControl = LinuxSystemControl(),
    private val runner: LinuxCommandRunner = DefaultLinuxCommandRunner,
    private val desktopDirs: List<Path> = listOf(
        Path.of("/usr/share/applications"),
        Path.of("/var/lib/flatpak/exports/share/applications"),
        Path.of(System.getProperty("user.home"), ".local", "share", "applications"),
        Path.of(System.getProperty("user.home"), ".local", "share", "flatpak", "exports", "share", "applications"),
    ),
) {
    fun listInstalledApps(): List<LinuxCatalogApp> {
        val seen = LinkedHashMap<String, LinuxCatalogApp>()
        for (dir in desktopDirs) {
            if (!Files.isDirectory(dir)) continue
            runCatching {
                Files.list(dir).use { stream ->
                    stream.filter { it.fileName.toString().endsWith(".desktop") }.forEach { file ->
                        val parsed = parseDesktopFile(file) ?: return@forEach
                        seen.putIfAbsent(parsed.id, parsed)
                    }
                }
            }
        }
        return seen.values.sortedBy { it.name.lowercase() }
    }

    fun searchFlatpak(query: String, limit: Int = 24): List<LinuxCatalogApp> {
        val q = query.trim()
        if (q.isEmpty()) return curatedTvFlatpaks()
        val res = runner.run(
            listOf("flatpak", "search", "--columns=application,name,description", q),
            12,
        )
        if (res.exitCode != 0) return emptyList()
        return res.stdout.lineSequence()
            .mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size < 2 || parts[0].isBlank()) return@mapNotNull null
                LinuxCatalogApp(
                    id = parts[0].trim(),
                    name = parts[1].trim(),
                    summary = parts.getOrNull(2).orEmpty().trim(),
                    source = LinuxAppSource.FLATPAK,
                    execCommand = "flatpak run ${parts[0].trim()}",
                )
            }
            .take(limit)
            .toList()
    }

    fun searchApt(query: String, limit: Int = 24): List<LinuxCatalogApp> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val res = runner.run(listOf("apt-cache", "search", q), 10)
        if (res.exitCode != 0) return emptyList()
        return res.stdout.lineSequence()
            .mapNotNull { line ->
                val idx = line.indexOf(" - ")
                if (idx <= 0) return@mapNotNull null
                val pkg = line.substring(0, idx).trim()
                val desc = line.substring(idx + 3).trim()
                LinuxCatalogApp(
                    id = pkg,
                    name = pkg,
                    summary = desc,
                    source = LinuxAppSource.APT,
                )
            }
            .take(limit)
            .toList()
    }

    fun installApp(app: LinuxCatalogApp): CommandResult = when (app.source) {
        LinuxAppSource.FLATPAK -> systemControl.executeHelper("flatpak-install", listOf(app.id))
        LinuxAppSource.APT -> systemControl.executeHelper("apt-install", listOf(app.id))
        LinuxAppSource.INSTALLED -> CommandResult(0, "Already installed")
    }

    fun removeApp(app: LinuxCatalogApp): CommandResult = when (app.source) {
        LinuxAppSource.FLATPAK -> systemControl.executeHelper("flatpak-remove", listOf(app.id))
        LinuxAppSource.APT -> systemControl.executeHelper("apt-remove", listOf(app.id))
        LinuxAppSource.INSTALLED -> CommandResult(1, "", "Select APT or Flatpak source to uninstall.")
    }

    fun launchApp(app: LinuxCatalogApp): Result<Unit> = runCatching {
        if (app.source == LinuxAppSource.FLATPAK) {
            ProcessBuilder("flatpak", "run", app.id).start()
            return@runCatching
        }
        val cleaned = app.execCommand
            .replace(Regex("%[fFuUdDnNickvm]"), "")
            .trim()
        require(cleaned.isNotEmpty()) { "App has no launch command: ${app.id}" }
        val parts = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
        ProcessBuilder(parts).start()
    }

    internal fun parseDesktopFile(file: Path): LinuxCatalogApp? {
        val lines = runCatching { Files.readAllLines(file, Charsets.UTF_8) }.getOrNull() ?: return null
        var inEntry = false
        var name = ""
        var comment = ""
        var exec = ""
        var noDisplay = false
        for (raw in lines) {
            val line = raw.trim()
            if (line.startsWith("[")) {
                inEntry = line == "[Desktop Entry]"
                continue
            }
            if (!inEntry) continue
            when {
                line.startsWith("NoDisplay=true", ignoreCase = true) -> noDisplay = true
                line.startsWith("Hidden=true", ignoreCase = true) -> noDisplay = true
                line.startsWith("Name=") && name.isEmpty() -> name = line.substringAfter('=').trim()
                line.startsWith("Comment=") && comment.isEmpty() -> comment = line.substringAfter('=').trim()
                line.startsWith("Exec=") && exec.isEmpty() -> exec = line.substringAfter('=').trim()
            }
        }
        if (noDisplay || name.isEmpty() || exec.isEmpty()) return null
        val id = file.fileName.toString().removeSuffix(".desktop")
        return LinuxCatalogApp(
            id = id,
            name = name,
            summary = comment.ifEmpty { id },
            source = LinuxAppSource.INSTALLED,
            execCommand = exec,
            installed = true,
        )
    }

    fun curatedTvFlatpaks(): List<LinuxCatalogApp> = listOf(
        LinuxCatalogApp("com.moonlight_stream.Moonlight", "Moonlight", "Low-latency game streaming from Gaming PC", LinuxAppSource.FLATPAK),
        LinuxCatalogApp("tv.kodi.Kodi", "Kodi", "Open-source home theater media center", LinuxAppSource.FLATPAK),
        LinuxCatalogApp("org.libretro.RetroArch", "RetroArch", "Unified retro game console emulator", LinuxAppSource.FLATPAK),
        LinuxCatalogApp("com.valvesoftware.Steam", "Steam", "PC gaming client with Big Picture", LinuxAppSource.FLATPAK),
        LinuxCatalogApp("com.spotify.Client", "Spotify", "Music & podcast streaming client", LinuxAppSource.FLATPAK),
        LinuxCatalogApp("org.videolan.VLC", "VLC", "Universal media player", LinuxAppSource.FLATPAK),
        LinuxCatalogApp("org.mozilla.firefox", "Firefox", "Privacy-focused web browser", LinuxAppSource.FLATPAK),
    )
}
