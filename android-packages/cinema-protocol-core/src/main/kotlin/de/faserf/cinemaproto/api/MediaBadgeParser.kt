// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

/**
 * Clean-room codec, resolution, HDR/Dolby Vision, and immersive audio badge parser
 * driven by standard MediaBrowser `MediaSource` / `MediaStream` metadata.
 */
object MediaBadgeParser {
    private val DV_PROFILE_REGEX = Regex("""(?i)(?:profile\s*|dvhe\.0?|dvh1\.0?|dvav\.0?)(\d{1,2})""")

    fun parse(source: MediaSource?): MediaBadges {
        if (source == null) return MediaBadges()
        val video = source.streams.firstOrNull { it.type.equals("Video", ignoreCase = true) }
        val audio = source.streams
            .filter { it.type.equals("Audio", ignoreCase = true) }
            .sortedByDescending { it.isDefault }
            .firstOrNull()
        return parse(
            container = source.container,
            video = video,
            audio = audio,
        )
    }

    fun parse(
        container: String?,
        video: MediaStream?,
        audio: MediaStream?,
    ): MediaBadges {
        val resolution = resolveResolutionLabel(video?.width, video?.height)
        val videoCodec = normalizeVideoCodec(video?.codec)
        val bitDepth = video?.bitDepth
        val (hdrLabel, hasDv, dvProfile) = resolveHdrInfo(video)
        val audioCodec = normalizeAudioCodec(audio)
        val channelsLabel = resolveChannelLabel(audio?.channels, audio?.channelLayout)
        val hasAtmos = detectAtmos(audio)
        val hasDtsX = detectDtsX(audio)
        val hasLossless = detectLosslessAudio(audio)

        val labels = buildList {
            resolution?.let(::add)
            hdrLabel?.let(::add)
            videoCodec?.let(::add)
            if (bitDepth != null && bitDepth >= 10) add("${bitDepth}-bit")
            when {
                hasAtmos -> add("Dolby Atmos")
                hasDtsX -> add("DTS:X")
                audioCodec != null -> add(audioCodec)
            }
            channelsLabel?.let(::add)
            container?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let(::add)
        }.distinct()

        return MediaBadges(
            resolutionLabel = resolution,
            videoCodec = videoCodec,
            bitDepth = bitDepth,
            hdrLabel = hdrLabel,
            hasDolbyVision = hasDv,
            dolbyVisionProfile = dvProfile,
            audioCodec = audioCodec,
            audioChannelsLabel = channelsLabel,
            hasAtmos = hasAtmos,
            hasDtsX = hasDtsX,
            hasLosslessAudio = hasLossless,
            container = container?.trim()?.uppercase()?.ifEmpty { null },
            labels = labels,
        )
    }

    internal fun resolveResolutionLabel(width: Int?, height: Int?): String? {
        val w = width ?: 0
        val h = height ?: 0
        return when {
            w >= 7000 || h >= 4000 -> "8K"
            w >= 3600 || h >= 2000 -> "4K"
            w >= 2400 || h >= 1350 -> "1440p"
            w >= 1800 || h >= 1000 -> "1080p"
            w >= 1200 || h >= 680 -> "720p"
            w >= 800 || h >= 460 -> "480p"
            h > 0 -> "${h}p"
            else -> null
        }
    }

    private fun normalizeVideoCodec(codec: String?): String? = when (codec?.trim()?.lowercase()) {
        "hevc", "h265", "x265" -> "HEVC"
        "h264", "avc", "x264" -> "H.264"
        "av1" -> "AV1"
        "vp9" -> "VP9"
        "mpeg2video", "mpeg2" -> "MPEG-2"
        "vc1" -> "VC-1"
        null, "" -> null
        else -> codec.trim().uppercase()
    }

