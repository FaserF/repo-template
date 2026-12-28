// SPDX-License-Identifier: MIT
package de.faserf.common.widgets

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** Timestamped UTF-8 JSON payload recovered from [WidgetStructuredCache]. */
data class CachedWidgetPayload(
    val payloadJson: String,
    val updatedAtEpochMs: Long,
)

/**
 * Atomic last-known-good UTF-8 disk cache for structured widget payloads
 * (Weather readings, DB Transit boards, Custom REST metrics) so offline restarts
 * always render crisp cached data + freshness badges instead of blank errors.
 */
object WidgetStructuredCache {
    private const val ROOT_DIR = "widget_cache"
    private const val DIR_WEATHER = "weather"
    private const val DIR_TRANSIT = "transit"
    private const val DIR_CUSTOM = "custom"

    fun saveWeather(context: Context, locationKey: String, payloadJson: String, updatedAtMs: Long = System.currentTimeMillis()) {
        saveRaw(File(cacheDir(context, DIR_WEATHER), "${sanitizeKey(locationKey)}.json"), payloadJson, updatedAtMs)
    }

    fun loadWeather(context: Context, locationKey: String): CachedWidgetPayload? =
        loadRaw(File(cacheDir(context, DIR_WEATHER), "${sanitizeKey(locationKey)}.json"))

    fun saveTransit(context: Context, stationKey: String, payloadJson: String, updatedAtMs: Long = System.currentTimeMillis()) {
        saveRaw(File(cacheDir(context, DIR_TRANSIT), "${sanitizeKey(stationKey)}.json"), payloadJson, updatedAtMs)
    }

    fun loadTransit(context: Context, stationKey: String): CachedWidgetPayload? =
        loadRaw(File(cacheDir(context, DIR_TRANSIT), "${sanitizeKey(stationKey)}.json"))

    fun saveCustomMetric(context: Context, tileKey: String, payloadJson: String, updatedAtMs: Long = System.currentTimeMillis()) {
        saveRaw(File(cacheDir(context, DIR_CUSTOM), "${sanitizeKey(tileKey)}.json"), payloadJson, updatedAtMs)
    }

    fun loadCustomMetric(context: Context, tileKey: String): CachedWidgetPayload? =
        loadRaw(File(cacheDir(context, DIR_CUSTOM), "${sanitizeKey(tileKey)}.json"))

    fun saveToFile(target: File, payloadJson: String, updatedAtMs: Long = System.currentTimeMillis()) =
        saveRaw(target, payloadJson, updatedAtMs)

    fun loadFromFile(target: File): CachedWidgetPayload? = loadRaw(target)

    fun sanitizeKey(raw: String): String {
        val norm = raw.trim().lowercase().ifEmpty { "default" }
        val digest = MessageDigest.getInstance("SHA-256").digest(norm.toByteArray(StandardCharsets.UTF_8))
        val hex = digest.take(10).joinToString("") { "%02x".format(it) }
        val slug = norm.replace(Regex("[^a-z0-9]+"), "_").trim('_').take(24).ifEmpty { "k" }
        return "${slug}_$hex"
    }

    private fun cacheDir(context: Context, sub: String): File =
        File(File(context.applicationContext.filesDir, ROOT_DIR), sub).apply { mkdirs() }

    private fun saveRaw(target: File, payloadJson: String, updatedAtMs: Long) {
        if (payloadJson.isBlank()) return
        runCatching {
            target.parentFile?.mkdirs()
            val envelope = JSONObject()
                .put("updatedAt", updatedAtMs)
                .put("payload", payloadJson)
                .toString()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(envelope, StandardCharsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(envelope, StandardCharsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private fun loadRaw(target: File): CachedWidgetPayload? {
        if (!target.exists()) return null
        return runCatching {
            val env = JSONObject(target.readText(StandardCharsets.UTF_8))
            val payload = env.optString("payload")
            if (payload.isBlank()) null else CachedWidgetPayload(payload, env.optLong("updatedAt", 0L))
        }.getOrNull()
    }
}
