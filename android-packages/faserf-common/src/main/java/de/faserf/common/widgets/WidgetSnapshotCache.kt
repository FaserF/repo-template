// SPDX-License-Identifier: MIT
package de.faserf.common.widgets

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Disk-backed JSON cache for [WidgetSnapshot] entries shared across TV, Phone,
 * and Android OS Glance AppWidgets for instant warm-start rendering.
 */
object WidgetSnapshotCache {
    private const val PREFS_NAME = "faserf_widget_snapshot_cache_v1"
    private const val KEY_LAST_REFRESH_MS = "last_refresh_epoch_ms"
    private const val KEY_PREFIX = "snap_"

    fun loadAll(
        context: Context,
        nowEpochMs: Long = System.currentTimeMillis(),
        staleAfterMs: Long = WidgetDesignSpec.STALE_THRESHOLD_MS,
    ): Map<WidgetSnapshotId, WidgetSnapshot> {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val out = LinkedHashMap<WidgetSnapshotId, WidgetSnapshot>()
        for (id in WidgetSnapshotId.entries) {
            val raw = sp.getString(KEY_PREFIX + id.name, null) ?: continue
            val parsed = decodeSnapshot(raw, id) ?: continue
            val stale = parsed.updatedAtEpochMs > 0L && (nowEpochMs - parsed.updatedAtEpochMs) > staleAfterMs
            out[id] = parsed.copy(isStale = stale)
        }
        return out
    }

    fun load(
        context: Context,
        id: WidgetSnapshotId,
        nowEpochMs: Long = System.currentTimeMillis(),
        staleAfterMs: Long = WidgetDesignSpec.STALE_THRESHOLD_MS,
    ): WidgetSnapshot? {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_PREFIX + id.name, null) ?: return null
        val parsed = decodeSnapshot(raw, id) ?: return null
        val stale = parsed.updatedAtEpochMs > 0L && (nowEpochMs - parsed.updatedAtEpochMs) > staleAfterMs
        return parsed.copy(isStale = stale)
    }

    fun saveAll(
        context: Context,
        snapshots: Map<WidgetSnapshotId, WidgetSnapshot>,
        refreshedAtEpochMs: Long = System.currentTimeMillis(),
    ) {
        if (snapshots.isEmpty()) return
        val editor = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        for ((id, snap) in snapshots) {
            editor.putString(KEY_PREFIX + id.name, encodeSnapshot(snap))
        }
        editor.putLong(KEY_LAST_REFRESH_MS, refreshedAtEpochMs)
        editor.apply()
    }

    fun save(context: Context, snapshot: WidgetSnapshot) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PREFIX + snapshot.id.name, encodeSnapshot(snapshot))
            .apply()
    }

    fun lastRefreshEpochMs(context: Context): Long =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_REFRESH_MS, 0L)

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    internal fun encodeSnapshot(snap: WidgetSnapshot): String {
        val obj = JSONObject()
            .put("id", snap.id.name)
            .put("title", snap.title)
            .put("headline", snap.headline)
            .put("subtitle", snap.subtitle)
            .put("badge", snap.badge)
            .put("heroValue", snap.heroValue)
            .put("health", snap.health.name)
            .put("updatedAtEpochMs", snap.updatedAtEpochMs)
            .put("isConfigured", snap.isConfigured)
            .put("errorReason", snap.errorReason)
            .put("cachedFallback", snap.cachedFallback)
            .put("category", snap.category.name)
            .put("defaultSpan", snap.defaultSpan.name)
        if (snap.progressPercent != null) obj.put("progressPercent", snap.progressPercent)

        val metricsArr = JSONArray()
        for (m in snap.metrics) {
            metricsArr.put(
                JSONObject()
                    .put("label", m.label)
                    .put("value", m.value)
                    .put("isAlert", m.isAlert),
            )
        }
        obj.put("metrics", metricsArr)

        val actionsArr = JSONArray()
        for (a in snap.actions) {
            actionsArr.put(
                JSONObject()
                    .put("id", a.id)
                    .put("label", a.label)
                    .put("iconKey", a.iconKey)
                    .put("isPrimary", a.isPrimary),
            )
        }
        obj.put("actions", actionsArr)

        val extrasArr = JSONArray()
        snap.extraLines.forEach { extrasArr.put(it) }
        obj.put("extraLines", extrasArr)
        return obj.toString()
    }

    internal fun decodeSnapshot(json: String, fallbackId: WidgetSnapshotId? = null): WidgetSnapshot? =
        runCatching {
            val obj = JSONObject(json)
            val id = WidgetSnapshotId.entries.firstOrNull { it.name == obj.optString("id") }
                ?: fallbackId ?: return null
            val health = WidgetHealth.entries.firstOrNull { it.name == obj.optString("health") }
                ?: WidgetHealth.OFFLINE
            val category = WidgetCategory.entries.firstOrNull { it.name == obj.optString("category") }
                ?: WidgetCategory.INTEGRATIONS
            val defaultSpan = WidgetSpanHint.entries.firstOrNull { it.name == obj.optString("defaultSpan") }
                ?: WidgetSpanHint.COMPACT

            val metricsArr = obj.optJSONArray("metrics") ?: JSONArray()
            val metrics = buildList {
                for (i in 0 until metricsArr.length()) {
                    val m = metricsArr.optJSONObject(i) ?: continue
                    add(WidgetMetric(m.optString("label"), m.optString("value"), m.optBoolean("isAlert", false)))
                }
            }

            val actionsArr = obj.optJSONArray("actions") ?: JSONArray()
            val actions = buildList {
                for (i in 0 until actionsArr.length()) {
                    val a = actionsArr.optJSONObject(i) ?: continue
                    add(
                        WidgetActionSpec(
                            id = a.optString("id"),
                            label = a.optString("label"),
                            iconKey = a.optString("iconKey"),
                            isPrimary = a.optBoolean("isPrimary", false),
                        ),
                    )
                }
            }

            val extrasArr = obj.optJSONArray("extraLines") ?: JSONArray()
            val extras = buildList {
                for (i in 0 until extrasArr.length()) {
                    extrasArr.optString(i).takeIf(String::isNotBlank)?.let(::add)
                }
            }

            WidgetSnapshot(
                id = id,
                title = obj.optString("title"),
                headline = obj.optString("headline"),
                subtitle = obj.optString("subtitle"),
                badge = obj.optString("badge"),
                heroValue = obj.optString("heroValue"),
                metrics = metrics,
                actions = actions,
                health = health,
                updatedAtEpochMs = obj.optLong("updatedAtEpochMs", 0L),
                isConfigured = obj.optBoolean("isConfigured", true),
                errorReason = obj.optString("errorReason", ""),
                cachedFallback = obj.optBoolean("cachedFallback", false),
                progressPercent = if (obj.has("progressPercent")) obj.optInt("progressPercent") else null,
                extraLines = extras,
                category = category,
                defaultSpan = defaultSpan,
            )
        }.getOrNull()
}
