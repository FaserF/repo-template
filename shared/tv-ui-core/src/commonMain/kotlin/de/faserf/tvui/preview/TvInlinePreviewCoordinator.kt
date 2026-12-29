// SPDX-License-Identifier: MIT
package de.faserf.tvui.preview

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Focus dwell timing preset before starting a muted inline TV preview. */
enum class TvPreviewDwellMode(val wireId: String) {
    FAST("fast"),
    NORMAL("normal"),
    RELAXED("relaxed"),
    ;

    fun heroDwellMs(): Long = when (this) {
        FAST -> 450L
        NORMAL -> 650L
        RELAXED -> 1000L
    }

    fun coverDwellMs(): Long = when (this) {
        FAST -> 650L
        NORMAL -> 900L
        RELAXED -> 1300L
    }

    companion object {
        fun fromWire(raw: String?): TvPreviewDwellMode {
            val normalized = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.wireId == normalized } ?: NORMAL
        }
    }
}

/** Visual surface hosting the active inline preview. */
enum class TvPreviewSurfaceKind {
    HERO_BANNER,
    SHELF_COVER,
}

/** Runtime configuration controlling inline TV preview eligibility and pacing. */
data class TvInlinePreviewConfig(
    val isTv: Boolean = false,
    val enabled: Boolean = false,
    val dwellMode: TvPreviewDwellMode = TvPreviewDwellMode.NORMAL,
    val maxHeight: Int = 720,
    val reducedMotion: Boolean = false,
    val lowPowerOrOledGuard: Boolean = false,
) {
    val canAutoPlay: Boolean
        get() = isTv && enabled && !lowPowerOrOledGuard
}

/**
 * Pure Kotlin mirror of `de.faserf.plugin.InlinePreviewSpec` so `shared/tv-ui-core`
 * remains dependency-free across Android TV and Desktop TV-mode.
 */
data class TvResolvedPreview(
    val streamUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val startPositionMs: Long = 0L,
    val isTrailer: Boolean = false,
    val suppressProgressReporting: Boolean = true,
    val fullscreenDeepLink: String = "",
    val handoffToken: String = "",
    val fallbackFrames: List<String> = emptyList(),
    val providerSlug: String = "",
) {
    companion object {
        fun fromSpecFields(
            streamUrl: String,
            headers: Map<String, String> = emptyMap(),
            startPositionMs: Long = 0L,
            isTrailer: Boolean = false,
            suppressProgressReporting: Boolean = true,
            fullscreenDeepLink: String = "",
            handoffToken: String = "",
            fallbackFrames: List<String> = emptyList(),
            providerSlug: String = "",
        ): TvResolvedPreview = TvResolvedPreview(
            streamUrl = streamUrl,
            headers = headers,
            startPositionMs = startPositionMs.coerceAtLeast(0L),
            isTrailer = isTrailer,
            suppressProgressReporting = suppressProgressReporting,
            fullscreenDeepLink = fullscreenDeepLink,
            handoffToken = handoffToken,
            fallbackFrames = fallbackFrames,
            providerSlug = providerSlug,
        )
    }
}

