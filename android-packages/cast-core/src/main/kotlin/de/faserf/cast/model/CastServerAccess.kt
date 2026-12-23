package de.faserf.cast.model

import org.json.JSONArray
import org.json.JSONObject

/** Supported media server backends for Cast handoff payloads. */
enum class CastServerKind {
    JELLYFIN,
    EMBY;

    companion object {
        fun fromWire(value: String): CastServerKind = entries.firstOrNull {
            it.name.equals(value, ignoreCase = true)
        } ?: throw IllegalArgumentException("Unsupported CastServerKind: $value")
    }
}

/**
 * Ephemeral server connection credentials transferred to a receiver for playback.
 *
 * Security: receivers must keep this strictly in memory and never persist [token] to disk.
 * [toString] redacts [token] to avoid accidental secret leakage in logs.
 */
data class CastServerAccess(
    val kind: CastServerKind,
    val serverId: String,
    val name: String,
    val baseUrls: List<String>,
    val token: String,
    val userId: String,
    val userName: String = "",
    val deviceId: String = "",
) {
    init {
        require(serverId.isNotBlank()) { "serverId must not be blank" }
        require(baseUrls.isNotEmpty() && baseUrls.all { it.isNotBlank() }) {
            "baseUrls must contain at least one non-blank URL"
        }
        require(token.isNotBlank()) { "token must not be blank" }
        require(userId.isNotBlank()) { "userId must not be blank" }
    }

    override fun toString(): String = buildString {
        append("CastServerAccess(kind=").append(kind)
        append(", serverId=").append(serverId)
        append(", name=").append(name)
        append(", baseUrls=").append(baseUrls)
        append(", token=<REDACTED>")
        append(", userId=").append(userId)
        append(", userName=").append(userName)
        append(", deviceId=").append(deviceId)
        append(')')
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("kind", kind.name)
        put("serverId", serverId)
        put("name", name)
        put("baseUrls", JSONArray(baseUrls))
        put("token", token)
        put("userId", userId)
        put("userName", userName)
        put("deviceId", deviceId)
    }

    companion object {
        fun fromJson(json: JSONObject): CastServerAccess {
            val urlsArray = json.getJSONArray("baseUrls")
            val urls = buildList(urlsArray.length()) {
                for (i in 0 until urlsArray.length()) {
                    add(urlsArray.getString(i))
                }
            }
            return CastServerAccess(
                kind = CastServerKind.fromWire(json.getString("kind")),
                serverId = json.getString("serverId"),
                name = json.optString("name", ""),
                baseUrls = urls,
                token = json.getString("token"),
                userId = json.getString("userId"),
                userName = json.optString("userName", ""),
                deviceId = json.optString("deviceId", ""),
            )
        }
    }
}
