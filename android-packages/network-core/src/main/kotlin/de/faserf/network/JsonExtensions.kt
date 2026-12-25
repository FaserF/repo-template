// SPDX-License-Identifier: MIT
package de.faserf.network

import org.json.JSONArray
import org.json.JSONObject

/** Returns the trimmed string value for [key], or `null` if missing, null, or blank. */
fun JSONObject.optStringOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    val value = optString(key).trim()
    return value.ifEmpty { null }
}

/** Returns the first non-blank trimmed string found among [keys], or empty string. */
fun JSONObject.optFirstNonBlank(vararg keys: String): String =
    keys.firstNotNullOfOrNull { optStringOrNull(it) }.orEmpty()

/** Returns the integer value for [key], or `null` if missing or JSON null. */
fun JSONObject.optIntOrNull(key: String): Int? =
    if (has(key) && !isNull(key)) optInt(key) else null

/** Returns the long value for [key], or `null` if missing or JSON null. */
fun JSONObject.optLongOrNull(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key) else null

/** Returns the double value for [key], or `null` if missing or JSON null. */
fun JSONObject.optDoubleOrNull(key: String): Double? =
    if (has(key) && !isNull(key)) optDouble(key).takeUnless(Double::isNaN) else null

/** Returns the boolean value for [key], or `null` if missing or JSON null. */
fun JSONObject.optBoolOrNull(key: String): Boolean? =
    if (has(key) && !isNull(key)) optBoolean(key) else null

/** Extracts non-null [JSONObject] elements from a nullable [JSONArray]. */
fun JSONArray?.toObjectList(): List<JSONObject> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull(::optJSONObject)
}

/** Extracts non-blank trimmed strings from a nullable [JSONArray]. */
fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { idx ->
        if (isNull(idx)) null else optString(idx).trim().ifEmpty { null }
    }
}
