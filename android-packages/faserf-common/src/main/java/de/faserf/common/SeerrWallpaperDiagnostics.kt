package de.faserf.common

import org.json.JSONObject

/**
 * Lightweight diagnostics and bounded retry policy for [SeerrWallpaperEngine]
 * so empty carousels expose their root cause and recover after boot/VPN delays.
 */
object SeerrWallpaperDiagnostics {
    @Volatile
    var lastSource: String = ""
        private set

    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    var lastFetchAtMs: Long = 0L
        private set

    fun recordSuccess(source: String, nowMs: Long = System.currentTimeMillis()) {
        lastSource = source
        lastError = ""
        lastFetchAtMs = nowMs
    }

    fun recordError(source: String, error: String, nowMs: Long = System.currentTimeMillis()) {
        lastSource = source
        lastError = error.take(180)
        lastFetchAtMs = nowMs
    }

    fun reset() {
        lastSource = ""
        lastError = ""
        lastFetchAtMs = 0L
    }

    /** Exponential backoff capped at 60s for retrying empty recommendation fetches. */
    fun retryDelayMs(attempt: Int): Long = when {
        attempt <= 0 -> 15_000L
        attempt == 1 -> 30_000L
        else -> 60_000L
    }

    fun shouldRetryAfterEmpty(recAvailable: Boolean, itemCount: Int): Boolean =
        recAvailable && itemCount == 0

    fun toJson(cachedItems: List<SeerrWallpaperItem> = SeerrWallpaperEngine.peekCached()): JSONObject =
        JSONObject()
            .put("seerr_items_count", cachedItems.size)
            .put("seerr_last_source", lastSource)
            .put("seerr_last_error", lastError)
            .put("seerr_top_title", cachedItems.firstOrNull()?.title.orEmpty())
}
