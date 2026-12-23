// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.common

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Shared HTTP failure carrying status code and optional server response body.
 */
class CinemaHttpException(
    val statusCode: Int,
    val url: String,
    val responseBody: String = "",
    message: String = "HTTP $statusCode for $url",
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Normalizes a server base URL by trimming whitespace and trailing slashes.
 */
fun normalizeBaseUrl(raw: String): String = raw.trim().trimEnd('/')

/**
 * Encodes a single query parameter value using UTF-8.
 */
fun encodeQueryParam(value: String): String =
    URLEncoder.encode(value, StandardCharsets.UTF_8.name())

/**
 * Builds a MediaBrowser Authorization header accepted by both Jellyfin and Emby servers.
 */
fun buildMediaBrowserAuthHeader(
    clientName: String,
    deviceName: String,
    deviceId: String,
    clientVersion: String,
    token: String? = null,
): String {
    val clean = { v: String -> v.replace("\"", "").trim() }
    val parts = mutableListOf(
        """Client="${clean(clientName)}"""",
        """Device="${clean(deviceName)}"""",
        """DeviceId="${clean(deviceId)}"""",
        """Version="${clean(clientVersion)}"""",
    )
    if (!token.isNullOrBlank()) {
        parts.add("""Token="${clean(token)}"""")
    }
    return "MediaBrowser ${parts.joinToString(", ")}"
}

internal fun JSONObject.optNonBlankString(key: String): String? {
    if (!has(key) || isNull(key)) return null
    val value = optString(key, "").trim()
    return value.ifEmpty { null }
}

internal fun JSONObject.optLongOrNull(key: String): Long? {
    if (!has(key) || isNull(key)) return null
    return when (val v = opt(key)) {
        is Number -> v.toLong()
        is String -> v.trim().toLongOrNull()
        else -> null
    }
}

internal fun JSONObject.optIntOrNull(key: String): Int? {
    if (!has(key) || isNull(key)) return null
    return when (val v = opt(key)) {
        is Number -> v.toInt()
        is String -> v.trim().toIntOrNull()
        else -> null
    }
}

internal fun JSONObject.optDoubleOrNull(key: String): Double? {
    if (!has(key) || isNull(key)) return null
    return when (val v = opt(key)) {
        is Number -> v.toDouble()
        is String -> v.trim().toDoubleOrNull()
        else -> null
    }
}

internal fun JSONObject.optBoolOrNull(key: String): Boolean? {
    if (!has(key) || isNull(key)) return null
    return when (val v = opt(key)) {
        is Boolean -> v
        is String -> v.trim().lowercase().let {
            when (it) {
                "true" -> true
                "false" -> false
                else -> null
            }
        }
        else -> null
    }
}

internal fun JSONArray?.toObjectList(): List<JSONObject> {
    if (this == null) return emptyList()
    return buildList(length()) {
        for (i in 0 until length()) {
            optJSONObject(i)?.let(::add)
        }
    }
}

internal fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return buildList(length()) {
        for (i in 0 until length()) {
            val v = optString(i, "").trim()
            if (v.isNotEmpty() && !isNull(i)) add(v)
        }
    }
}

internal fun JSONArray?.toIntList(): List<Int> {
    if (this == null) return emptyList()
    return buildList(length()) {
        for (i in 0 until length()) {
            if (!isNull(i)) {
                when (val v = opt(i)) {
                    is Number -> add(v.toInt())
                    is String -> v.trim().toIntOrNull()?.let(::add)
                }
            }
        }
    }
}

internal fun Iterable<String>.toJsonArray(): JSONArray = JSONArray().also { arr ->
    for (item in this) arr.put(item)
}

internal fun Iterable<Int>.toIntJsonArray(): JSONArray = JSONArray().also { arr ->
    for (item in this) arr.put(item)
}

internal fun Map<String, String>.toStringMapJson(): JSONObject = JSONObject().also { obj ->
    for ((k, v) in this) obj.put(k, v)
}

internal fun JSONObject?.toStringMap(): Map<String, String> {
    if (this == null) return emptyMap()
    val map = LinkedHashMap<String, String>()
    for (key in keys()) {
        val v = optNonBlankString(key)
        if (v != null) map[key] = v
    }
    return map
}
