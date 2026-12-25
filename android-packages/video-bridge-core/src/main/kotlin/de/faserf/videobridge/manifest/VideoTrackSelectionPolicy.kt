// SPDX-License-Identifier: MIT
package de.faserf.videobridge.manifest

import java.util.Locale

/**
 * Normalized video codec families used for deterministic DASH track prioritization.
 */
enum class VideoCodecFamily {
    AV1,
    VP9,
    H264,
    OTHER;

    companion object {
        fun detect(codecs: String?, mimeType: String? = null): VideoCodecFamily {
            val combined = "${codecs.orEmpty()} ${mimeType.orEmpty()}".lowercase(Locale.ROOT)
            return when {
                combined.contains("av01") || combined.contains("av1") -> AV1
                combined.contains("vp09") || combined.contains("vp9") -> VP9
                combined.contains("avc1") || combined.contains("avc3") || combined.contains("h264") -> H264
                else -> OTHER
            }
        }
    }
}

/**
 * Selection policy for filtering and sorting adaptive DASH video/audio streams.
 */
data class VideoTrackSelectionPolicy(
    val forceOriginalAudio: Boolean = true,
    val preferredAudioLanguages: List<String> = emptyList(),
    val codecPriority: List<VideoCodecFamily> = listOf(
        VideoCodecFamily.AV1,
        VideoCodecFamily.VP9,
        VideoCodecFamily.H264,
    ),
    val preferHdr: Boolean = true,
    val preferHighFrameRate: Boolean = true,
    val preferDrcFreeAudio: Boolean = true,
    val maxWidth: Int = Int.MAX_VALUE,
    val maxHeight: Int = 4320,
    val maxFps: Int = 60,
) {
    fun filterAndSortVideo(streams: List<DashVideoStream>): List<DashVideoStream> {
        val eligible = streams.filter { stream ->
            stream.width in 1..maxWidth &&
                stream.height in 1..maxHeight &&
                stream.fps in 1..maxFps
        }
        val pool = if (eligible.isNotEmpty()) eligible else streams
        return pool.sortedWith(
            compareByDescending<DashVideoStream> { it.height }
                .thenByDescending { it.width }
                .thenByDescending { if (preferHdr && it.colorInfo?.isHdr() == true) 1 else 0 }
                .thenByDescending { if (preferHighFrameRate && it.fps >= 48) 1 else 0 }
                .thenBy { codecRank(VideoCodecFamily.detect(it.codecs, it.mimeType)) }
                .thenByDescending { it.fps }
                .thenByDescending { it.bitrate },
        )
    }

    fun selectPreferredVideo(streams: List<DashVideoStream>): DashVideoStream? =
        filterAndSortVideo(streams).firstOrNull()

    fun sortAudio(streams: List<DashAudioStream>): List<DashAudioStream> {
        val normalizedPreferred = preferredAudioLanguages.map(::normalizeLanguage)
        return streams.sortedWith(
            compareByDescending<DashAudioStream> { if (forceOriginalAudio && it.isOriginal) 1 else 0 }
                .thenBy { languageRank(it.language, normalizedPreferred) }
                .thenByDescending { if (preferDrcFreeAudio && !it.isDrc) 1 else 0 }
                .thenBy { if (it.isDescriptive) 1 else 0 }
                .thenByDescending { it.channels }
                .thenByDescending { it.bitrate },
        )
    }

    fun selectPreferredAudio(streams: List<DashAudioStream>): DashAudioStream? =
        sortAudio(streams).firstOrNull()

    private fun codecRank(family: VideoCodecFamily): Int {
        val idx = codecPriority.indexOf(family)
        return if (idx >= 0) idx else codecPriority.size
    }

    private fun languageRank(language: String, preferred: List<String>): Int {
        if (preferred.isEmpty()) return 0
        val normalized = normalizeLanguage(language)
        val exact = preferred.indexOf(normalized)
        if (exact >= 0) return exact
        val base = normalized.substringBefore('-')
        val prefix = preferred.indexOfFirst { it.substringBefore('-') == base }
        return if (prefix >= 0) prefix else preferred.size
    }

    private fun normalizeLanguage(tag: String): String =
        tag.trim().lowercase(Locale.ROOT).replace('_', '-')
}
