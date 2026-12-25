namespace FaserF.Jellyfin.Common.Recommendations;

/// <summary>
/// Canonical 0-token Evening Quick-Picker presets matching
/// <c>eveningQuickPresets</c> in shared/recommendation-spec/recommendation-spec.json.
/// </summary>
public static class EveningPresetSelector
{
    public static readonly IReadOnlyList<EveningPreset> Presets =
    [
        new(EveningPresetId.All, "all", "All Picks", ["movie", "series"], false, null, null, null),
        new(EveningPresetId.CatchUpNew, "catch_up_new", "New Episodes (30d)", ["series"], false, null, null, null),
        new(EveningPresetId.QuickAnime, "quick_anime", "20m Anime", ["series"], true, 30, null, null),
        new(EveningPresetId.BingeSeries, "binge_series", "Binge Series", ["series"], false, null, 8, null),
        new(EveningPresetId.MovieNight, "movie_night", "Movie Night", ["movie"], false, null, null, 7.0),
        new(EveningPresetId.HiddenGems, "hidden_gems", "Hidden Gems", ["movie", "series"], false, null, null, 7.2),
    ];

    /// <summary>Gets a preset definition by enum identifier.</summary>
    public static EveningPreset GetPreset(EveningPresetId id) =>
        Presets.First(p => p.Id == id);

    /// <summary>Gets a preset definition by canonical string key (case-insensitive).</summary>
    public static EveningPreset? FindByKey(string? key) =>
        string.IsNullOrWhiteSpace(key)
            ? null
            : Presets.FirstOrDefault(p => p.Key.Equals(key.Trim(), StringComparison.OrdinalIgnoreCase));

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
