namespace FaserF.Jellyfin.Common.Recommendations;

/// <summary>
/// Canonical 0-token Evening Quick-Picker presets matching Spec v2.1
/// (<c>eveningQuickPresets</c> in shared/recommendation-spec/recommendation-spec.json).
/// </summary>
public static class EveningPresetSelector
{
    public static readonly IReadOnlyList<EveningPreset> Presets =
    [
        new(EveningPresetId.All, "all", "All Picks", ["movie", "series"], false, null, null, null),
        new(EveningPresetId.CatchUpNew, "catch_up_new", "New Episodes", ["series"], false, null, null, null),
        new(EveningPresetId.Anime, "anime", "Anime", ["movie", "series"], true, null, null, null, ["quick_anime"]),
        new(EveningPresetId.BingeSeries, "binge_series", "Binge Series", ["series"], false, null, 8, null),
        new(EveningPresetId.MovieNight, "movie_night", "Movie Night", ["movie"], false, null, null, 7.0),
        new(EveningPresetId.HiddenGems, "hidden_gems", "Hidden Gems", ["movie", "series"], false, null, null, 7.2),
        new(EveningPresetId.Surprise, "surprise", "Surprise", ["movie", "series"], false, null, null, null),
    ];

    /// <summary>Normalizes a preset key (mapping legacy <c>quick_anime</c> to <c>anime</c>).</summary>
    public static string NormalizeKey(string? key)
    {
        if (string.IsNullOrWhiteSpace(key))
        {
            return "all";
        }

        var trimmed = key.Trim().ToLowerInvariant();
        return trimmed == "quick_anime" ? "anime" : trimmed;
    }

    /// <summary>Gets a preset definition by enum identifier.</summary>
    public static EveningPreset GetPreset(EveningPresetId id) =>
        Presets.First(p => p.Id == id);

    /// <summary>Gets a preset definition by canonical string key or alias (case-insensitive).</summary>
    public static EveningPreset? FindByKey(string? key)
    {
        if (string.IsNullOrWhiteSpace(key))
        {
            return null;
        }

        var normalized = NormalizeKey(key);
        return Presets.FirstOrDefault(p =>
            p.Key.Equals(normalized, StringComparison.OrdinalIgnoreCase)
            || (p.Aliases is not null && p.Aliases.Any(a => a.Equals(key.Trim(), StringComparison.OrdinalIgnoreCase))));
    }

    /// <summary>Filters ranked recommendations using the selected 0-token preset.</summary>
    public static IReadOnlyList<RankedRecommendation> Filter(
        IEnumerable<RankedRecommendation> ranked,
        EveningPresetId presetId)
    {
        ArgumentNullException.ThrowIfNull(ranked);
        var preset = GetPreset(presetId);

        return ranked.Where(item => Matches(item, preset)).ToList();
    }

    private static bool Matches(RankedRecommendation item, EveningPreset preset)
    {
        var candidate = item.Candidate;
        if (!preset.MediaTypes.Contains(candidate.MediaType, StringComparer.OrdinalIgnoreCase))
        {
            return false;
        }

        if (preset.Id == EveningPresetId.CatchUpNew && !candidate.IsContinuingNewEpisodes)
        {
            return false;
        }

        if (preset.AnimeOnly && !RecommendationGenreHelpers.IsLikelyAnime(
                candidate.IsAnime,
                item.NormalizedGenres,
                candidate.Tags,
                candidate.LibraryName,
                candidate.OriginalLanguage))
        {
            return false;
        }

        if (preset.MaxEpisodeRuntimeMin is { } maxRuntime)
        {
            if (candidate.EpisodeRuntimeMin is null || candidate.EpisodeRuntimeMin.Value > maxRuntime)
            {
                return false;
            }
        }

        if (preset.MinEpisodeCount is { } minEps)
        {
            if (candidate.EpisodeCount is null || candidate.EpisodeCount.Value < minEps)
            {
                return false;
            }
        }

        if (preset.MinBayesianRating is { } minRating && item.BayesianRating < minRating)
        {
            return false;
        }

        return true;
    }
}
