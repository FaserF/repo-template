// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.vault

import de.faserf.cinemaproto.common.normalizeBaseUrl
import de.faserf.cinemaproto.common.optNonBlankString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * Media server discovered over UDP broadcast on port 7359.
 */
data class DiscoveredMediaServer(
    val id: String,
    val name: String,
    val address: String,
    val kind: MediaServerKind,
    val endpointAddress: String? = null,
)

/**
 * UDP LAN discovery client implementing the official Jellyfin and Emby broadcast protocol (port 7359).
 */
class LanServerDiscovery(
    private val socketFactory: () -> DatagramSocket = { DatagramSocket().apply { broadcast = true } },
    private val broadcastAddress: String = "255.255.255.255",
    private val port: Int = DISCOVERY_PORT,
) {
    /**
     * Broadcasts Jellyfin and/or Emby discovery probes and collects unique responses until [timeoutMs].
     */
    suspend fun discover(
        timeoutMs: Int = 1_500,
        kinds: Set<MediaServerKind> = setOf(MediaServerKind.JELLYFIN, MediaServerKind.EMBY),
    ): List<DiscoveredMediaServer> = withContext(Dispatchers.IO) {
        val discovered = LinkedHashMap<String, DiscoveredMediaServer>()
        val deadlineNs = System.nanoTime() + timeoutMs * 1_000_000L
        socketFactory().use { socket ->
            val target = InetAddress.getByName(broadcastAddress)
            for (kind in kinds) {
                val probeBytes = probePayloadFor(kind).toByteArray(Charsets.UTF_8)
                val packet = DatagramPacket(probeBytes, probeBytes.size, target, port)
                try {
                    socket.send(packet)
                } catch (ex: IOException) {
                    if (kinds.size == 1) throw ex
                }
            }
            val buffer = ByteArray(4096)
            while (true) {
                val remainingMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).toInt()
                if (remainingMs <= 0) break
                socket.soTimeout = remainingMs
                val response = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(response)
                    val text = String(response.data, response.offset, response.length, Charsets.UTF_8)
                    val senderIp = response.address?.hostAddress
                    parseResponse(text, senderIp)?.let { server ->
                        discovered.putIfAbsent("${server.kind.wireName}:${server.id}:${server.address}", server)
                    }
                } catch (_: SocketTimeoutException) {
                    break
                } catch (_: IOException) {
                    break
                }
            }
        }
        discovered.values.toList()
    }

    companion object {
        const val DISCOVERY_PORT = 7359
        const val JELLYFIN_PROBE = "Who is JellyfinServer?"
        const val EMBY_PROBE = "Who is EmbyServer?"

        fun probePayloadFor(kind: MediaServerKind): String = when (kind) {
            MediaServerKind.JELLYFIN -> JELLYFIN_PROBE
            MediaServerKind.EMBY -> EMBY_PROBE
        }

        /**
         * Parses a JSON UDP discovery response emitted by Jellyfin or Emby servers.
         */
        fun parseResponse(
            payload: String,
            senderAddress: String? = null,
            fallbackKind: MediaServerKind? = null,
        ): DiscoveredMediaServer? {
            val trimmed = payload.trim()
            if (!trimmed.startsWith("{")) return null
            val obj = try {
                JSONObject(trimmed)
            } catch (_: JSONException) {
                return null
            }
            val rawAddress = obj.optNonBlankString("Address") ?: return null
            val normalized = normalizeBaseUrl(rawAddress)
            val id = obj.optNonBlankString("Id") ?: return null
            val name = obj.optNonBlankString("Name") ?: "Media Server"
            val kind = inferKind(obj, fallbackKind)
            return DiscoveredMediaServer(
                id = id,
                name = name,
                address = normalized,
                kind = kind,
                endpointAddress = obj.optNonBlankString("EndpointAddress") ?: senderAddress,
            )
        }

        private fun inferKind(obj: JSONObject, fallback: MediaServerKind?): MediaServerKind {
            val explicit = obj.optNonBlankString("ServerType") ?: obj.optNonBlankString("ProductName")
            if (explicit != null) {
                if (explicit.contains("emby", ignoreCase = true)) return MediaServerKind.EMBY
                if (explicit.contains("jellyfin", ignoreCase = true)) return MediaServerKind.JELLYFIN
            }
            if (obj.has("LocalAddress") && !obj.has("EndpointAddress")) {
                return fallback ?: MediaServerKind.EMBY
            }
            return fallback ?: MediaServerKind.JELLYFIN
        }
    }
}
