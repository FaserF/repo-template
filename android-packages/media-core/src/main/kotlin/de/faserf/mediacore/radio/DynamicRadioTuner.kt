// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore.radio

enum class RadioVariety(val key: String, val label: String, val seedWeight: Float, val discoveryWeight: Float) {
    FAMILIAR("familiar", "Familiar", 0.85f, 0.15f),
    BLEND("blend", "Blend", 0.55f, 0.45f),
    DISCOVER("discover", "Discover", 0.25f, 0.75f),
    DEEP_CUTS("deep_cuts", "Deep Cuts", 0.20f, 0.80f),
    POPULAR("popular", "Popular", 0.65f, 0.35f),
}

enum class RadioMood(val key: String, val label: String) {
    ANY("any", "Any Mood"),
    UPBEAT("upbeat", "Upbeat"),
    CHILL("chill", "Chill"),
    FOCUS("focus", "Focus"),
    WORKOUT("workout", "Workout"),
    DOWNBEAT("downbeat", "Downbeat"),
    PARTY("party", "Party"),
}

data class RadioTunerConfig(
    val seedArtists: List<String>,
    val variety: RadioVariety = RadioVariety.BLEND,
    val mood: RadioMood = RadioMood.ANY,
    val limit: Int = 25,
) {
    val sanitizedSeeds: List<String>
        get() = seedArtists.map(String::trim).filter(String::isNotEmpty).distinctBy { it.lowercase() }.take(5)
}

data class RadioCandidate(
    val id: String,
    val title: String,
    val artist: String,
    val popularity01: Float = 0.5f,
    val tags: List<String> = emptyList(),
)

/**
 * Clean-room multi-artist seed radio tuner supporting variety profiles
 * (FAMILIAR, BLEND, DISCOVER, DEEP_CUTS, POPULAR) and mood modifiers.
 */
object DynamicRadioTuner {
    fun buildQueryParams(config: RadioTunerConfig): Map<String, String> {
        val params = linkedMapOf<String, String>(
            "variety" to config.variety.key,
            "limit" to config.limit.coerceIn(5, 100).toString(),
        )
        if (config.sanitizedSeeds.isNotEmpty()) {
            params["seeds"] = config.sanitizedSeeds.joinToString(",")
        }
        if (config.mood != RadioMood.ANY) {
            params["mood"] = config.mood.key
        }
        return params
    }

    /** Build a concise human-readable radio title from selected seeds and modifiers. */
    fun buildStationTitle(config: RadioTunerConfig): String {
        val seeds = config.sanitizedSeeds
        val base = when (seeds.size) {
            0 -> "Personal Radio"
            1 -> "${seeds[0]} Radio"
            2 -> "${seeds[0]} & ${seeds[1]} Mix"
            else -> "${seeds[0]}, ${seeds[1]} +${seeds.size - 2} Mix"
        }
        val moodSuffix = if (config.mood != RadioMood.ANY) " · ${config.mood.label}" else ""
        return "$base · ${config.variety.label}$moodSuffix"
    }

    /** Deterministically rank candidate tracks against a [RadioTunerConfig]. */
    fun rankCandidates(
        candidates: List<RadioCandidate>,
        config: RadioTunerConfig,
    ): List<RadioCandidate> {
        val seedSet = config.sanitizedSeeds.map { it.lowercase() }.toSet()
        val moodKey = config.mood.key
        val scored = candidates.mapIndexed { idx, c ->
            val isSeedArtist = seedSet.any { seed -> c.artist.lowercase().contains(seed) }
            val pop = c.popularity01.coerceIn(0f, 1f)
            val varietyScore = when (config.variety) {
                RadioVariety.FAMILIAR -> if (isSeedArtist) 1.0f else 0.2f
                RadioVariety.BLEND -> if (isSeedArtist) 0.7f else 0.5f
                RadioVariety.DISCOVER -> if (isSeedArtist) 0.25f else 0.9f
                RadioVariety.DEEP_CUTS -> (1f - pop) * 0.85f + if (isSeedArtist) 0.25f else 0.1f
                RadioVariety.POPULAR -> pop * 0.85f + if (isSeedArtist) 0.25f else 0.1f
            }
            val moodBonus = if (config.mood != RadioMood.ANY &&
                c.tags.any { it.lowercase().contains(moodKey) }
            ) 0.35f else 0f
            // Small deterministic tie-breaker to spread order across catalog
            val jitter = ((idx * 31) % 17) * 0.002f
            Triple(c, varietyScore + moodBonus + jitter, idx)
        }
        return scored
            .sortedByDescending { it.second }
            .take(config.limit.coerceIn(1, 100))
            .map { it.first }
    }
}
