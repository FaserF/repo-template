// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

/**
 * Migration, title-repair, shadowing, and retirement rules applied inside
 * [TvHomeChannelsCodec.resolveEffectiveChannels] so the main codec file stays concise.
 */
internal object TvHomeChannelMigrations {
    private val STALE_GENERIC_TITLES = setOf("cevlon", "smart home launcher", "smart home", "launcher", "")

    private val RETIRED_PLUGIN_PREFIXES = listOf(
        "streaming-hub:continue_watching",
        "streaming-hub:trending_all",
        "streaming-hub:disney_plus_picks",
        "streaming-hub:netflix_picks",
        "streaming-hub:prime_video_picks",
        "streaming-hub:",
    )

    private val TITLE_TO_BUILTIN_ROW: List<Pair<String, String>> = listOf(
        "continue watching" to "continue_watching",
        "smart feed" to "smart_feed",
        "smart home feed" to "smart_feed",
        "jellyfin" to "jellyfin_recs",
        "seerr" to "seerr_trending",
        "subscriptions" to "video_subscriptions",
        "video picks" to "video_recommended",
        "recommended · video" to "video_recommended",
        "music" to "music_continue",
    )

    fun isRetiredPluginShelf(rawShelfId: String): Boolean {
        val norm = rawShelfId.trim().lowercase()
        return RETIRED_PLUGIN_PREFIXES.any { norm == it || norm.startsWith(it) }
    }

    fun isStaleGenericTitle(title: String): Boolean =
        title.trim().lowercase() in STALE_GENERIC_TITLES

    fun inferBuiltinRowForOwnPreview(ch: TvHomeChannelConfig): String? {
        TvHomeChannelsCodec.OWN_PREVIEW_TO_BUILTIN_ROW[ch.previewInternalProviderId]?.let { return it }
        val lower = ch.customTitle.trim().lowercase()
        return TITLE_TO_BUILTIN_ROW.firstOrNull { (token, _) -> lower.contains(token) }?.second
    }

    fun repairAndPruneSaved(
        saved: List<TvHomeChannelConfig>,
        previewById: Map<Long, Triple<Long, String, String>>,
        internalProviderIdsByChannelId: Map<Long, String>,
        pluginTitleById: Map<String, String>,
        ownPackageName: String,
    ): MutableList<TvHomeChannelConfig> {
        val builtInIds = saved.filter { it.kind == TvChannelKind.BUILTIN }.mapTo(HashSet()) { it.id }
            .ifEmpty { TvHomeChannelsCodec.DEFAULT_BUILTIN_ORDER.toHashSet() }
        val out = mutableListOf<TvHomeChannelConfig>()
        for (ch in saved) {
            if (ch.kind == TvChannelKind.PLUGIN_SHELF) {
                val rawId = ch.pluginShelfId.ifBlank { ch.id.removePrefix("plugin:") }
                if (isRetiredPluginShelf(rawId)) continue
                out.add(
                    ch.copy(
                        pluginShelfId = rawId,
                        customTitle = ch.customTitle.ifBlank { pluginTitleById[rawId].orEmpty() },
                    ),
                )
            } else if (ch.kind == TvChannelKind.PREVIEW_CHANNEL && ch.previewChannelId != null) {
                val meta = previewById[ch.previewChannelId]
                val pkg = ch.previewPackageName.ifBlank { meta?.third.orEmpty() }
                val provId = ch.previewInternalProviderId.ifBlank { internalProviderIdsByChannelId[ch.previewChannelId].orEmpty() }
                val liveName = meta?.second.orEmpty()
                val repairedTitle = if (isStaleGenericTitle(ch.customTitle) && liveName.isNotBlank() && !isStaleGenericTitle(liveName)) {
                    liveName
                } else {
                    ch.customTitle
                }
                val updated = ch.copy(
                    customTitle = repairedTitle,
                    previewPackageName = pkg,
                    previewInternalProviderId = provId,
                )
                val isOwn = TvHomeChannelsCodec.isOwnPreviewPackage(pkg, provId, ownPackageName)
                val mappedBuiltin = if (isOwn) inferBuiltinRowForOwnPreview(updated) else null
                val hideOwnDuplicate = isOwn && (mappedBuiltin == null || mappedBuiltin in builtInIds || isStaleGenericTitle(updated.customTitle))
                out.add(if (hideOwnDuplicate && updated.visible) updated.copy(visible = false) else updated)
            } else {
                out.add(ch)
            }
        }
        return out
    }

    fun shouldAutoShowNewPreview(
        pkg: String,
        provId: String,
        ownPackageName: String,
        channelsHiddenLegacy: Boolean,
        disableThirdPartyPreviewsByDefault: Boolean,
    ): Boolean {
        if (channelsHiddenLegacy) return false
        if (ownPackageName.isNotBlank() && TvHomeChannelsCodec.isOwnPreviewPackage(pkg, provId, ownPackageName)) {
            // Own native preview channels are published for external TV launchers; Cevlon renders built-in rows.
            return false
        }
        return !disableThirdPartyPreviewsByDefault
    }
}
