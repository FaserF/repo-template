namespace FaserF.Jellyfin.Common.Recommendations;

/// <summary>
/// Detects previously completed, caught-up, or rewatched series that gained new unplayed regular
/// episodes (Season &gt; 0, Episode &gt; 0) within 30 days (or 60 days for favorites, &gt;=90% completion,
/// or rewatched shows), ignoring Season 0 specials and early drops.
/// </summary>
public static class ContinuingSeriesDetector
{
    public const int MinPlayedRegularEpisodes = 3;
    public const double MinPriorCompletionRatio = 0.70;
    public const int RecentWindowDays = 30;
    public const int ExtendedFavoriteWindowDays = 60;
    public const double ExtendedCompletionThreshold = 0.90;
    public const int BulkImportMaxNewEpisodes = 25;
    public const int BulkImportUnwatchedBurstMinEpisodes = 10;
    public const double BulkImportFullCatalogRatio = 0.80;
    public const int BulkImportFullCatalogMinEpisodes = 12;

    /// <summary>Evaluates a single series against the Spec v2.1 continuing-new-episodes contract (incl. bulk-import guard).</summary>
    public static ContinuingSeriesMatch Evaluate(
        ContinuingSeriesInput input,
        IReadOnlyCollection<string>? excludedTags = null)
    {
        ArgumentNullException.ThrowIfNull(input);

        if (RecommendationGenreHelpers.HasExcludedTag(input.Tags, excludedTags))
        {
            return new ContinuingSeriesMatch(input.Title, false, 0, RecentWindowDays, "Excluded by tag.");
        }

        // Evaluate prior completion over episodes that existed BEFORE the newly added/aired window,
        // so finishing Season 1 (12/12 = 100%) and receiving a full Season 2 (12 new eps) stays eligible.
        var recentWithinMax = input.NewRegularEpisodes.Count(ep =>
            ep.Season > 0
            && ep.Episode > 0
            && IsWithinWindow(ep, ExtendedFavoriteWindowDays));
        var priorTotal = Math.Max(input.PlayedRegularEpisodes, input.TotalRegularEpisodes - recentWithinMax);
        var watchedBeforeWindow = Math.Max(0, input.TotalRegularEpisodes - recentWithinMax);
        var priorCompletionRatio = priorTotal > 0
            ? (double)input.PlayedRegularEpisodes / priorTotal
            : 0.0;

        // Bulk-import guard: reject library dumps (e.g., 114 sitcom episodes imported at once).
        if (IsBulkImport(recentWithinMax, watchedBeforeWindow, input.TotalRegularEpisodes))
        {
            return new ContinuingSeriesMatch(
                input.Title,
                false,
                0,
                RecentWindowDays,
                $"Rejected by bulk-import guard ({recentWithinMax} new episode(s) of {input.TotalRegularEpisodes}).");
        }

        if (input.PlayedRegularEpisodes < MinPlayedRegularEpisodes || priorCompletionRatio < MinPriorCompletionRatio)
        {
            return new ContinuingSeriesMatch(
                input.Title,
                false,
                0,
                RecentWindowDays,
                "Series does not meet minimum prior engagement (early drop or insufficient episodes).");
        }

        var qualifiesForExtended = input.IsFavorite
                                   || priorCompletionRatio >= ExtendedCompletionThreshold
                                   || input.MaxEpisodePlayCount >= 2;
        var windowDays = qualifiesForExtended ? ExtendedFavoriteWindowDays : RecentWindowDays;

        // Explicitly filter Season > 0 and Episode > 0; ignore Season 0 specials entirely.
        var recentCount = input.NewRegularEpisodes.Count(ep =>
            ep.Season > 0
            && ep.Episode > 0
            && IsWithinWindow(ep, windowDays));

        if (recentCount == 0)
        {
            return new ContinuingSeriesMatch(
                input.Title,
                false,
                0,
                windowDays,
                $"No new regular episodes (Season > 0) within {windowDays} days.");
        }

        return new ContinuingSeriesMatch(
            input.Title,
            true,
            recentCount,
            windowDays,
            $"{recentCount} new regular episode(s) within {windowDays} days.");
    }

    /// <summary>Returns all eligible continuing series matches from the provided inputs.</summary>
    public static IReadOnlyList<ContinuingSeriesMatch> DetectEligible(
        IEnumerable<ContinuingSeriesInput> series,
        IReadOnlyCollection<string>? excludedTags = null)
    {
        ArgumentNullException.ThrowIfNull(series);
        return series
            .Select(s => Evaluate(s, excludedTags))
            .Where(m => m.IsEligible)
            .ToList();
    }

    private static bool IsBulkImport(int newEpisodesInWindow, int existedBeforeWindow, int totalRegularEpisodes)
    {
        if (newEpisodesInWindow > BulkImportMaxNewEpisodes)
        {
            return true;
        }

        if (newEpisodesInWindow >= BulkImportUnwatchedBurstMinEpisodes && existedBeforeWindow == 0)
        {
            return true;
        }

        return totalRegularEpisodes >= BulkImportFullCatalogMinEpisodes
               && newEpisodesInWindow >= totalRegularEpisodes * BulkImportFullCatalogRatio;
    }

    private static bool IsWithinWindow(EpisodeReleaseEntry ep, int windowDays)
    {
        if (ep.AddedDaysAgo >= 0 && ep.AddedDaysAgo <= windowDays)
        {
            return true;
        }

        return ep.PremiereDaysAgo is { } premiered && premiered >= 0 && premiered <= windowDays;
    }
}
