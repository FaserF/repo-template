// SPDX-License-Identifier: MIT
package de.faserf.desktop.linux

/** Playback metadata snapshot synced with Linux MPRIS/D-Bus (`playerctl` / `dbus-send`). */
data class LinuxMprisMetadata(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val artworkUrl: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volumePercent: Int = 100,
) {
    fun playbackStatus(): String = if (isPlaying) "Playing" else "Paused"

    fun toDbusMetadataMap(): Map<String, String> = buildMap {
        if (title.isNotBlank()) put("xesam:title", title)
        if (artist.isNotBlank()) put("xesam:artist", artist)
        if (album.isNotBlank()) put("xesam:album", album)
        if (artworkUrl.isNotBlank()) put("mpris:artUrl", artworkUrl)
        if (durationMs > 0L) put("mpris:length", (durationMs * 1000L).toString())
    }
}

/**
 * Lightweight Linux MPRIS/D-Bus bridge helper for Cevlon Linux TV OS & Desktop.
 * Safely no-ops off Linux or when `playerctl` / `dbus-send` is unavailable.
 */
object LinuxMprisBridge {
    @Volatile var lastSynced: LinuxMprisMetadata? = null
        private set

    fun isSupported(): Boolean = LinuxPlatform.isLinux()

    fun syncMetadata(meta: LinuxMprisMetadata, enabled: Boolean = true): Boolean {
        if (!enabled) return false
        lastSynced = meta
        if (!isSupported()) return false
        val playerctl = findBinary("playerctl") ?: return false
        return runCatching {
            val cmd = if (meta.isPlaying) "play" else "pause"
            ProcessBuilder(playerctl, "--player=mpv,cevlon", cmd)
                .redirectErrorStream(true)
                .start()
                .waitFor() == 0
        }.getOrDefault(false)
    }

    fun sendControlCommand(command: String): Boolean {
        if (!isSupported()) return false
        val mapped = when (command.trim().lowercase()) {
            "play" -> "play"
            "pause" -> "pause"
            "play_pause", "toggle" -> "play-pause"
            "stop" -> "stop"
            "next" -> "next"
            "previous", "prev" -> "previous"
            else -> return false
        }
        val playerctl = findBinary("playerctl") ?: return false
        return runCatching {
            ProcessBuilder(playerctl, "--player=mpv,cevlon", mapped)
                .redirectErrorStream(true)
                .start()
                .waitFor() == 0
        }.getOrDefault(false)
    }

    private fun findBinary(name: String): String? = runCatching {
        val proc = ProcessBuilder("which", name).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText().trim()
        if (proc.waitFor() == 0 && out.isNotBlank()) out else null
    }.getOrNull()
}
