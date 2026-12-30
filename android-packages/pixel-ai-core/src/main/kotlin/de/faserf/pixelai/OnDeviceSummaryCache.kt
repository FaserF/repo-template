// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** Cached result of an on-device or opt-in cloud summary. */
data class CachedAiSummary(
    val text: String,
    val tier: AiExecutionTier,
    val timestampMs: Long,
)

/**
 * Bounded 24h TTL cache for on-device Gemini Nano summaries so Hero stories,
 * inline TL;DR chips, and hourly Smart Briefings never re-run inference unnecessarily.
 *
 * Thread-safe in-memory LRU backed optionally by [SharedPreferences] JSON persistence.
 */
class OnDeviceSummaryCache(
    private val prefs: SharedPreferences? = null,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val entries = object : LinkedHashMap<String, CachedAiSummary>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedAiSummary>?): Boolean =
            size > maxEntries
    }

    init {
        loadFromPrefs()
    }

    fun get(scope: String, language: String, inputFingerprint: String): CachedAiSummary? {
        val key = buildKey(scope, language, inputFingerprint)
        val now = clock()
        synchronized(lock) {
            val hit = entries[key] ?: return null
            if (now - hit.timestampMs > ttlMs || hit.timestampMs > now + CLOCK_SKEW_MS) {
                entries.remove(key)
                persistLocked()
                return null
            }
            return hit
        }
    }

    fun put(
        scope: String,
        language: String,
        inputFingerprint: String,
        text: String,
        tier: AiExecutionTier,
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val key = buildKey(scope, language, inputFingerprint)
        val now = clock()
        synchronized(lock) {
            pruneExpiredLocked(now)
            entries[key] = CachedAiSummary(text = clean, tier = tier, timestampMs = now)
            persistLocked()
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            prefs?.edit()?.remove(PREF_KEY)?.apply()
        }
    }

    fun size(): Int = synchronized(lock) { entries.size }

    private fun pruneExpiredLocked(now: Long) {
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next().value
            if (now - entry.timestampMs > ttlMs) it.remove()
        }
    }

    private fun loadFromPrefs() {
        val raw = prefs?.getString(PREF_KEY, null) ?: return
        val now = clock()
        runCatching {
            val arr = JSONArray(raw)
            synchronized(lock) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val key = obj.optString("k").takeIf { it.isNotBlank() } ?: continue
                    val text = obj.optString("t").takeIf { it.isNotBlank() } ?: continue
                    val ts = obj.optLong("ts", 0L)
                    if (ts <= 0L || now - ts > ttlMs) continue
                    val tier = AiExecutionTier.entries.firstOrNull { it.name == obj.optString("tier") }
                        ?: AiExecutionTier.ON_DEVICE_HEURISTIC
                    entries[key] = CachedAiSummary(text = text, tier = tier, timestampMs = ts)
                }
            }
        }
    }

    private fun persistLocked() {
        val sp = prefs ?: return
        val arr = JSONArray()
        entries.forEach { (k, v) ->
            arr.put(
                JSONObject()
                    .put("k", k)
                    .put("t", v.text)
                    .put("tier", v.tier.name)
                    .put("ts", v.timestampMs),
            )
        }
        sp.edit().putString(PREF_KEY, arr.toString()).apply()
    }

    companion object {
        const val DEFAULT_TTL_MS = 86_400_000L // 24 hours
        const val DEFAULT_MAX_ENTRIES = 64
        const val PREF_NAME = "faserf_on_device_ai_cache"
        private const val PREF_KEY = "entries_v1"
        private const val CLOCK_SKEW_MS = 60_000L

        fun fromContext(context: Context): OnDeviceSummaryCache = OnDeviceSummaryCache(
            prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE),
        )

        fun buildKey(scope: String, language: String, inputFingerprint: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$scope|$language|$inputFingerprint".toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }.take(32)
        }
    }
}
