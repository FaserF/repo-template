// SPDX-License-Identifier: MIT
package de.faserf.mediacore.transfer

import kotlin.math.roundToInt

data class M3uTrack(
    val title: String,
    val artist: String = "",
    val durationSec: Int = -1,
    val location: String,
)

/** Clean-room `#EXTM3U` / `#EXTINF` playlist parser and exporter. */
object M3uCodec {
    private val EXTINF_RE = Regex("""^#EXTINF:(-?\d+)\s*,\s*(.*)$""")
    private val UNSAFE_FILE_RE = Regex("""[<>:"/\\|?*\x00-\x1F]+""")

    fun export(tracks: List<M3uTrack>): String {
        val sb = StringBuilder("#EXTM3U\n")
        for (track in tracks) {
            val loc = track.location.trim()
            if (loc.isEmpty()) continue
            val display = if (track.artist.isNotBlank()) "${track.artist} - ${track.title}" else track.title
            sb.append("#EXTINF:").append(track.durationSec).append(',').append(display).append('\n')
            sb.append(loc).append('\n')
        }
        return sb.toString()
    }

    fun parse(content: String): List<M3uTrack> {
        val out = mutableListOf<M3uTrack>()
        var pendingDur = -1
        var pendingTitle = ""
        var pendingArtist = ""
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.equals("#EXTM3U", ignoreCase = true)) continue
            val match = EXTINF_RE.find(line)
            if (match != null) {
                pendingDur = match.groupValues[1].toDoubleOrNull()?.roundToInt() ?: -1
                val display = match.groupValues[2].trim()
                val splitIdx = display.indexOf(" - ")
                if (splitIdx > 0) {
                    pendingArtist = display.substring(0, splitIdx).trim()
                    pendingTitle = display.substring(splitIdx + 3).trim()
                } else {
                    pendingArtist = ""
                    pendingTitle = display
                }
                continue
            }
            if (line.startsWith('#')) continue
            out += M3uTrack(
                title = pendingTitle.ifBlank { line.substringAfterLast('/') },
                artist = pendingArtist,
                durationSec = pendingDur,
                location = line,
            )
            pendingDur = -1
            pendingTitle = ""
            pendingArtist = ""
        }
        return out
    }

    fun safeFilename(playlistName: String): String {
        val cleaned = UNSAFE_FILE_RE.replace(playlistName.trim(), "_").trim('.', ' ', '_')
        return "${cleaned.ifEmpty { "playlist" }.take(80)}.m3u"
    }
}
