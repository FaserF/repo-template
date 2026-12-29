namespace FaserF.Jellyfin.Common.Recommendations;

/// <summary>Bucket targets for 2D <c>mediaType x animation</c> quota selection.</summary>
public sealed record QuotaBucketTargets(
    int SeriesAnime,
    int SeriesNonAnime,
    int MovieAnime,
    int MovieNonAnime);

/// <summary>
/// Implements 2D <c>mediaType x animation</c> quota selection with deterministic backfill order
/// and franchise deduplication (<c>minKeyLength = 5</c>).
/// </summary>
public static class RatioQuotaSelector
{
    public const int AutoSentinel = -1;
    public const int AutoSeriesFallbackPct = 50;
    public const int DefaultPoolSize = 24;
    public const int MinMovieFloor = 4;
    public const int MinLiveActionFloor = 4;
    public const int FranchiseDedupMinKeyLength = 5;

    /// <summary>Computes exact bucket counts for a target total using series and anime percentage ratios.</summary>
    public static QuotaBucketTargets ComputeTargets(int totalCount, int seriesRatioPct, int animeRatioPct)
    {
        if (totalCount <= 0)
        {
            return new QuotaBucketTargets(0, 0, 0, 0);
        }

        var sPct = Math.Clamp(seriesRatioPct < 0 ? AutoSeriesFallbackPct : seriesRatioPct, 0, 100);
        var aPct = Math.Clamp(animeRatioPct < 0 ? 0 : animeRatioPct, 0, 100);

        var seriesTotal = (int)Math.Round(totalCount * (sPct / 100.0), MidpointRounding.AwayFromZero);
        var movieTotal = Math.Max(0, totalCount - seriesTotal);

        var seriesAnime = (int)Math.Round(seriesTotal * (aPct / 100.0), MidpointRounding.AwayFromZero);
        var seriesNonAnime = Math.Max(0, seriesTotal - seriesAnime);

        var movieAnime = (int)Math.Round(movieTotal * (aPct / 100.0), MidpointRounding.AwayFromZero);
        var movieNonAnime = Math.Max(0, movieTotal - movieAnime);

        return new QuotaBucketTargets(seriesAnime, seriesNonAnime, movieAnime, movieNonAnime);
    }