/** Immutable snapshot of the single active inline preview slot. */
data class TvActivePreviewState(
    val activeItemId: String? = null,
    val surfaceKind: TvPreviewSurfaceKind? = null,
    val streamUrl: String = "",
    val headers: Map<String, String> = emptyMap(),
    val startPositionMs: Long = 0L,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isTrailer: Boolean = false,
    val suppressProgressReporting: Boolean = true,
    val isBuffering: Boolean = false,
    val isPlaying: Boolean = false,
    val fallbackFrames: List<String> = emptyList(),
    val fullscreenDeepLink: String = "",
    val handoffToken: String = "",
) {
    val hasActiveStream: Boolean
        get() = activeItemId != null && streamUrl.isNotBlank()

    val progressFraction: Float
        get() = if (durationMs > 0L) {
            (currentPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

/**
 * Coordinates focus dwell, single-decoder ownership, overlay release, and playback handoff
 * for muted inline TV previews. Pure Kotlin + coroutines (safe for Android TV & Desktop).
 */
class TvInlinePreviewCoordinator(
    private val scope: CoroutineScope,
    initialConfig: TvInlinePreviewConfig = TvInlinePreviewConfig(),
) {
    private val _config = MutableStateFlow(initialConfig)
    private val _state = MutableStateFlow(TvActivePreviewState())
    val state: StateFlow<TvActivePreviewState> = _state.asStateFlow()

    private var pendingJob: Job? = null
    private var focusedItemId: String? = null
    private var focusGeneration: Long = 0L

    fun updateConfig(config: TvInlinePreviewConfig) {
        _config.value = config
        if (!config.canAutoPlay) {
            releaseAll()
        }
    }

    fun onItemFocused(
        itemId: String,
        surfaceKind: TvPreviewSurfaceKind,
        resolver: suspend () -> TvResolvedPreview?,
    ) {
        val current = _state.value
        if (
            focusedItemId == itemId &&
            current.activeItemId == itemId &&
            current.surfaceKind == surfaceKind &&
            current.hasActiveStream
        ) {
            return
        }

        cancelPending()
        focusedItemId = itemId
        val generation = ++focusGeneration

        // Single-decoder guarantee: focusing a different item immediately releases the previous one.
        if (current.activeItemId != itemId) {
            _state.value = TvActivePreviewState()
        }

        val configSnapshot = _config.value
        if (!configSnapshot.canAutoPlay) return

        val dwellMs = when (surfaceKind) {
            TvPreviewSurfaceKind.HERO_BANNER -> configSnapshot.dwellMode.heroDwellMs()
            TvPreviewSurfaceKind.SHELF_COVER -> configSnapshot.dwellMode.coverDwellMs()
        }

        pendingJob = scope.launch {
            delay(dwellMs)
            if (generation != focusGeneration || focusedItemId != itemId || !_config.value.canAutoPlay) {
                return@launch
            }
            val resolved = try {
                resolver()
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                null
            } ?: return@launch

            if (
                !isActive ||
                generation != focusGeneration ||
                focusedItemId != itemId ||
                !_config.value.canAutoPlay ||
                resolved.streamUrl.isBlank()
            ) {
                return@launch
            }

            val startPos = resolved.startPositionMs.coerceAtLeast(0L)
            _state.value = TvActivePreviewState(
                activeItemId = itemId,
                surfaceKind = surfaceKind,
                streamUrl = resolved.streamUrl,
                headers = resolved.headers,
                startPositionMs = startPos,
                currentPositionMs = startPos,
                durationMs = 0L,
                isTrailer = resolved.isTrailer,
                suppressProgressReporting = resolved.suppressProgressReporting,
                isBuffering = true,
                isPlaying = false,
                fallbackFrames = resolved.fallbackFrames,
                fullscreenDeepLink = resolved.fullscreenDeepLink,
                handoffToken = resolved.handoffToken,
            )
        }
    }

    fun onItemBlurred(itemId: String) {
        if (focusedItemId == itemId) {
            focusedItemId = null
            cancelPending()
            focusGeneration++
        }
        if (_state.value.activeItemId == itemId) {
            _state.value = TvActivePreviewState()
        }
    }

    fun onPlaybackPosition(
        itemId: String,
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        isBuffering: Boolean,
    ) {
        _state.update { cur ->
            if (cur.activeItemId != itemId) {
                cur
            } else {
                cur.copy(
                    currentPositionMs = positionMs.coerceAtLeast(0L),
                    durationMs = durationMs.coerceAtLeast(0L),
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
                )
            }
        }
    }

    fun onOverlayOrBackground() {
        releaseAll()
    }

    fun captureHandoffPositionMs(itemId: String): Long {
        val cur = _state.value
        return if (cur.activeItemId == itemId && !cur.isTrailer) {
            cur.currentPositionMs.coerceAtLeast(0L)
        } else {
            0L
        }
    }

    fun buildContinueDeepLink(
        baseDeepLink: String,
        itemId: String,
        fallbackResumeMs: Long = 0L,
    ): String {
        if (baseDeepLink.isBlank()) return baseDeepLink
        val cur = _state.value
        val handoffMs = if (cur.activeItemId == itemId && !cur.isTrailer) {
            val activePos = captureHandoffPositionMs(itemId)
            if (activePos > 0L) activePos else fallbackResumeMs
        } else {
            fallbackResumeMs
        }
        return if (handoffMs > 0L) {
            upsertQueryParam(baseDeepLink, "startMs", handoffMs.toString())
        } else {
            baseDeepLink
        }
    }

    private fun releaseAll() {
        focusedItemId = null
        cancelPending()
        focusGeneration++
        _state.value = TvActivePreviewState()
    }

    private fun cancelPending() {
        pendingJob?.cancel()
        pendingJob = null
    }
}

private fun upsertQueryParam(url: String, key: String, value: String): String {
    val hashIndex = url.indexOf('#')
    val withoutFragment = if (hashIndex >= 0) url.substring(0, hashIndex) else url
    val fragment = if (hashIndex >= 0) url.substring(hashIndex) else ""

    val queryIndex = withoutFragment.indexOf('?')
    if (queryIndex < 0) {
        return "$withoutFragment?$key=$value$fragment"
    }

    val base = withoutFragment.substring(0, queryIndex)
    val rawQuery = withoutFragment.substring(queryIndex + 1)
    val parts = rawQuery.split('&').filter { it.isNotEmpty() }
    var replaced = false
    val updated = parts.map { part ->
        val eqIndex = part.indexOf('=')
        val partKey = if (eqIndex >= 0) part.substring(0, eqIndex) else part
        if (partKey == key) {
            replaced = true
            "$key=$value"
        } else {
            part
        }
    }.toMutableList()
    if (!replaced) {
        updated.add("$key=$value")
    }
    return "$base?${updated.joinToString("&")}$fragment"
}
