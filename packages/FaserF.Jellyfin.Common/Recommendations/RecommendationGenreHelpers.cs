using System.Text.RegularExpressions;

namespace FaserF.Jellyfin.Common.Recommendations;

/// <summary>
/// Genre normalization, TMDb ID mapping, title/franchise key normalization, anime detection,
/// and case-insensitive tag exclusion helpers from Recommendation Spec v2.0.
/// </summary>
public static partial class RecommendationGenreHelpers
{
    public static readonly IReadOnlyDictionary<int, string> TmdbGenreMap = new Dictionary<int, string>
    {
        [28] = "Action",
        [12] = "Adventure",
        [16] = "Animation",
        [35] = "Comedy",
        [80] = "Crime",
        [99] = "Documentary",
        [18] = "Drama",
        [10751] = "Family",
        [14] = "Fantasy",
        [36] = "History",
        [27] = "Horror",
        [10402] = "Music",
        [9648] = "Mystery",
        [10749] = "Romance",
        [878] = "Science Fiction",
        [10770] = "TV Movie",
        [53] = "Thriller",
        [10752] = "War",
        [37] = "Western",
        [10759] = "Action & Adventure",
        [10762] = "Kids",
        [10763] = "News",
        [10764] = "Reality",
        [10765] = "Sci-Fi & Fantasy",
        [10766] = "Soap",
        [10767] = "Talk",
        [10768] = "War & Politics",
    };

    public static readonly IReadOnlyDictionary<string, IReadOnlyList<string>> GenreNormalization =
        new Dictionary<string, IReadOnlyList<string>>(StringComparer.OrdinalIgnoreCase)
        {
            ["Krimi"] = ["Crime"],
            ["Sci-Fi"] = ["Science Fiction"],
            ["Sci-Fi & Fantasy"] = ["Science Fiction", "Fantasy"],
            ["Action & Adventure"] = ["Action", "Adventure"],
            ["War & Politics"] = ["War", "Drama"],
        };

    public static readonly IReadOnlySet<string> DefaultNoiseGenres = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
    {
        "News",
        "Talk",
        "Reality",
        "Soap",
        "Kids",
        "Variety",
        "Game Show",
        "Documentary",
    };

    [GeneratedRegex(@"\s*\[(?:tmdbid|tvdbid|imdbid|embymovie|embyseries)-[^\]]+\]", RegexOptions.IgnoreCase)]
    private static partial Regex BracketMetadataRegex();

    [GeneratedRegex(@"\s*[(\[]\s*(?:19|20)\d{2}\s*[)\]]\s*")]
    private static partial Regex TrailingYearRegex();

    [GeneratedRegex(@"\s*[-–—:]\s*(?:season|staffel|part|vol(?:ume)?|arc|book|chapter|movie|film|ova|special)\s*\d*.*$", RegexOptions.IgnoreCase)]
    private static partial Regex SeasonSuffixRegex();

    [GeneratedRegex(@"\s+(?:kai|one\s+pace|season\s*\d+|staffel\s*\d+|s\s*\d+|part\s*\d+|movie\s*\d*|0)\s*$", RegexOptions.IgnoreCase)]
    private static partial Regex TrailingSeasonRegex();

    [GeneratedRegex(@"[^\p{L}\p{N}\s]+")]
    private static partial Regex PunctuationRegex();

    [GeneratedRegex(@"^\d{3,}$")]
    private static partial Regex NumericOnlyRegex();

    [GeneratedRegex(@"\s+")]
    private static partial Regex WhitespaceRegex();

    /// <summary>Maps a TMDb integer genre ID to its canonical genre names.</summary>
    public static IReadOnlyList<string> NormalizeTmdbGenreId(int genreId) =>
        TmdbGenreMap.TryGetValue(genreId, out var name) ? NormalizeGenre(name) : [];

    /// <summary>Normalizes a single genre label (splitting compound labels such as Sci-Fi &amp; Fantasy).</summary>
    public static IReadOnlyList<string> NormalizeGenre(string? genre)
    {
        if (string.IsNullOrWhiteSpace(genre))
        {
            return [];
        }

        var trimmed = genre.Trim();
        return GenreNormalization.TryGetValue(trimmed, out var mapped) ? mapped : [trimmed];
    }

    /// <summary>Normalizes and deduplicates a sequence of genres while preserving order.</summary>
    public static IReadOnlyList<string> NormalizeGenres(IEnumerable<string>? genres)
    {
        if (genres is null)
        {
            return [];
        }

        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var result = new List<string>();
        foreach (var raw in genres)
        {
            foreach (var normalized in NormalizeGenre(raw))
            {
                if (seen.Add(normalized))
                {
                    result.Add(normalized);
                }
            }
        }

        return result;
    }

