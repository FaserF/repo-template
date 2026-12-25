package de.faserf.mediacore.sync

import de.faserf.network.PlaybackDriftAction
import de.faserf.network.PlaybackDriftCorrector
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

sealed interface DriftCorrection {
    data object InSync : DriftCorrection
    data class RateNudge(val playbackSpeed: Float) : DriftCorrection
    data class HardSeek(val targetPositionMs: Long) : DriftCorrection
}

data class OrpheonPassInvite(
    val host: String,
    val port: Int,
    val key: String,
)

/**
 * Together listening-room drift corrector (`<25ms` deadband, `0.99..1.01x` proportional rate nudge,
 * `>400ms` hard seek) and `orpheon://pass` QR invite URI codec.
 */
object TogetherAndPassSync {
    const val DEADBAND_MS = PlaybackDriftCorrector.DEFAULT_DEADBAND_MS
    const val HARD_SEEK_MS = PlaybackDriftCorrector.DEFAULT_HARD_SEEK_MS

    fun correctDrift(localPositionMs: Long, roomTargetPositionMs: Long): DriftCorrection =
        when (val action = PlaybackDriftCorrector.correctDrift(localPositionMs, roomTargetPositionMs, DEADBAND_MS, HARD_SEEK_MS)) {
            is PlaybackDriftAction.InSync -> DriftCorrection.InSync
            is PlaybackDriftAction.RateNudge -> DriftCorrection.RateNudge(action.playbackSpeed)
            is PlaybackDriftAction.HardSeek -> DriftCorrection.HardSeek(action.targetPositionMs)
        }

    fun buildPassUri(invite: OrpheonPassInvite): String =
        "orpheon://pass?host=${URLEncoder.encode(invite.host, "UTF-8")}&port=${invite.port}&key=${URLEncoder.encode(invite.key, "UTF-8")}"

    fun parsePassUri(rawUri: String): OrpheonPassInvite? = runCatching {
        val uri = URI(rawUri.trim())
        if (!uri.scheme.equals("orpheon", ignoreCase = true) || !uri.host.equals("pass", ignoreCase = true)) {
            return null
        }
        val params = uri.rawQuery.orEmpty().split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else URLDecoder.decode(pair.substring(0, idx), "UTF-8") to URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
        }.toMap()
        val host = params["host"].orEmpty().trim()
        val port = params["port"]?.toIntOrNull() ?: return null
        val key = params["key"].orEmpty().trim()
        if (host.isBlank() || port !in 1..65535 || key.isBlank()) return null
        OrpheonPassInvite(host, port, key)
    }.getOrNull()
}
