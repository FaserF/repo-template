// SPDX-License-Identifier: MIT
package de.faserf.designsystem.channels

/**
 * Shared Projectivity-level display rules for Android TV preview channels and Continue Watching cards.
 */
enum class TvChannelCardAspectRatio(val wire: String, val ratio: Float, val label: String) {
    AUTO("auto", 16f / 9f, "Auto"),
    LANDSCAPE_16_9("16:9", 16f / 9f, "16:9"),
    POSTER_2_3("2:3", 2f / 3f, "2:3 Poster"),
    SQUARE_1_1("1:1", 1f, "1:1 Square"),
    ;

    fun resolvedRatio(sourceKind: String = "", isMusicChannel: Boolean = false): Float = when (this) {
        AUTO -> if (isMusicChannel || sourceKind.equals("music", ignoreCase = true)) 1f else 16f / 9f
        LANDSCAPE_16_9 -> 16f / 9f
        POSTER_2_3 -> 2f / 3f
        SQUARE_1_1 -> 1f
    }

    fun prefersPoster(): Boolean = this == POSTER_2_3

    companion object {
        fun fromWire(raw: String): TvChannelCardAspectRatio =
            entries.firstOrNull { it.wire.equals(raw.trim(), ignoreCase = true) } ?: AUTO
    }
}

object TvChannelDisplayRules {
    private val KNOWN_PACKAGE_LABELS: Map<String, String> = mapOf(
        "tv.emby.embyatv" to "Emby",
        "org.jellyfin.androidtv" to "Jellyfin",
        "org.smarttube.stable" to "SmartTube",
        "com.teamsmarttube.videomanager.tv" to "SmartTube",
        "com.netflix.ninja" to "Netflix",
        "com.netflix.ninja.clone" to "Netflix",
        "com.disney.disneyplus" to "Disney+",
        "com.amazon.amazonvideo.livingroom" to "Prime Video",
        "com.amazon.amazonvideo.livingroom.mod" to "Prime Video",
        "com.spotify.tv.android" to "Spotify",
        "com.zdf.android.mediathek" to "ZDF",
        "de.swr.avp.ard.tv" to "ARD",
        "de.prosiebensat1digital.seventv" to "Joyn",
        "de.prosiebensat1digital.seventv.tv" to "Joyn",
        "de.joyn.android.tv" to "Joyn",
        "de.rtli.tvnow" to "RTL+",
        "com.wow.tv" to "WOW",
        "de.sky.online" to "WOW",
        "tv.twitch.android.app" to "Twitch",
        "com.soundcloud.android" to "SoundCloud",
        "com.google.android.youtube.tv" to "YouTube",
        "com.google.android.youtube.tvmusic" to "YouTube Music",
    )

    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val PACKAGE_LIKE = Regex("^[a-z0-9_]+(\\.[a-z0-9_]+){2,}$", RegexOption.IGNORE_CASE)

    /**
     * Resolves an official human-readable Android TV app label without blindly mangling
     * identifiers like `de.prosiebensat1digital.seventv` into `"Seven"`.
     */
    fun resolveOfficialTvAppLabel(pkg: String, systemAppLabel: String? = null): String {
        val cleanPkg = pkg.trim()
        val lowerPkg = cleanPkg.lowercase()
        KNOWN_PACKAGE_LABELS[lowerPkg]?.let { return it }
        val sys = systemAppLabel?.trim().orEmpty()
        if (sys.isNotBlank() && !PACKAGE_LIKE.matches(sys) && !sys.equals(cleanPkg, ignoreCase = true)) {
            return sys
        }
        val tail = cleanPkg.substringAfterLast('.')
        return tail
            .replace(Regex("(?i)(androidtv|livingroom|mediathek)$"), "")
            .replace(Regex("(?i)(?<!seven)atv$"), "")
            .replace('_', ' ')
            .trim()
            .replaceFirstChar { it.uppercase() }
            .ifBlank { tail.replaceFirstChar { it.uppercase() } }
    }

    /**
     * Suppresses redundant source/channel pill badges on covers when:
     * - Overlay is explicitly disabled for the channel
     * - Card sits inside a single-app preview channel row (same package)
     * - Channel title already matches or names the source (e.g., `"ZDF"` in `"ZDF Mediathek"`)
     * - Item title already contains the source as a standalone word (e.g., `"ZDF heute journal"`)
     */
    fun shouldShowSourceBadge(
        sourceLabel: String,
        channelTitle: String = "",
        itemTitle: String = "",
        itemPackage: String = "",
        channelPackage: String = "",
        showSourceBadge: Boolean = true,
    ): Boolean {
        if (!showSourceBadge) return false
        val normSource = normalize(sourceLabel)
        if (normSource.isEmpty()) return false
        if (channelPackage.isNotBlank() && itemPackage.isNotBlank() &&
            channelPackage.equals(itemPackage, ignoreCase = true)
        ) {
            return false
        }
        val normChannel = normalize(channelTitle)
        if (normChannel.isNotEmpty() && (normChannel == normSource || containsToken(channelTitle, sourceLabel))) {
            return false
        }
        if (itemTitle.isNotBlank() && containsToken(itemTitle, sourceLabel)) {
            return false
        }
        return true
    }

    private fun normalize(raw: String): String =
        raw.trim().lowercase().replace(NON_ALNUM, "")

    private fun containsToken(haystack: String, needle: String): Boolean {
        val cleanNeedle = needle.trim()
        if (cleanNeedle.length < 2) return false
        val pattern = Regex("(?i)(^|[^a-z0-9])${Regex.escape(cleanNeedle)}([^a-z0-9]|$)")
        return pattern.containsMatchIn(haystack)
    }
}