    private fun resolveHdrInfo(video: MediaStream?): Triple<String?, Boolean, Int?> {
        if (video == null) return Triple(null, false, null)
        val range = video.videoRange.orEmpty()
        val rangeType = video.videoRangeType.orEmpty()
        val dvTitle = video.videoDoViTitle.orEmpty()
        val display = video.displayTitle.orEmpty()
        val combined = "$range $rangeType $dvTitle $display".lowercase()

        val hasDv = dvTitle.isNotBlank() ||
            video.dvProfile != null ||
            combined.contains("dovi") ||
            combined.contains("dolby vision") ||
            combined.contains("dvhe") ||
            combined.contains("dvh1")

        val dvProfile = if (hasDv) {
            video.dvProfile ?: DV_PROFILE_REGEX.find("$dvTitle $display $rangeType")
                ?.groupValues?.getOrNull(1)?.toIntOrNull()
        } else {
            null
        }

        val hasHdr10Plus = combined.contains("hdr10+") || combined.contains("hdr10plus")
        val hasHdr10 = combined.contains("hdr10")
        val hasHlg = combined.contains("hlg")
        val isGenericHdr = range.equals("HDR", ignoreCase = true) || combined.contains("pq")

        val label = when {
            hasDv && hasHdr10Plus -> if (dvProfile != null) "DV P$dvProfile / HDR10+" else "DV / HDR10+"
            hasDv && hasHdr10 -> if (dvProfile != null) "DV P$dvProfile / HDR10" else "DV / HDR10"
            hasDv -> if (dvProfile != null) "Dolby Vision P$dvProfile" else "Dolby Vision"
            hasHdr10Plus -> "HDR10+"
            hasHdr10 -> "HDR10"
            hasHlg -> "HLG"
            isGenericHdr -> "HDR"
            else -> null
        }
        return Triple(label, hasDv, dvProfile)
    }

    private fun normalizeAudioCodec(audio: MediaStream?): String? {
        if (audio == null) return null
        val codec = audio.codec?.trim()?.lowercase().orEmpty()
        val profile = audio.profile?.trim()?.lowercase().orEmpty()
        return when {
            codec == "truehd" -> "TrueHD"
            codec == "eac3" || codec == "ec-3" -> "EAC3"
            codec == "ac3" -> "AC3"
            codec == "dts" && (profile.contains("hd ma") || profile.contains("ma")) -> "DTS-HD MA"
            codec == "dts" && profile.contains("hd") -> "DTS-HD"
            codec == "dts" -> "DTS"
            codec == "flac" -> "FLAC"
            codec == "alac" -> "ALAC"
            codec == "aac" -> "AAC"
            codec == "opus" -> "Opus"
            codec == "mp3" -> "MP3"
            codec.startsWith("pcm") -> "PCM"
            codec.isNotEmpty() -> codec.uppercase()
            else -> null
        }
    }

    private fun resolveChannelLabel(channels: Int?, layout: String?): String? {
        val cleanLayout = layout?.trim().orEmpty()
        if (cleanLayout.matches(Regex("""^\d\.\d$"""))) return cleanLayout
        return when (channels) {
            8 -> "7.1"
            6 -> "5.1"
            5 -> "5.0"
            3 -> "2.1"
            2 -> "2.0"
            1 -> "1.0"
            else -> channels?.takeIf { it > 0 }?.let { "${it}ch" }
        }
    }

    private fun detectAtmos(audio: MediaStream?): Boolean {
        if (audio == null) return false
        val hay = "${audio.title.orEmpty()} ${audio.displayTitle.orEmpty()} ${audio.profile.orEmpty()}".lowercase()
        return hay.contains("atmos")
    }

    private fun detectDtsX(audio: MediaStream?): Boolean {
        if (audio == null) return false
        val hay = "${audio.title.orEmpty()} ${audio.displayTitle.orEmpty()} ${audio.profile.orEmpty()}".lowercase()
        return hay.contains("dts:x") || hay.contains("dts-x") || hay.contains("dtsx")
    }

    private fun detectLosslessAudio(audio: MediaStream?): Boolean {
        if (audio == null) return false
        val codec = audio.codec?.trim()?.lowercase().orEmpty()
        val profile = audio.profile?.trim()?.lowercase().orEmpty()
        return codec == "truehd" ||
            codec == "flac" ||
            codec == "alac" ||
            codec.startsWith("pcm") ||
            (codec == "dts" && profile.contains("ma"))
    }
}
