// SPDX-License-Identifier: MIT
package de.faserf.shorts

/** Supported short-form video platforms. */
enum class ShortProvider(val id: String, val displayName: String) {
    YOUTUBE("youtube", "YouTube"),
    INSTAGRAM("instagram", "Reels"),
    TIKTOK("tiktok", "TikTok");

    companion object {
        fun fromId(raw: String?): ShortProvider? = when (raw?.trim()?.lowercase()) {
            "youtube", "yt", "youtube_shorts", "shorts" -> YOUTUBE
            "instagram", "ig", "reels", "instagram_reels" -> INSTAGRAM
            "tiktok", "tt" -> TIKTOK
            else -> null
        }
    }
}

/** Feed filter chip selection; [MIX] is the default unified feed. */
enum class ShortFeedFilter(val id: String) {
    MIX("mix"),
    YOUTUBE("youtube"),
    INSTAGRAM("instagram"),
    TIKTOK("tiktok");

    fun matches(provider: ShortProvider): Boolean =
        this == MIX || this.id == provider.id

    companion object {
        fun fromId(raw: String?): ShortFeedFilter = when (raw?.trim()?.lowercase()) {
            "youtube", "yt" -> YOUTUBE
            "instagram", "ig", "reels" -> INSTAGRAM
            "tiktok", "tt" -> TIKTOK
            else -> MIX
        }
    }
}

/** Honest playback strategy without bypassing logins or CAPTCHAs. */
enum class ShortPlaybackMode {
    NATIVE_MEDIA3,
    EMBEDDED_WEBVIEW,
    AUTH_REQUIRED,
}

/** Unified short-form video item across YouTube Shorts, Instagram Reels, and TikTok. */
data class ShortItem(
    val id: String,
    val provider: ShortProvider,
    val externalId: String,
    val canonicalUrl: String,
    val title: String,
    val description: String = "",
    val creatorId: String = "",
    val creatorName: String = "",
    val creatorAvatarUrl: String = "",
    val thumbnailUrl: String = "",
    val audioTrackId: String = "",
    val audioTrackTitle: String = "",
    val hashtags: List<String> = emptyList(),
    val durationSec: Int = 0,
    val likeCount: Long = -1L,
    val commentCount: Long = -1L,
    val viewCountText: String = "",
    val languageHint: String = "",
    val playbackMode: ShortPlaybackMode = ShortPlaybackMode.NATIVE_MEDIA3,
    val streamUrl: String = "",
    val hlsUrl: String = "",
    val dashMpdXml: String = "",
    val streamHeaders: Map<String, String> = emptyMap(),
    val webFallbackUrl: String = "",
    val commentsContinuation: String = "",
    val publishedEpochSec: Long = 0L,
    val statusReason: String = "",
) {
    val itemKey: String get() = "${provider.id}:$externalId"
    val isPlayableNatively: Boolean
        get() = playbackMode == ShortPlaybackMode.NATIVE_MEDIA3 &&
            (streamUrl.isNotBlank() || hlsUrl.isNotBlank() || dashMpdXml.isNotBlank())
}

/** Implicit + explicit user engagement signal driving local vector learning. */
data class ShortEngagementEvent(
    val item: ShortItem,
    val watchDurationMs: Long = 0L,
    val rewatchCount: Int = 0,
    val liked: Boolean = false,
    val disliked: Boolean = false,
    val saved: Boolean = false,
    val shared: Boolean = false,
    val lessLikeThis: Boolean = false,
    val blockedTopic: String? = null,
    val blockedCreator: Boolean = false,
    val timestampMs: Long = 0L,
)

/** Live authentication and reachability state for one short-form provider. */
data class ShortProviderStatus(
    val provider: ShortProvider,
    val authenticated: Boolean = false,
    val anonymousAvailable: Boolean = true,
    val requiresLoginChallenge: Boolean = false,
    val companionAvailable: Boolean = false,
    val statusMessage: String = "",
)

/** Topic entry surfaced in the transparent "My Algorithm" inspector. */
data class ShortTopicWeight(
    val topic: String,
    val weight: Float,
)

/** Creator entry surfaced in the transparent "My Algorithm" inspector. */
data class ShortCreatorWeight(
    val creatorId: String,
    val creatorName: String,
    val weight: Float,
)

/** Snapshot of the user's on-device (and optionally PG18-synced) personalization profile. */
data class ShortAlgorithmInspection(
    val totalSignals: Int,
    val topTopics: List<ShortTopicWeight>,
    val mutedTopics: List<ShortTopicWeight>,
    val topCreators: List<ShortCreatorWeight>,
    val blockedTopics: Set<String>,
    val blockedCreators: Set<String>,
)
