// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.vault

import de.faserf.cinemaproto.common.normalizeBaseUrl
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toJsonArray
import de.faserf.cinemaproto.common.toObjectList
import de.faserf.cinemaproto.common.toStringList
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Supported MediaBrowser-compatible server families.
 */
enum class MediaServerKind(val wireName: String) {
    JELLYFIN("jellyfin"),
    EMBY("emby"),
    ;

    companion object {
        fun fromWire(value: String?): MediaServerKind =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: JELLYFIN
    }
}

/**
 * Connection configuration for a single Jellyfin or Emby server/profile entry.
 * Access tokens and PIN hashes are redacted from [toString].
 */
data class MediaServerConfig(
    val id: String,
    val name: String,
    val kind: MediaServerKind = MediaServerKind.JELLYFIN,
    val baseUrls: List<String>,
    val userId: String? = null,
    val userName: String? = null,
    val deviceId: String = UUID.randomUUID().toString(),
    val token: String? = null,
    val pinHash: String? = null,
    val preferredUrl: String? = null,
    val seerrUrl: String? = null,
    val seerrApiKey: String? = null,
) {
    val normalizedBaseUrls: List<String>
        get() = baseUrls.map(::normalizeBaseUrl).filter { it.isNotEmpty() }.distinct()

    val primaryBaseUrl: String
        get() = preferredUrl?.let(::normalizeBaseUrl)?.takeIf { it.isNotEmpty() }
            ?: normalizedBaseUrls.firstOrNull()
            ?: ""

    val isAuthenticated: Boolean
        get() = !token.isNullOrBlank() && !userId.isNullOrBlank()

    val hasPin: Boolean
        get() = !pinHash.isNullOrBlank()

    override fun toString(): String = buildString {
        append("MediaServerConfig(id=").append(id)
        append(", name=").append(name)
        append(", kind=").append(kind.wireName)
        append(", baseUrls=").append(normalizedBaseUrls)
        append(", userId=").append(userId)
        append(", userName=").append(userName)
        append(", deviceId=").append(deviceId)
        append(", token=").append(if (token.isNullOrBlank()) "<empty>" else "<redacted>")
        append(", pinHash=").append(if (pinHash.isNullOrBlank()) "<none>" else "<redacted>")
        append(", seerrApiKey=").append(if (seerrApiKey.isNullOrBlank()) "<none>" else "<redacted>")
        append(")")
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("kind", kind.wireName)
        put("baseUrls", normalizedBaseUrls.toJsonArray())
        put("userId", userId)
        put("userName", userName)
        put("deviceId", deviceId)
        put("token", token)
        put("pinHash", pinHash)
        put("preferredUrl", preferredUrl?.let(::normalizeBaseUrl))
        put("seerrUrl", seerrUrl?.let(::normalizeBaseUrl))
        put("seerrApiKey", seerrApiKey)
    }

    companion object {
        fun fromJson(obj: JSONObject): MediaServerConfig {
            val urls = obj.optJSONArray("baseUrls").toStringList()
            val singleLegacy = obj.optNonBlankString("baseUrl")
            val combined = if (urls.isNotEmpty()) urls else listOfNotNull(singleLegacy)
            return MediaServerConfig(
                id = obj.optNonBlankString("id") ?: UUID.randomUUID().toString(),
                name = obj.optNonBlankString("name") ?: "Media Server",
                kind = MediaServerKind.fromWire(obj.optNonBlankString("kind")),
                baseUrls = combined.map(::normalizeBaseUrl).filter { it.isNotEmpty() }.distinct(),
                userId = obj.optNonBlankString("userId"),
                userName = obj.optNonBlankString("userName"),
                deviceId = obj.optNonBlankString("deviceId") ?: UUID.randomUUID().toString(),
                token = obj.optNonBlankString("token"),
                pinHash = obj.optNonBlankString("pinHash"),
                preferredUrl = obj.optNonBlankString("preferredUrl")?.let(::normalizeBaseUrl),
                seerrUrl = obj.optNonBlankString("seerrUrl")?.let(::normalizeBaseUrl),
                seerrApiKey = obj.optNonBlankString("seerrApiKey"),
            )
        }
    }
}

