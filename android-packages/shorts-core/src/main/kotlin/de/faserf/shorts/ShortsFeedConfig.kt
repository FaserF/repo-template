// SPDX-License-Identifier: MIT
package de.faserf.shorts

import org.json.JSONArray
import org.json.JSONObject

/** Per-provider operating mode configured by the user. */
enum class ShortsProviderMode(val id: String) {
    PUBLIC_NO_LOGIN("public_no_login"),
    SIGNED_IN("signed_in"),
    PWA_FALLBACK("pwa_fallback"),
    OFF("off");

    companion object {
        fun fromId(raw: String?): ShortsProviderMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: PUBLIC_NO_LOGIN
    }
}

/**
 * Persistent user configuration for the unified Shorts / Reels / TikTok feed.
 * Defaults to public zero-login native YouTube Shorts with balanced optional mix weights.
 */
data class ShortsFeedConfig(
    val providerModes: Map<ShortProvider, ShortsProviderMode> = defaultModes(),
    val mixWeights: Map<ShortProvider, Int> = defaultWeights(),
    val topicSeeds: List<String> = emptyList(),
    val blockedKeywords: Set<String> = emptySet(),
    val blockedCreators: Set<String> = emptySet(),
    val resetEpochMs: Long = 0L,
) {
    fun modeFor(provider: ShortProvider): ShortsProviderMode =
        providerModes[provider] ?: ShortsProviderMode.PUBLIC_NO_LOGIN

    fun isEnabled(provider: ShortProvider): Boolean =
        modeFor(provider) != ShortsProviderMode.OFF

    fun isNativeFeedEnabled(provider: ShortProvider): Boolean =
        modeFor(provider).let { it == ShortsProviderMode.PUBLIC_NO_LOGIN || it == ShortsProviderMode.SIGNED_IN }

    fun weightFor(provider: ShortProvider): Int =
        (mixWeights[provider] ?: 0).coerceIn(0, 100)

    fun toJson(): String {
        val modesObj = JSONObject()
        ShortProvider.entries.forEach { modesObj.put(it.id, modeFor(it).id) }
        val weightsObj = JSONObject()
        ShortProvider.entries.forEach { weightsObj.put(it.id, weightFor(it)) }
        return JSONObject()
            .put("provider_modes", modesObj)
            .put("mix_weights", weightsObj)
            .put("topic_seeds", JSONArray(topicSeeds.map { it.trim() }.filter { it.isNotEmpty() }))
            .put("blocked_keywords", JSONArray(blockedKeywords.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.sorted()))
            .put("blocked_creators", JSONArray(blockedCreators.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.sorted()))
            .put("reset_epoch_ms", resetEpochMs)
            .toString()
    }

    companion object {
        fun defaultModes(): Map<ShortProvider, ShortsProviderMode> = mapOf(
            ShortProvider.YOUTUBE to ShortsProviderMode.PUBLIC_NO_LOGIN,
            ShortProvider.INSTAGRAM to ShortsProviderMode.PUBLIC_NO_LOGIN,
            ShortProvider.TIKTOK to ShortsProviderMode.PUBLIC_NO_LOGIN,
        )

        fun defaultWeights(): Map<ShortProvider, Int> = mapOf(
            ShortProvider.YOUTUBE to 60,
            ShortProvider.INSTAGRAM to 20,
            ShortProvider.TIKTOK to 20,
        )

        fun fromJson(raw: String): ShortsFeedConfig {
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return ShortsFeedConfig()
            val modesObj = obj.optJSONObject("provider_modes")
            val modes = ShortProvider.entries.associateWith { p ->
                val rawMode = modesObj?.optString(p.id, "")?.takeIf { it.isNotBlank() }
                if (rawMode != null) ShortsProviderMode.fromId(rawMode) else ShortsProviderMode.PUBLIC_NO_LOGIN
            }
            val weightsObj = obj.optJSONObject("mix_weights")
            val defaults = defaultWeights()
            val weights = ShortProvider.entries.associateWith { p ->
                if (weightsObj != null && weightsObj.has(p.id)) {
                    weightsObj.optInt(p.id, defaults[p] ?: 0).coerceIn(0, 100)
                } else {
                    defaults[p] ?: 0
                }
            }
            return ShortsFeedConfig(
                providerModes = modes,
                mixWeights = weights,
                topicSeeds = obj.optJSONArray("topic_seeds").toStringList(),
                blockedKeywords = obj.optJSONArray("blocked_keywords").toLowerSet(),
                blockedCreators = obj.optJSONArray("blocked_creators").toLowerSet(),
                resetEpochMs = obj.optLong("reset_epoch_ms", 0L).coerceAtLeast(0L),
            )
        }

        private fun JSONArray?.toStringList(): List<String> =
            if (this == null) emptyList() else (0 until length())
                .mapNotNull { optString(it).trim().takeIf(String::isNotEmpty) }
                .distinct()

        private fun JSONArray?.toLowerSet(): Set<String> =
            if (this == null) emptySet() else (0 until length())
                .mapNotNull { optString(it).trim().lowercase().takeIf(String::isNotEmpty) }
                .toSet()
    }
}
