// SPDX-License-Identifier: MIT
package de.faserf.recommendation

/**
 * Canonical genre mapping, German normalization, noise-genre checks, franchise keys,
 * and anime heuristics aligned with `shared/recommendation-spec/recommendation-spec.json`.
 */
object RecommendationGenreHelpers {
    private val BRACKET_METADATA_REGEX =
        Regex("""\s*\[(tmdbid|tvdbid|imdbid|embymovie|embyseries)-[^\]]+]""", RegexOption.IGNORE_CASE)
    private val TRAILING_BRACKET_REGEX = Regex("""\s*\[[^\]]+]\s*$""")
    private val YEAR_PAREN_REGEX = Regex("""\s*\(\d{4}\)\s*""")
    private val NON_ALNUM_REGEX = Regex("""[^a-z0-9]+""")
    private val NUMERIC_ONLY_REGEX = Regex("""^\d{3,}$""")
    private val FRANCHISE_SUFFIX_REGEX =
        Regex("""\s+(kai|one pace|season\s*\d+|part\s*\d+|movie\s*\d*|0)$""", RegexOption.IGNORE_CASE)

    /**
     * Standard TMDB movie and TV genre IDs mapped to canonical English names.
     */
    val TMDB_GENRE_MAP: Map<Int, String> = mapOf(
        28 to "Action",
        12 to "Adventure",
        16 to "Animation",
        35 to "Comedy",
        80 to "Crime",
        99 to "Documentary",
        18 to "Drama",
        10751 to "Family",
        14 to "Fantasy",
        36 to "History",
        27 to "Horror",
        10402 to "Music",
        9648 to "Mystery",
        10749 to "Romance",
        878 to "Science Fiction",
        10770 to "TV Movie",
        53 to "Thriller",
        10752 to "War",
        37 to "Western",
        10759 to "Action & Adventure",
        10762 to "Kids",
        10763 to "News",
        10764 to "Reality",
        10765 to "Sci-Fi & Fantasy",
        10766 to "Soap",
        10767 to "Talk",
        10768 to "War & Politics",
    )

    private val NOISE_GENRE_SET: Set<String> = DEFAULT_NOISE_GENRES.map { it.lowercase() }.toSet()

    fun mapTmdbGenreIds(genreIds: Collection<Int>?): List<String> {
        if (genreIds.isNullOrEmpty()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (id in genreIds) {
            TMDB_GENRE_MAP[id]?.let { seen.add(it) }
        }
        return seen.toList()
    }

    /**
     * Expands German and combined TMDB genre labels into canonical English genre tokens.
     */
    fun expandCanonicalGenres(genres: Iterable<String>?): List<String> {
        if (genres == null) return emptyList()
        val result = LinkedHashSet<String>()
        for (raw in genres) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            when (trimmed.lowercase()) {
                "krimi" -> result.add("Crime")
                "sci-fi" -> result.add("Science Fiction")
                "sci-fi & fantasy" -> {
                    result.add("Science Fiction")
                    result.add("Fantasy")
                }
                "action & adventure" -> {
                    result.add("Action")
                    result.add("Adventure")
                }
                "war & politics" -> {
                    result.add("War")
                    result.add("Drama")
                }
                else -> result.add(trimmed)
            }
        }
        return result.toList()
    }

    fun isNoiseGenre(genre: String?): Boolean =
        !genre.isNullOrBlank() && genre.trim().lowercase() in NOISE_GENRE_SET

    fun hasNoiseGenre(
        genres: Collection<String>?,
        excludedGenres: Collection<String> = DEFAULT_NOISE_GENRES,
    ): Boolean {
        if (genres.isNullOrEmpty() || excludedGenres.isEmpty()) return false
        val excludedSet = excludedGenres.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (excludedSet.isEmpty()) return false
        for (raw in genres) {
            if (raw.trim().lowercase() in excludedSet) return true
        }
        return expandCanonicalGenres(genres).any { it.lowercase() in excludedSet }
    }

    fun hasExcludedTag(itemTags: Collection<String>?, excludedTags: Collection<String>?): Boolean {
        if (itemTags.isNullOrEmpty() || excludedTags.isNullOrEmpty()) return false
        val excludedSet = excludedTags.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (excludedSet.isEmpty()) return false
        return itemTags.any { it.trim().lowercase() in excludedSet }
    }

    fun cleanDisplayTitle(title: String?): String =
        title?.replace(BRACKET_METADATA_REGEX, "")?.trim().orEmpty()

    fun isJunkTitle(title: String?): Boolean {
        val cleaned = cleanDisplayTitle(title)
        return cleaned.length < 2 || NUMERIC_ONLY_REGEX.matches(cleaned)
    }

    fun normalizeTitleKey(title: String?): String {
        if (title.isNullOrBlank()) return ""
        val clean = cleanDisplayTitle(title).replace(YEAR_PAREN_REGEX, "")
        return clean.lowercase().replace(NON_ALNUM_REGEX, " ").trim()
    }

    fun stripFranchiseSuffix(title: String?): String {
        if (title.isNullOrBlank()) return ""
        var cleaned = cleanDisplayTitle(title)
            .replace(TRAILING_BRACKET_REGEX, "")
            .replace(YEAR_PAREN_REGEX, " ")
            .trim()
        val colonIdx = cleaned.indexOf(':')
        if (colonIdx > 3) {
            cleaned = cleaned.substring(0, colonIdx).trim()
        }
        val dashIdx = cleaned.indexOf(" -")
        if (dashIdx > 4) {
            cleaned = cleaned.substring(0, dashIdx).trim()
        }
        return cleaned.replace(FRANCHISE_SUFFIX_REGEX, "").trim()
    }

    fun normalizeFranchiseKey(title: String?): String =
        normalizeTitleKey(stripFranchiseSuffix(title))

    fun isSeriesMediaType(mediaType: String?): Boolean {
        val norm = mediaType?.trim()?.lowercase().orEmpty()
        return norm != "movie"
    }

    /**
     * Heuristic anime classifier aligned with Jellyfin StreamHub.
     */
    fun isLikelyAnime(
        genres: Collection<String>?,
        originalLanguage: String? = null,
        path: String? = null,
        source: String? = null,
    ): Boolean {
        val src = source?.trim()?.lowercase()
        if (src == "jikan" || src == "consumet") return true
        if (!path.isNullOrBlank() && path.contains("anime", ignoreCase = true)) return true
        if (genres != null && genres.any { it.equals("Anime", ignoreCase = true) }) return true
        return originalLanguage.equals("ja", ignoreCase = true) &&
            genres != null &&
            genres.any { it.equals("Animation", ignoreCase = true) }
    }
}
