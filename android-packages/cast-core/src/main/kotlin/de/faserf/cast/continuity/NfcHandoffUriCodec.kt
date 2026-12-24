package de.faserf.cast.continuity

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** Parsed NFC tap-to-handoff instruction (`faserf-handoff://tap?target=...&room=...&mode=toggle`). */
data class NfcHandoffRequest(
    val target: String,
    val room: String? = null,
    val mode: String = NfcHandoffUriCodec.MODE_TOGGLE,
) {
    init {
        require(target.isNotBlank()) { "target must not be blank" }
        require(mode.isNotBlank()) { "mode must not be blank" }
    }
}

/** Codec for NFC tag URIs triggering push/pull/toggle handoff actions. */
object NfcHandoffUriCodec {
    const val SCHEME = "faserf-handoff"
    const val HOST = "tap"
    const val MODE_TOGGLE = "toggle"
    const val MODE_PUSH = "push"
    const val MODE_PULL = "pull"

    private val VALID_MODES = setOf(MODE_TOGGLE, MODE_PUSH, MODE_PULL)

    fun encode(request: NfcHandoffRequest): String {
        val normMode = request.mode.trim().lowercase().takeIf { it in VALID_MODES } ?: MODE_TOGGLE
        val params = buildList {
            add("target=${enc(request.target.trim())}")
            request.room?.trim()?.takeIf { it.isNotEmpty() }?.let { add("room=${enc(it)}") }
            add("mode=${enc(normMode)}")
        }.joinToString("&")
        return "$SCHEME://$HOST?$params"
    }

    fun parse(rawUri: String): NfcHandoffRequest? {
        val trimmed = rawUri.trim()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!SCHEME.equals(uri.scheme, ignoreCase = true)) return null
        if (!HOST.equals(uri.host, ignoreCase = true)) return null
        val query = uri.rawQuery ?: return null
        val params = parseQuery(query)
        val target = params["target"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val room = params["room"]?.trim()?.takeIf { it.isNotEmpty() }
        val mode = params["mode"]?.trim()?.lowercase()?.takeIf { it in VALID_MODES } ?: MODE_TOGGLE
        return NfcHandoffRequest(target = target, room = room, mode = mode)
    }

    private fun parseQuery(rawQuery: String): Map<String, String> = buildMap {
        rawQuery.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            if (idx <= 0) return@forEach
            val key = dec(pair.substring(0, idx)).lowercase()
            val value = dec(pair.substring(idx + 1))
            put(key, value)
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun dec(value: String): String = URLDecoder.decode(value, Charsets.UTF_8.name())
}
