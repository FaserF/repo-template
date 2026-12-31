// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto

import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.offline.EpisodeSyncCandidate
import de.faserf.cinemaproto.offline.OfflineDownloadState
import de.faserf.cinemaproto.offline.OfflineMediaRecord
import de.faserf.cinemaproto.offline.ShowSyncRule
import de.faserf.cinemaproto.offline.SyncRuleEvaluator
import de.faserf.cinemaproto.offline.WatchedOutboxEntry
import de.faserf.cinemaproto.settings.AudioChannelLimit
import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.cinemaproto.settings.DeepLinkPlayMode
import de.faserf.cinemaproto.settings.DolbyVisionP7Mode
import de.faserf.cinemaproto.settings.FaserfDeepLink
import de.faserf.cinemaproto.settings.FaserfDeepLinks
import de.faserf.cinemaproto.settings.HwDecodeMode
import de.faserf.cinemaproto.settings.PlaybackEngine
import de.faserf.cinemaproto.settings.ScopedTrackMemoryStore
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.cinemaproto.settings.SkipSegmentMode
import de.faserf.cinemaproto.settings.SubtitleAnchor
import de.faserf.cinemaproto.settings.SubtitleAssOverride
import de.faserf.cinemaproto.settings.TrackMemoryEntry
import de.faserf.cinemaproto.settings.TrackMemoryScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsDeepLinksOfflineTest {
    @Test
    fun `cinema settings round-trips all fields through json and clamps ranges`() {
        val original = CinemaSettings(
            playbackEngine = PlaybackEngine.MPV,
            mpvCustomConfig = "profile=high-quality\ndither-depth=auto",
            shaderPreset = ShaderPreset.ANIME4K_HQ,
            hwDecodeMode = HwDecodeMode.MEDIACODEC_COPY,
            bufferDurationSeconds = 60,
            bufferMaxSizeMb = 256,
            autoPipOnLeave = false,
            autoFrameRate = true,
            matchDisplayResolution = true,
            hdmiSwitchDelayMs = 2000,
            dolbyVisionEnabled = true,
            dolbyVisionP7Mode = DolbyVisionP7Mode.CONVERT_TO_P81,
            hdrToSdrToneMapping = true,
            audioPassthroughEnabled = true,
            audioChannelLimit = AudioChannelLimit.SURROUND_5_1,
            centerChannelBoostDb = 4.5,
            maxVolumePercent = 180,
            defaultQualityPreset = StreamQualityPreset.Q_4K_40M,
            cellularQualityPreset = StreamQualityPreset.Q_480P_1_5M,
            musicBitratePreset = MusicBitratePreset.KBPS_320,
            subtitleAssOverride = SubtitleAssOverride.FORCE,
            subtitleRenderScale = 0.85,
            subtitleFontSize = 52,
            subtitleBorderWidth = 3.0,
            subtitlePositionPercent = 92,
            subtitleAnchor = SubtitleAnchor.BOTTOM,
            skipIntroMode = SkipSegmentMode.AUTO_SKIP,
            skipCreditsMode = SkipSegmentMode.PROMPT,
            seekForwardSeconds = 45,
            seekBackwardSeconds = 15,
            trackMemoryScope = TrackMemoryScope.PER_ITEM,
        )
        val exported = original.exportJson()
        val imported = CinemaSettings.importJson(exported)
        assertEquals(original, imported)

        val clamped = CinemaSettings.importJson("""{"maxVolumePercent":999,"subtitleRenderScale":0.1,"futureFlag":true}""")
        assertEquals(200, clamped.maxVolumePercent)
        assertEquals(0.5, clamped.subtitleRenderScale, 0.001)
    }

    @Test
    fun `scoped track memory honors item over series precedence and round-trips json`() {
        val store = ScopedTrackMemoryStore()
        store.remember(
            scope = TrackMemoryScope.PER_SERIES,
            serverId = "s1",
            itemId = "ep1",
            seriesId = "ser1",
            entry = TrackMemoryEntry(audioLanguage = "jpn", subtitleLanguage = "eng", subtitlesEnabled = true, playbackSpeed = 1.0),
        )
        store.remember(
            scope = TrackMemoryScope.PER_ITEM,
            serverId = "s1",
            itemId = "ep2",
            seriesId = "ser1",
            entry = TrackMemoryEntry(audioLanguage = "eng", subtitlesEnabled = false, playbackSpeed = 1.25, shaderPreset = ShaderPreset.ARTCNN_C4F16),
        )

        val restored = ScopedTrackMemoryStore.fromJsonString(store.toJsonString())
        assertEquals("jpn", restored.resolve(TrackMemoryScope.PER_SERIES, "s1", "ep3", "ser1")?.audioLanguage)
        assertEquals(1.25, restored.resolve(TrackMemoryScope.PER_SERIES, "s1", "ep2", "ser1")?.playbackSpeed)
        assertNull(restored.resolve(TrackMemoryScope.OFF, "s1", "ep2", "ser1"))
    }

    @Test
    fun `faserf deep links parse and build cinema and music uris`() {
        val play = FaserfDeepLink.CinemaPlay(
            tmdbId = "438631",
            profile = "home",
            mode = DeepLinkPlayMode.NEXT,
            startMs = 12_000L,
        )
        val built = FaserfDeepLinks.build(play)
        assertTrue(built.startsWith("faserf-app://cinema/play?"))
        assertEquals(play, FaserfDeepLinks.parse(built))

        val live = FaserfDeepLinks.parse("faserf-app://cinema/live?channel=ch-7&number=7&profile=living")
        assertTrue(live is FaserfDeepLink.CinemaLive)
        assertEquals("ch-7", (live as FaserfDeepLink.CinemaLive).channelId)

        val music = FaserfDeepLinks.parse("faserf-app://music/play?id=alb-5&mode=shuffle&server=s1")
        assertEquals(
            FaserfDeepLink.MusicPlay(itemId = "alb-5", mode = DeepLinkPlayMode.SHUFFLE, serverId = "s1"),
            music,
        )
        assertEquals(
            music,
            FaserfDeepLinks.parse("cevlon://music/play?id=alb-5&mode=shuffle&server=s1"),
        )
        assertEquals(
            music,
            FaserfDeepLinks.parse("smarthome-launcher://music/play?id=alb-5&mode=shuffle&server=s1"),
        )
        assertNull(FaserfDeepLinks.parse("https://example.com/not-a-deeplink"))

        assertEquals(FaserfDeepLink.Store(), FaserfDeepLinks.parse("faserf-app://store"))
        assertEquals("faserf-app://store", FaserfDeepLinks.build(FaserfDeepLink.Store()))
        assertEquals(FaserfDeepLink.Store(tab = "official"), FaserfDeepLinks.parse("faserf-app://store/official"))
        assertEquals(FaserfDeepLink.Store(tab = "studio"), FaserfDeepLinks.parse("faserf-app://store?tab=studio"))
        assertEquals("faserf-app://store/github", FaserfDeepLinks.build(FaserfDeepLink.Store(tab = "github")))
        assertEquals(FaserfDeepLink.Store(tab = "official", pluginSlug = "homeassistant"), FaserfDeepLinks.parse("faserf-app://store/plugin/homeassistant"))
        assertEquals(
            FaserfDeepLink.Store(tab = "github", installRepoUrl = "https://github.com/example/my-plugin"),
            FaserfDeepLinks.parse("faserf-app://store/install-repo?url=https%3A%2F%2Fgithub.com%2Fexample%2Fmy-plugin"),
        )

        val videoPlay = FaserfDeepLinks.parse("faserf-app://video/play?videoId=dQw4w9WgXcQ&startMs=15000")
        assertEquals(FaserfDeepLink.VideoPlay(videoId = "dQw4w9WgXcQ", startMs = 15_000L), videoPlay)
        assertEquals("faserf-app://video/play?videoId=dQw4w9WgXcQ&startMs=15000", FaserfDeepLinks.build(videoPlay!!))

        val findroid = FaserfDeepLinks.buildExternalJellyfinItemSpec("dev.jdtech.jellyfin", "https://jf.example", "abc123", 4000L)
        assertEquals("findroid://item/abc123", findroid.dataUri)
        assertEquals("abc123", findroid.stringExtras["ItemId"])
        assertEquals("40000000", findroid.stringExtras["StartPositionTicks"])
    }

    @Test
    fun `sync rule evaluator respects includeSpecials, unwatched count, pruning, and outbox merging`() {
        val episodes = listOf(
            EpisodeSyncCandidate("sp1", "ser1", "s1", seasonNumber = 0, episodeNumber = 1, played = false),
            EpisodeSyncCandidate("e1", "ser1", "s1", seasonNumber = 1, episodeNumber = 1, played = true),
            EpisodeSyncCandidate("e2", "ser1", "s1", seasonNumber = 1, episodeNumber = 2, played = false),
            EpisodeSyncCandidate("e3", "ser1", "s1", seasonNumber = 1, episodeNumber = 3, played = false),
            EpisodeSyncCandidate("e4", "ser1", "s1", seasonNumber = 1, episodeNumber = 4, played = false),
        )
        val existing = listOf(
            OfflineMediaRecord("e1", "ser1", "s1", OfflineDownloadState.COMPLETED),
            OfflineMediaRecord("e2", "ser1", "s1", OfflineDownloadState.COMPLETED),
        )
        val ruleNoSpecials = ShowSyncRule("ser1", "s1", targetUnwatchedCount = 2, includeSpecials = false)
        val plan1 = SyncRuleEvaluator.evaluateShowRule(ruleNoSpecials, episodes, existing)
        assertEquals(listOf("e1"), plan1.toRemoveItemIds)
        assertEquals(listOf("e3"), plan1.toDownload.map { it.itemId })

        val ruleWithSpecials = ruleNoSpecials.copy(targetUnwatchedCount = 4, includeSpecials = true)
        val plan2 = SyncRuleEvaluator.evaluateShowRule(ruleWithSpecials, episodes, existing)
        assertEquals(listOf("e3", "e4", "sp1"), plan2.toDownload.map { it.itemId })

        val q1 = SyncRuleEvaluator.enqueueWatchedMutation(
            emptyList(),
            WatchedOutboxEntry("o1", "s1", "e2", played = false, positionMs = 5000L, updatedAtEpochMs = 100L),
        )
        val q2 = SyncRuleEvaluator.enqueueWatchedMutation(
            q1,
            WatchedOutboxEntry("o2", "s1", "e2", played = true, positionMs = 9000L, updatedAtEpochMs = 200L),
        )
        assertEquals(1, q2.size)
        assertEquals(true, q2.single().played)
        assertEquals(0L, q2.single().positionMs)
        val afterDrop = SyncRuleEvaluator.recordAttemptFailure(q2, "o2", maxAttempts = 1)
        assertTrue(afterDrop.isEmpty())
    }
}
