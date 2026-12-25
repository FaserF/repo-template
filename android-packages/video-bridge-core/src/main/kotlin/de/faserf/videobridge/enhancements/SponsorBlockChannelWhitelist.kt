// SPDX-License-Identifier: MIT
package de.faserf.videobridge.enhancements

import java.util.Locale

/**
 * Evaluates whether SponsorBlock auto-skipping should be suppressed for a channel
 * (with optional per-category overrides).
 */
class SponsorBlockChannelWhitelist(
    initialChannelIds: Set<String> = emptySet(),
    initialChannelNames: Set<String> = emptySet(),
) {
    private val whitelistedIds = initialChannelIds.map(::normalize).filter { it.isNotEmpty() }.toMutableSet()
    private val whitelistedNames = initialChannelNames.map(::normalize).filter { it.isNotEmpty() }.toMutableSet()
    private val categoryOverrides = mutableMapOf<String, MutableSet<SponsorBlockCategory>>()

    fun addChannel(channelId: String? = null, channelName: String? = null) {
        channelId?.let(::normalize)?.takeIf { it.isNotEmpty() }?.let(whitelistedIds::add)
        channelName?.let(::normalize)?.takeIf { it.isNotEmpty() }?.let(whitelistedNames::add)
    }

    fun removeChannel(channelId: String? = null, channelName: String? = null) {
        channelId?.let(::normalize)?.let(whitelistedIds::remove)
        channelName?.let(::normalize)?.let(whitelistedNames::remove)
    }

    fun allowCategoryForChannel(channelKey: String, category: SponsorBlockCategory) {
        val key = normalize(channelKey)
        if (key.isEmpty()) return
        categoryOverrides.getOrPut(key) { mutableSetOf() }.add(category)
    }

    fun isWhitelisted(channelId: String? = null, channelName: String? = null): Boolean {
        val normId = channelId?.let(::normalize).orEmpty()
        val normName = channelName?.let(::normalize).orEmpty()
        return (normId.isNotEmpty() && normId in whitelistedIds) ||
            (normName.isNotEmpty() && normName in whitelistedNames)
    }

    fun shouldSkip(
        channelId: String? = null,
        channelName: String? = null,
        category: SponsorBlockCategory,
    ): Boolean {
        val normId = channelId?.let(::normalize).orEmpty()
        val normName = channelName?.let(::normalize).orEmpty()
        if (isWhitelisted(normId, normName)) return false
        val idOverride = if (normId.isNotEmpty()) categoryOverrides[normId] else null
        val nameOverride = if (normName.isNotEmpty()) categoryOverrides[normName] else null
        if (idOverride != null && category in idOverride) return false
        if (nameOverride != null && category in nameOverride) return false
        return true
    }

    fun snapshotChannelIds(): Set<String> = whitelistedIds.toSet()

    fun snapshotChannelNames(): Set<String> = whitelistedNames.toSet()

    private fun normalize(value: String): String =
        value.trim().removePrefix("@").lowercase(Locale.ROOT)
}
