// SPDX-License-Identifier: MIT
package de.faserf.common.startup

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import org.json.JSONObject
import java.io.File

/**
 * Persisted sub-tab and scroll position for restoring where the user left off within a session timeout.
 */
data class SessionTabState(
    val tabKey: String,
    val scrollIndex: Int = 0,
    val scrollOffset: Int = 0,
    val savedAtMs: Long = 0L,
)

/**
 * Thin wrapper around [ColdStartSnapshotStore] that restores a screen's last active sub-tab and
 * scroll offset while fresh (`age <= timeoutMs`), otherwise falling back to [defaultTabKey].
 */
class SessionMemoryStore(
    dir: File,
    key: String,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    constructor(
        context: Context,
        key: String,
    ) : this(
        dir = File(context.applicationContext.filesDir, ColdStartSnapshotStore.DIR_NAME),
        key = key,
    )

    private val store = ColdStartSnapshotStore(
        dir = dir,
        key = key,
        schemaVersion = 1,
        maxAgeMs = MAX_SUPPORTED_AGE_MS,
        nowMs = nowMs,
        encode = { state ->
            JSONObject()
                .put(FIELD_TAB, state.tabKey)
                .put(FIELD_INDEX, state.scrollIndex.coerceAtLeast(0))
                .put(FIELD_OFFSET, state.scrollOffset.coerceAtLeast(0))
                .put(FIELD_SAVED_AT, state.savedAtMs)
                .toString()
        },
        decode = { raw ->
            val obj = JSONObject(raw)
            val tab = obj.optString(FIELD_TAB, "").trim()
            if (tab.isEmpty()) return@ColdStartSnapshotStore null
            SessionTabState(
                tabKey = tab,
                scrollIndex = obj.optInt(FIELD_INDEX, 0).coerceAtLeast(0),
                scrollOffset = obj.optInt(FIELD_OFFSET, 0).coerceAtLeast(0),
                savedAtMs = obj.optLong(FIELD_SAVED_AT, 0L),
            )
        },
    )

    fun save(tabKey: String, scrollIndex: Int = 0, scrollOffset: Int = 0) {
        val state = SessionTabState(
            tabKey = tabKey,
            scrollIndex = scrollIndex.coerceAtLeast(0),
            scrollOffset = scrollOffset.coerceAtLeast(0),
            savedAtMs = nowMs(),
        )
        store.writeBlocking(state)
    }

    fun saveAsync(scope: CoroutineScope, tabKey: String, scrollIndex: Int = 0, scrollOffset: Int = 0) {
        val state = SessionTabState(
            tabKey = tabKey,
            scrollIndex = scrollIndex.coerceAtLeast(0),
            scrollOffset = scrollOffset.coerceAtLeast(0),
            savedAtMs = nowMs(),
        )
        store.writeAsync(scope, state)
    }

    fun restoreIfFresh(timeoutMs: Long, defaultTabKey: String): SessionTabState {
        val snap = store.readBlocking(allowStale = true) ?: return SessionTabState(defaultTabKey)
        val savedAt = snap.value.savedAtMs.takeIf { it > 0L } ?: snap.savedAtMs
        val age = nowMs() - savedAt
        if (timeoutMs <= 0L || savedAt <= 0L || age < 0L || age > timeoutMs) {
            return SessionTabState(defaultTabKey)
        }
        return snap.value.copy(savedAtMs = savedAt)
    }

    fun clear() = store.clear()

    companion object {
        private const val FIELD_TAB = "tab"
        private const val FIELD_INDEX = "idx"
        private const val FIELD_OFFSET = "off"
        private const val FIELD_SAVED_AT = "at"
        private const val MAX_SUPPORTED_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    }
}