/**
 * Multi-server Jellyfin and Emby vault with active server selection and legacy migration helpers.
 */
data class MediaServerVault(
    val servers: List<MediaServerConfig> = emptyList(),
    val activeServerId: String? = servers.firstOrNull()?.id,
) {
    val activeServer: MediaServerConfig?
        get() = servers.firstOrNull { it.id == activeServerId } ?: servers.firstOrNull()

    fun findById(id: String): MediaServerConfig? =
        servers.firstOrNull { it.id == id }

    fun findByProfile(profile: String): MediaServerConfig? {
        val needle = profile.trim()
        if (needle.isEmpty()) return activeServer
        return servers.firstOrNull {
            it.id.equals(needle, ignoreCase = true) ||
                it.name.equals(needle, ignoreCase = true) ||
                it.userName.equals(needle, ignoreCase = true)
        }
    }

    fun serversOfKind(kind: MediaServerKind): List<MediaServerConfig> =
        servers.filter { it.kind == kind }

    fun withActiveServer(serverId: String): MediaServerVault =
        if (servers.any { it.id == serverId }) copy(activeServerId = serverId) else this

    fun upsert(server: MediaServerConfig, setActive: Boolean = false): MediaServerVault {
        val idx = servers.indexOfFirst { it.id == server.id }
        val updated = if (idx >= 0) {
            servers.toMutableList().also { it[idx] = server }
        } else {
            servers + server
        }
        val nextActive = when {
            setActive -> server.id
            activeServerId != null && updated.any { it.id == activeServerId } -> activeServerId
            else -> updated.firstOrNull()?.id
        }
        return MediaServerVault(servers = updated, activeServerId = nextActive)
    }

    fun remove(serverId: String): MediaServerVault {
        val updated = servers.filterNot { it.id == serverId }
        val nextActive = activeServerId?.takeIf { id -> updated.any { it.id == id } }
            ?: updated.firstOrNull()?.id
        return MediaServerVault(servers = updated, activeServerId = nextActive)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("activeServerId", activeServerId)
        val arr = JSONArray()
        servers.forEach { arr.put(it.toJson()) }
        put("servers", arr)
    }

    fun toJsonString(indent: Int = 2): String = toJson().toString(indent)

    companion object {
        const val SCHEMA_VERSION = 1

        fun fromJson(obj: JSONObject): MediaServerVault {
            val servers = obj.optJSONArray("servers").toObjectList().map(MediaServerConfig::fromJson)
            val active = obj.optNonBlankString("activeServerId")
                ?.takeIf { id -> servers.any { it.id == id } }
                ?: servers.firstOrNull()?.id
            return MediaServerVault(servers = servers, activeServerId = active)
        }

        fun fromJsonString(raw: String): MediaServerVault = fromJson(JSONObject(raw))

        /**
         * Migrates a legacy single-server URL/token setup into a multi-server [MediaServerVault].
         */
        fun migrateLegacySingleUrl(
            baseUrl: String,
            token: String?,
            userId: String?,
            userName: String? = null,
            name: String = "Primary Server",
            kind: MediaServerKind = MediaServerKind.JELLYFIN,
            deviceId: String = UUID.randomUUID().toString(),
            fallbackBaseUrl: String? = null,
            id: String = "legacy-default",
        ): MediaServerVault {
            val urls = listOfNotNull(
                normalizeBaseUrl(baseUrl).takeIf { it.isNotEmpty() },
                fallbackBaseUrl?.let(::normalizeBaseUrl)?.takeIf { it.isNotEmpty() },
            ).distinct()
            if (urls.isEmpty()) return MediaServerVault()
            val config = MediaServerConfig(
                id = id,
                name = name.trim().ifEmpty { "Primary Server" },
                kind = kind,
                baseUrls = urls,
                userId = userId?.trim()?.ifEmpty { null },
                userName = userName?.trim()?.ifEmpty { null },
                deviceId = deviceId,
                token = token?.trim()?.ifEmpty { null },
            )
            return MediaServerVault(servers = listOf(config), activeServerId = config.id)
        }
    }
}
