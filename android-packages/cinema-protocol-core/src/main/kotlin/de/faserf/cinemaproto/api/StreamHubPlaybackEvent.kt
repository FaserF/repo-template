// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

/**
 * Monotonically sequenced cache/playback event emitted by `jellyfin-streamhub`
 * (`GET /StreamHub/Playback/Events?since=<seq>`).
 */
data class StreamHubPlaybackEvent(
    val seq: Long,
    val eventType: String,
    val cacheKey: String,
    val provider: String?,
    val episodeId: String?,
    val sizeBytes: Long,
    val timestampUtc: String?,
)