    /// <summary>Returns whether a genre is considered noise (Talk, News, Reality, Documentary, etc.).</summary>
    public static bool IsNoiseGenre(string? genre) =>
        !string.IsNullOrWhiteSpace(genre) && DefaultNoiseGenres.Contains(genre.Trim());

    /// <summary>Returns a clean display title stripped of metadata ID tags, trailing year brackets, and duplicate whitespace.</summary>
    public static string CleanDisplayTitle(string? title)
    {
        if (string.IsNullOrWhiteSpace(title))
        {
            return string.Empty;
        }

        var cleaned = BracketMetadataRegex().Replace(title, " ");
        cleaned = TrailingYearRegex().Replace(cleaned, " ");
        return WhitespaceRegex().Replace(cleaned, " ").Trim();
    }

    /// <summary>Returns whether a title is junk (shorter than 2 chars or numeric-only).</summary>
    public static bool IsJunkTitle(string? title)
    {
        var cleaned = CleanDisplayTitle(title);
        return cleaned.Length < 2 || NumericOnlyRegex().IsMatch(cleaned);
    }

    /// <summary>Normalizes a title into a lowercase comparison key.</summary>
    public static string NormalizeTitleKey(string? title)
    {
        var cleaned = CleanDisplayTitle(title);
        if (cleaned.Length == 0)
        {
            return string.Empty;
        }

        var stripped = PunctuationRegex().Replace(cleaned, " ");
        return WhitespaceRegex().Replace(stripped, " ").Trim().ToLowerInvariant();
    }

    /// <summary>Normalizes a title to its base franchise key (stripping metadata tags, subtitles, Kai/One Pace, and season suffixes).</summary>
    public static string NormalizeFranchiseKey(string? title)
    {
        var cleaned = CleanDisplayTitle(title);
        if (cleaned.Length == 0)
        {
            return string.Empty;
        }

        cleaned = SeasonSuffixRegex().Replace(cleaned, string.Empty);

        var colonIdx = cleaned.IndexOf(':');
        if (colonIdx > 3)
        {
            cleaned = cleaned[..colonIdx];
        }

        var dashIdx = cleaned.IndexOf(" -", StringComparison.Ordinal);
        if (dashIdx > 4)
        {
            cleaned = cleaned[..dashIdx];
        }

        cleaned = TrailingSeasonRegex().Replace(cleaned, string.Empty);
        return NormalizeTitleKey(cleaned);
    }

    /// <summary>Heuristic anime detector from explicit flag, library name, genres, tags, and language.</summary>
    public static bool IsLikelyAnime(
        bool explicitFlag,
        IEnumerable<string>? genres = null,
        IEnumerable<string>? tags = null,
        string? libraryName = null,
        string? originalLanguage = null)
    {
        if (explicitFlag)
        {
            return true;
        }

        if (!string.IsNullOrWhiteSpace(libraryName) && libraryName.Contains("anime", StringComparison.OrdinalIgnoreCase))
        {
            return true;
        }

        if (tags is not null && tags.Any(t => t.Equals("anime", StringComparison.OrdinalIgnoreCase)))
        {
            return true;
        }

        var hasAnimation = genres is not null && genres.Any(g =>
            g.Equals("Animation", StringComparison.OrdinalIgnoreCase)
            || g.Equals("Anime", StringComparison.OrdinalIgnoreCase));
        var isAnimeGenre = genres is not null && genres.Any(g => g.Equals("Anime", StringComparison.OrdinalIgnoreCase));
        var isJapanese = string.Equals(originalLanguage, "ja", StringComparison.OrdinalIgnoreCase)
                         || string.Equals(originalLanguage, "jpn", StringComparison.OrdinalIgnoreCase);

        return isAnimeGenre || (hasAnimation && isJapanese);
    }

    /// <summary>Case-insensitive check whether any item tag matches the user's excluded tags list.</summary>
    public static bool HasExcludedTag(IEnumerable<string>? itemTags, IReadOnlyCollection<string>? excludedTags)
    {
        if (itemTags is null || excludedTags is null || excludedTags.Count == 0)
        {
            return false;
        }

        var excludedSet = new HashSet<string>(
            excludedTags.Where(t => !string.IsNullOrWhiteSpace(t)).Select(t => t.Trim()),
            StringComparer.OrdinalIgnoreCase);
        if (excludedSet.Count == 0)
        {
            return false;
        }

        return itemTags.Any(tag => !string.IsNullOrWhiteSpace(tag) && excludedSet.Contains(tag.Trim()));
    }
}