    /// <summary>Selects up to <paramref name="totalCount"/> items respecting 2D quotas, backfill order, and franchise dedup.</summary>
    public static IReadOnlyList<RankedRecommendation> Select(
        IEnumerable<RankedRecommendation> ranked,
        int totalCount,
        int seriesRatioPct = AutoSentinel,
        int animeRatioPct = AutoSentinel,
        UserTasteSummary? profile = null)
    {
        ArgumentNullException.ThrowIfNull(ranked);
        if (totalCount <= 0)
        {
            return [];
        }

        var resolvedSeries = seriesRatioPct == AutoSentinel
            ? (profile?.ResolvedSeriesRatioPct ?? AutoSeriesFallbackPct)
            : seriesRatioPct;
        var resolvedAnime = animeRatioPct == AutoSentinel
            ? (profile?.ResolvedAnimeRatioPct ?? 0)
            : animeRatioPct;

        var targets = ComputeTargets(totalCount, resolvedSeries, resolvedAnime);
        var ordered = ranked.OrderByDescending(r => r.Score).ThenByDescending(r => r.BayesianRating).ToList();

        var buckets = new Dictionary<(bool IsSeries, bool IsAnime), List<RankedRecommendation>>
        {
            [(true, true)] = [],
            [(true, false)] = [],
            [(false, true)] = [],
            [(false, false)] = [],
        };

        foreach (var item in ordered)
        {
            var isSeries = item.Candidate.MediaType.Equals("series", StringComparison.OrdinalIgnoreCase);
            var isAnime = RecommendationGenreHelpers.IsLikelyAnime(
                item.Candidate.IsAnime,
                item.NormalizedGenres,
                item.Candidate.Tags,
                item.Candidate.LibraryName,
                item.Candidate.OriginalLanguage);
            buckets[(isSeries, isAnime)].Add(item);
        }

        var selected = new List<RankedRecommendation>(totalCount);
        var usedTitles = new HashSet<string>(StringComparer.Ordinal);
        var usedFranchises = new HashSet<string>(StringComparer.Ordinal);

        void Fill(bool isSeries, bool isAnime, int needed)
        {
            if (needed <= 0)
            {
                return;
            }

            var taken = 0;
            foreach (var item in buckets[(isSeries, isAnime)])
            {
                if (taken >= needed || selected.Count >= totalCount)
                {
                    break;
                }

                if (TryTake(item, selected, usedTitles, usedFranchises))
                {
                    taken++;
                }
            }
        }

        // Enforce diversity floors for pools >= 12 items so mixed profiles never starve movies or live-action.
        if (totalCount >= 12 && (targets.MovieAnime + targets.MovieNonAnime) < MinMovieFloor)
        {
            var deficit = MinMovieFloor - (targets.MovieAnime + targets.MovieNonAnime);
            var takeFromSeriesNonAnime = Math.Min(deficit, targets.SeriesNonAnime);
            var takeFromSeriesAnime = Math.Min(deficit - takeFromSeriesNonAnime, targets.SeriesAnime);
            targets = new QuotaBucketTargets(
                targets.SeriesAnime - takeFromSeriesAnime,
                targets.SeriesNonAnime - takeFromSeriesNonAnime,
                targets.MovieAnime,
                targets.MovieNonAnime + takeFromSeriesNonAnime + takeFromSeriesAnime);
        }

        if (totalCount >= 12 && (targets.SeriesNonAnime + targets.MovieNonAnime) < MinLiveActionFloor)
        {
            var deficit = MinLiveActionFloor - (targets.SeriesNonAnime + targets.MovieNonAnime);
            var takeFromSeriesAnime = Math.Min(deficit, targets.SeriesAnime);
            var takeFromMovieAnime = Math.Min(deficit - takeFromSeriesAnime, targets.MovieAnime);
            targets = new QuotaBucketTargets(
                targets.SeriesAnime - takeFromSeriesAnime,
                targets.SeriesNonAnime + takeFromSeriesAnime,
                targets.MovieAnime - takeFromMovieAnime,
                targets.MovieNonAnime + takeFromMovieAnime);
        }

        Fill(true, true, targets.SeriesAnime);
        Fill(true, false, targets.SeriesNonAnime);
        Fill(false, true, targets.MovieAnime);
        Fill(false, false, targets.MovieNonAnime);

        // Backfill order: same media type other animation -> other media type preferred animation -> any remaining.
        var preferAnime = resolvedAnime >= 50;
        var backfillBuckets = new (bool IsSeries, bool IsAnime)[]
        {
            (true, !preferAnime),
            (false, preferAnime),
            (true, preferAnime),
            (false, !preferAnime),
        };

        foreach (var key in backfillBuckets)
        {
            foreach (var item in buckets[key])
            {
                if (selected.Count >= totalCount)
                {
                    return selected;
                }

                TryTake(item, selected, usedTitles, usedFranchises);
            }
        }

        // Last resort: allow franchise repeats only if strictly needed to reach totalCount? Keep dedup strict.
        return selected;
    }

    private static bool TryTake(
        RankedRecommendation item,
        List<RankedRecommendation> selected,
        HashSet<string> usedTitles,
        HashSet<string> usedFranchises)
    {
        var titleKey = RecommendationGenreHelpers.NormalizeTitleKey(item.Candidate.Title);
        if (titleKey.Length > 0 && usedTitles.Contains(titleKey))
        {
            return false;
        }

        if (item.FranchiseKey.Length >= FranchiseDedupMinKeyLength && usedFranchises.Contains(item.FranchiseKey))
        {
            return false;
        }

        selected.Add(item);
        if (titleKey.Length > 0)
        {
            usedTitles.Add(titleKey);
        }

        if (item.FranchiseKey.Length >= FranchiseDedupMinKeyLength)
        {
            usedFranchises.Add(item.FranchiseKey);
        }

        return true;
    }
}
