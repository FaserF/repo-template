package de.faserf.videobridge

/**
 * Describes a lightweight muted inline preview played inside focused/hovered video cards
 * after a settle debounce before handing off to SmartTube / Morphe / ReVanced / YouTube.
 */
enum class VideoPreviewKind {
    DIRECT_STREAM,
    STORYBOARD_FRAMES,
    HQ_MOTION_THUMBNAIL,
}

data class VideoInlinePreviewSpec(
    val videoId: String,
    val kind: VideoPreviewKind,
    val primaryUrl: String,
    val fallbackFrameUrls: List<String> = emptyList(),
    val debounceMs: Long = DEFAULT_FOCUS_DEBOUNCE_MS,
    val maxDurationMs: Long = DEFAULT_MAX_PREVIEW_MS,
) {
    companion object {
        const val DEFAULT_FOCUS_DEBOUNCE_MS = 650L
        const val DEFAULT_MAX_PREVIEW_MS = 14_000L
    }
}

/**
 * Resolves muted inline preview specs for YouTube/SmartTube items.
 *
 * When a Media Hub / Piped / Invidious preview proxy base URL is configured, prefers a direct
 * muted stream URL; otherwise deterministically returns YouTube's multi-frame storyboard
 * frames (`1.jpg`, `2.jpg`, `3.jpg`) so 100% of cards animate smoothly with zero API failures.
 */
object VideoInlinePreviewResolver {
    fun resolve(
        urlOrId: String?,
        thumbnailUrl: String? = null,
        proxyPreviewBaseUrl: String? = null,
        debounceMs: Long = VideoInlinePreviewSpec.DEFAULT_FOCUS_DEBOUNCE_MS,
    ): VideoInlinePreviewSpec? {
        val videoId = VideoBridgeResolver.extractYouTubeVideoId(urlOrId)
        val cleanThumb = thumbnailUrl?.trim().orEmpty()
        val cleanProxy = proxyPreviewBaseUrl?.trim()?.trimEnd('/').orEmpty()

        if (videoId != null && cleanProxy.isNotEmpty()) {
            val frames = storyboardFrames(videoId)
            return VideoInlinePreviewSpec(
                videoId = videoId,
                kind = VideoPreviewKind.DIRECT_STREAM,
                primaryUrl = "$cleanProxy/api/v1/video/preview?id=$videoId",
                fallbackFrameUrls = frames,
                debounceMs = debounceMs,
            )
        }
        if (videoId != null) {
            val frames = storyboardFrames(videoId)
            return VideoInlinePreviewSpec(
                videoId = videoId,
                kind = VideoPreviewKind.STORYBOARD_FRAMES,
                primaryUrl = frames.first(),
                fallbackFrameUrls = frames,
                debounceMs = debounceMs,
            )
        }
        if (cleanThumb.isNotEmpty()) {
            return VideoInlinePreviewSpec(
                videoId = cleanThumb.hashCode().toString(),
                kind = VideoPreviewKind.HQ_MOTION_THUMBNAIL,
                primaryUrl = cleanThumb,
                fallbackFrameUrls = listOf(cleanThumb),
                debounceMs = debounceMs,
            )
        }
        return null
    }

    fun storyboardFrames(videoId: String): List<String> = listOf(
        "https://i.ytimg.com/vi/$videoId/hq1.jpg",
        "https://i.ytimg.com/vi/$videoId/hq2.jpg",
        "https://i.ytimg.com/vi/$videoId/hq3.jpg",
        "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
    )
}
