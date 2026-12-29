// SPDX-License-Identifier: MIT
package de.faserf.mediacore.auth

/** Sync & display categories gated by [FreeTierContentPolicy]. */
enum class MediaContentCategory {
    MUSIC_TRACKS,
    ALBUMS_ARTISTS,
    PLAYLISTS,
    OPEN_RSS_PODCASTS,
    AUDIOBOOKS,
    PAID_PODCASTS,
    MEMBERS_ONLY,
    PAID_MOVIES_SHOWS,
    PREMIUM_ONLY_MIXES,
    ENHANCED_BITRATE,
}

/** Provider identifiers accepted by [FreeTierContentPolicy]. */
enum class PolicyProvider {
    SPOTIFY,
    YOUTUBE_MUSIC,
    YOUTUBE,
    JELLYFIN,
    RADIO,
    OTHER;

    companion object {
        fun fromRaw(raw: String?): PolicyProvider = when (raw?.trim()?.lowercase()) {
            "spotify" -> SPOTIFY
            "youtube_music", "ytmusic", "ytm" -> YOUTUBE_MUSIC
            "youtube", "yt" -> YOUTUBE
            "jellyfin", "emby" -> JELLYFIN
            "radio", "podcast", "rss" -> RADIO
            else -> OTHER
        }
    }
}

/**
 * Single source of truth for suppressing non-free / paid-only content during both
 * background sync and UI rendering when a Free account is active.
 */
object FreeTierContentPolicy {
    private val PAID_CATEGORIES = setOf(
        MediaContentCategory.AUDIOBOOKS,
        MediaContentCategory.PAID_PODCASTS,
        MediaContentCategory.MEMBERS_ONLY,
        MediaContentCategory.PAID_MOVIES_SHOWS,
        MediaContentCategory.PREMIUM_ONLY_MIXES,
        MediaContentCategory.ENHANCED_BITRATE,
    )

    private val SPOTIFY_FREE_SKIP_SEARCH_TYPES = setOf("audiobook", "audiobooks")

    /** Detects Spotify tier from Web API `/v1/me` `product` field (`premium`, `free`, `open`). */
    fun detectSpotifyTier(productRaw: String?): AccountTier = when (productRaw?.trim()?.lowercase()) {
        "premium", "duo", "family", "student" -> AccountTier.PREMIUM
        "free", "open" -> AccountTier.FREE
        else -> AccountTier.UNKNOWN
    }

    /** Detects YouTube / YT Music tier from account flags. */
    fun detectYouTubeTier(hasPremiumBadge: Boolean, isSignedIn: Boolean): AccountTier = when {
        !isSignedIn -> AccountTier.ANONYMOUS
        hasPremiumBadge -> AccountTier.PREMIUM
        else -> AccountTier.FREE
    }

    /**
     * Returns `false` when syncing [category] should be skipped completely for [tier].
     * Local/self-hosted providers (Jellyfin/Emby/Radio) are never gated.
     */
    fun shouldSyncCategory(
        provider: PolicyProvider,
        tier: AccountTier,
        category: MediaContentCategory,
        strictFreeTierFiltering: Boolean = true,
    ): Boolean {
        if (!strictFreeTierFiltering) return true
        if (provider == PolicyProvider.JELLYFIN || provider == PolicyProvider.RADIO) return true
        if (tier != AccountTier.FREE && tier != AccountTier.ANONYMOUS) return true
        return category !in PAID_CATEGORIES
    }

    /** Returns `false` when an individual catalog item requires payment/membership unavailable on Free. */
    fun shouldShowItem(
        provider: PolicyProvider,
        tier: AccountTier,
        isPaid: Boolean = false,
        isMembersOnly: Boolean = false,
        isAudiobook: Boolean = false,
        isGatedEpisode: Boolean = false,
        requiresPremium: Boolean = false,
        strictFreeTierFiltering: Boolean = true,
    ): Boolean {
        if (!strictFreeTierFiltering) return true
        if (provider == PolicyProvider.JELLYFIN || provider == PolicyProvider.RADIO) return true
        if (tier != AccountTier.FREE && tier != AccountTier.ANONYMOUS) return true
        return !(isPaid || isMembersOnly || isAudiobook || isGatedEpisode || requiresPremium)
    }

    /** Filters Spotify search `type` CSV parameter to omit paid-only types on Free accounts. */
    fun filterSpotifySearchTypes(rawTypes: List<String>, tier: AccountTier, strictFreeTierFiltering: Boolean = true): List<String> {
        if (!strictFreeTierFiltering || (tier != AccountTier.FREE && tier != AccountTier.ANONYMOUS)) return rawTypes
        return rawTypes.filterNot { it.trim().lowercase() in SPOTIFY_FREE_SKIP_SEARCH_TYPES }
    }

    /** Spotify Connect (`librespot`) requires a Spotify Premium account. */
    fun shouldEnableSpotifyConnectReceiver(spotifyTier: AccountTier): Boolean =
        spotifyTier == AccountTier.PREMIUM

    /** YouTube 1080p Enhanced Bitrate requires YouTube Premium. */
    fun shouldShowEnhancedBitrateBadge(youtubeTier: AccountTier): Boolean =
        youtubeTier == AccountTier.PREMIUM

    /** Human-readable tier badge text shared by Phone & TV Account screens. */
    fun badgeLabel(tier: AccountTier): String = when (tier) {
        AccountTier.PREMIUM -> "Premium"
        AccountTier.FREE -> "Free · Paid hidden"
        AccountTier.ANONYMOUS -> "Anonymous"
        AccountTier.UNKNOWN -> "Tier unknown"
    }
}
