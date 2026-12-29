namespace FaserF.Jellyfin.Common.Recommendations;

/// <summary>Pool diversity summary reported alongside ranked recommendation buckets (Spec v2.1).</summary>
public sealed record RecommendationPoolSummary(
    int TotalCount,
    int MovieCount,
    int SeriesCount,
    int AnimeCount,
    int LiveActionCount,
    int WithMatchPercent,
    int WithPosterUrl,
    int WithRuntime);

/// <summary>
/// Canonical MatchPercent normalization and pool diversity metrics from Recommendation Spec v2.1.
/// </summary>
public static class RecommendationPoolMetrics
{
    public const int MinMatchPercent = 55;
    public const int MaxMatchPercent = 99;

    /// <summary>Maps a raw score within <c>[minScore, maxScore]</c> linearly to <c>[55, 99]</c>.</summary>
    public static int ComputeMatchPercent(double score, double minScore, double maxScore)
    {
        if (double.IsNaN(score) || double.IsInfinity(score))
        {
            return MinMatchPercent;
        }

        if (maxScore <= minScore || double.IsNaN(minScore) || double.IsNaN(maxScore))
        {
            return Math.Clamp((int)Math.Round(score), MinMatchPercent, MaxMatchPercent);
        }

        var ratio = Math.Clamp((score - minScore) / (maxScore - minScore), 0.0, 1.0);
        return (int)Math.Round(MinMatchPercent + (ratio * (MaxMatchPercent - MinMatchPercent)));
    }

    /// <summary>Returns a copy of <paramref name="ranked"/> with every item's <c>MatchPercent</c> populated.</summary>
    public static IReadOnlyList<RankedRecommendation> PopulateMatchPercents(IReadOnlyList<RankedRecommendation> ranked)
    {
        ArgumentNullException.ThrowIfNull(ranked);
        if (ranked.Count == 0)
        {
            return ranked;
        }

        var minScore = ranked.Min(r => r.Score);
        var maxScore = ranked.Max(r => r.Score);
        return ranked
            .Select(r => r with
            {
                MatchPercent = r.MatchPercent ?? ComputeMatchPercent(r.Score, minScore, maxScore),
            })
            .ToList();
    }

    /// <summary>Computes coverage and diversity statistics for a recommendation bucket.</summary>
    public static RecommendationPoolSummary Summarize(IEnumerable<RankedRecommendation> ranked)
    {
        ArgumentNullException.ThrowIfNull(ranked);
        var list = ranked.ToList();
        var movies = list.Count(r => !r.Candidate.MediaType.Equals("series", StringComparison.OrdinalIgnoreCase));
        var series = list.Count - movies;
        var anime = list.Count(r => RecommendationGenreHelpers.IsLikelyAnime(
            r.Candidate.IsAnime,
            r.NormalizedGenres,
            r.Candidate.Tags,
            r.Candidate.LibraryName,
            r.Candidate.OriginalLanguage));
        return new RecommendationPoolSummary(
            TotalCount: list.Count,
            MovieCount: movies,
            SeriesCount: series,
            AnimeCount: anime,
            LiveActionCount: list.Count - anime,
            WithMatchPercent: list.Count(r => r.MatchPercent is > 0),
            WithPosterUrl: list.Count(r => !string.IsNullOrWhiteSpace(r.Candidate.LibraryId)),
            WithRuntime: list.Count(r => r.Candidate.EpisodeRuntimeMin is > 0));
    }
}
