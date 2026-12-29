// SPDX-License-Identifier: MIT
package de.faserf.tvui.preview

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TvInlinePreviewCoordinatorTest {

    private fun enabledConfig(
        dwellMode: TvPreviewDwellMode = TvPreviewDwellMode.NORMAL,
        isTv: Boolean = true,
        enabled: Boolean = true,
        lowPowerOrOledGuard: Boolean = false,
    ) = TvInlinePreviewConfig(
        isTv = isTv,
        enabled = enabled,
        dwellMode = dwellMode,
        lowPowerOrOledGuard = lowPowerOrOledGuard,
    )

    private fun directPreview(
        streamUrl: String = "https://example.test/direct.m3u8",
        startPositionMs: Long = 5_000L,
        isTrailer: Boolean = false,
        headers: Map<String, String> = mapOf("Authorization" to "Bearer tok"),
        suppressProgressReporting: Boolean = true,
    ) = TvResolvedPreview.fromSpecFields(
        streamUrl = streamUrl,
        headers = headers,
        startPositionMs = startPositionMs,
        isTrailer = isTrailer,
        suppressProgressReporting = suppressProgressReporting,
        fullscreenDeepLink = "cevlon://play/item-1",
        handoffToken = "handoff-1",
        fallbackFrames = listOf("https://example.test/f1.jpg"),
        providerSlug = "jellyfin",
    )

    @Test
    fun dwellModeWireMappingAndTimings() {
        assertEquals(TvPreviewDwellMode.FAST, TvPreviewDwellMode.fromWire(" fast "))
        assertEquals(TvPreviewDwellMode.NORMAL, TvPreviewDwellMode.fromWire("NORMAL"))
        assertEquals(TvPreviewDwellMode.RELAXED, TvPreviewDwellMode.fromWire("relaxed"))
        assertEquals(TvPreviewDwellMode.NORMAL, TvPreviewDwellMode.fromWire(null))
        assertEquals(TvPreviewDwellMode.NORMAL, TvPreviewDwellMode.fromWire("unknown"))

        assertEquals(450L, TvPreviewDwellMode.FAST.heroDwellMs())
        assertEquals(650L, TvPreviewDwellMode.NORMAL.heroDwellMs())
        assertEquals(1000L, TvPreviewDwellMode.RELAXED.heroDwellMs())

        assertEquals(650L, TvPreviewDwellMode.FAST.coverDwellMs())
        assertEquals(900L, TvPreviewDwellMode.NORMAL.coverDwellMs())
        assertEquals(1300L, TvPreviewDwellMode.RELAXED.coverDwellMs())
    }

    @Test
    fun heroDwellActivatesOnlyAfterDelay() = runTest {
        val coordinator = TvInlinePreviewCoordinator(backgroundScope, enabledConfig(TvPreviewDwellMode.NORMAL))
        var resolvedCalls = 0

        coordinator.onItemFocused("item-1", TvPreviewSurfaceKind.HERO_BANNER) {
            resolvedCalls++
            directPreview()
        }

        advanceTimeBy(649L)
        runCurrent()
        assertEquals(0, resolvedCalls)
        assertNull(coordinator.state.value.activeItemId)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(1, resolvedCalls)
        val active = coordinator.state.value
        assertEquals("item-1", active.activeItemId)
        assertEquals(TvPreviewSurfaceKind.HERO_BANNER, active.surfaceKind)
        assertEquals("https://example.test/direct.m3u8", active.streamUrl)
        assertEquals(5_000L, active.startPositionMs)
        assertEquals(5_000L, active.currentPositionMs)
        assertTrue(active.isBuffering)
        assertFalse(active.isPlaying)
        assertTrue(active.suppressProgressReporting)
        assertEquals("Bearer tok", active.headers["Authorization"])
    }

    @Test
    fun coverDwellUsesCoverTiming() = runTest {
        val coordinator = TvInlinePreviewCoordinator(backgroundScope, enabledConfig(TvPreviewDwellMode.FAST))
        var resolvedCalls = 0

        coordinator.onItemFocused("cover-1", TvPreviewSurfaceKind.SHELF_COVER) {
            resolvedCalls++
            directPreview()
        }

        advanceTimeBy(649L)
        runCurrent()
        assertEquals(0, resolvedCalls)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(1, resolvedCalls)
        assertEquals("cover-1", coordinator.state.value.activeItemId)
        assertEquals(TvPreviewSurfaceKind.SHELF_COVER, coordinator.state.value.surfaceKind)
    }

    @Test
    fun singleDecoderGuaranteeReleasesPreviousActiveAndCancelsPending() = runTest {
        val coordinator = TvInlinePreviewCoordinator(backgroundScope, enabledConfig(TvPreviewDwellMode.FAST))
        val resolvedIds = mutableListOf<String>()

        coordinator.onItemFocused("item-a", TvPreviewSurfaceKind.HERO_BANNER) {
            resolvedIds += "item-a"
            directPreview(streamUrl = "https://example.test/a.m3u8")
        }
        advanceTimeBy(450L)
        runCurrent()
        assertEquals("item-a", coordinator.state.value.activeItemId)

        // Focusing item-b immediately releases item-a before item-b dwell completes.
        coordinator.onItemFocused("item-b", TvPreviewSurfaceKind.SHELF_COVER) {
            resolvedIds += "item-b"
            directPreview(streamUrl = "https://example.test/b.m3u8")
        }
        assertNull(coordinator.state.value.activeItemId)

        // Focusing item-c before item-b dwells cancels item-b.
        advanceTimeBy(300L)
        runCurrent()
        coordinator.onItemFocused("item-c", TvPreviewSurfaceKind.HERO_BANNER) {
            resolvedIds += "item-c"
            directPreview(streamUrl = "https://example.test/c.m3u8")
        }

        advanceTimeBy(450L)
        runCurrent()
        assertEquals(listOf("item-a", "item-c"), resolvedIds)
        assertEquals("item-c", coordinator.state.value.activeItemId)
    }

    @Test
    fun disabledOrLowPowerConfigBlocksAndReleasesImmediately() = runTest {
        val coordinator = TvInlinePreviewCoordinator(backgroundScope, enabledConfig(isTv = false))
        var resolvedCalls = 0
        coordinator.onItemFocused("item-1", TvPreviewSurfaceKind.HERO_BANNER) {
            resolvedCalls++
            directPreview()
        }
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(0, resolvedCalls)

        coordinator.updateConfig(enabledConfig(TvPreviewDwellMode.FAST))
        coordinator.onItemFocused("item-1", TvPreviewSurfaceKind.HERO_BANNER) {
            resolvedCalls++
            directPreview()
        }
        advanceTimeBy(450L)
        runCurrent()
        assertEquals("item-1", coordinator.state.value.activeItemId)

        coordinator.updateConfig(enabledConfig(TvPreviewDwellMode.FAST, lowPowerOrOledGuard = true))
        assertNull(coordinator.state.value.activeItemId)
    }

    @Test
    fun blurAndOverlayReleaseActivePreviewAndIgnoreStaleBlur() = runTest {
        val coordinator = TvInlinePreviewCoordinator(backgroundScope, enabledConfig(TvPreviewDwellMode.FAST))

        coordinator.onItemFocused("item-1", TvPreviewSurfaceKind.HERO_BANNER) { directPreview() }
        advanceTimeBy(450L)
        runCurrent()
        assertEquals("item-1", coordinator.state.value.activeItemId)

        // Stale blur for a different item must not stop item-1.
        coordinator.onItemBlurred("item-0")
        assertEquals("item-1", coordinator.state.value.activeItemId)

        coordinator.onItemBlurred("item-1")
        assertNull(coordinator.state.value.activeItemId)

        coordinator.onItemFocused("item-2", TvPreviewSurfaceKind.HERO_BANNER) { directPreview() }
        advanceTimeBy(200L)
        runCurrent()
        coordinator.onOverlayOrBackground()
        advanceTimeBy(1_000L)
        runCurrent()
        assertNull(coordinator.state.value.activeItemId)
    }

    @Test
    fun playbackPositionAndProgressFractionIgnoreNonActiveItems() = runTest {
        val coordinator = TvInlinePreviewCoordinator(backgroundScope, enabledConfig(TvPreviewDwellMode.FAST))
        coordinator.onItemFocused("item-1", TvPreviewSurfaceKind.HERO_BANNER) { directPreview(startPositionMs = 0L) }
        advanceTimeBy(450L)
        runCurrent()

        coordinator.onPlaybackPosition("other", positionMs = 99_000L, durationMs = 100_000L, isPlaying = true, isBuffering = false)
        assertEquals(0L, coordinator.state.value.currentPositionMs)
        assertFalse(coordinator.state.value.isPlaying)

        coordinator.onPlaybackPosition("item-1", positionMs = 25_000L, durationMs = 100_000L, isPlaying = true, isBuffering = false)
        assertEquals(25_000L, coordinator.state.value.currentPositionMs)
        assertEquals(100_000L, coordinator.state.value.durationMs)
        assertEquals(0.25f, coordinator.state.value.progressFraction, 0.0001f)
        assertTrue(coordinator.state.value.isPlaying)
        assertFalse(coordinator.state.value.isBuffering)
    }

    @Test
    fun handoffPositionAndDeepLinkRespectTrailerSemantics() = runTest {
        val coordinator = TvInlinePreviewCoordinator(backgroundScope, enabledConfig(TvPreviewDwellMode.FAST))

        // Direct stream advances handoff position and replaces existing startMs while preserving other params/fragment.
        coordinator.onItemFocused("movie-1", TvPreviewSurfaceKind.HERO_BANNER) {
            directPreview(startPositionMs = 10_000L, isTrailer = false)
        }
        advanceTimeBy(450L)
        runCurrent()
        coordinator.onPlaybackPosition("movie-1", positionMs = 42_500L, durationMs = 120_000L, isPlaying = true, isBuffering = false)

        assertEquals(42_500L, coordinator.captureHandoffPositionMs("movie-1"))
        assertEquals(0L, coordinator.captureHandoffPositionMs("other-movie"))
        assertEquals(
            "cevlon://play/movie-1?source=jellyfin&startMs=42500#main",
            coordinator.buildContinueDeepLink(
                baseDeepLink = "cevlon://play/movie-1?source=jellyfin&startMs=1000#main",
                itemId = "movie-1",
                fallbackResumeMs = 12_000L,
            ),
        )
        assertEquals(
            "cevlon://play/movie-1?startMs=42500",
            coordinator.buildContinueDeepLink("cevlon://play/movie-1", "movie-1"),
        )

        // Trailer stream must NEVER hand off its trailer position; fallbackResumeMs is preserved.
        coordinator.onItemFocused("movie-2", TvPreviewSurfaceKind.HERO_BANNER) {
            directPreview(startPositionMs = 0L, isTrailer = true)
        }
        advanceTimeBy(450L)
        runCurrent()
        coordinator.onPlaybackPosition("movie-2", positionMs = 33_000L, durationMs = 90_000L, isPlaying = true, isBuffering = false)

        assertEquals(0L, coordinator.captureHandoffPositionMs("movie-2"))
        assertEquals(
            "cevlon://play/movie-2?startMs=18000",
            coordinator.buildContinueDeepLink("cevlon://play/movie-2", "movie-2", fallbackResumeMs = 18_000L),
        )
        assertEquals(
            "cevlon://play/movie-2?startMs=9000",
            coordinator.buildContinueDeepLink("cevlon://play/movie-2?startMs=9000", "movie-2", fallbackResumeMs = 0L),
        )
        assertEquals("", coordinator.buildContinueDeepLink("", "movie-2", fallbackResumeMs = 18_000L))
    }

    @Test
    fun resolverFailureStaysIdleAndCancellationPropagates() = runTest {
        val coordinator = TvInlinePreviewCoordinator(backgroundScope, enabledConfig(TvPreviewDwellMode.FAST))
        coordinator.onItemFocused("bad", TvPreviewSurfaceKind.HERO_BANNER) {
            error("boom")
        }
        advanceTimeBy(450L)
        runCurrent()
        assertNull(coordinator.state.value.activeItemId)

        coordinator.onItemFocused("cancelled", TvPreviewSurfaceKind.HERO_BANNER) {
            throw CancellationException("stopped")
        }
        advanceTimeBy(450L)
        runCurrent()
        assertNull(coordinator.state.value.activeItemId)
    }
}
