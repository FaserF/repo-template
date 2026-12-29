namespace FaserF.Jellyfin.Common.Recommendations;

/// <summary>Library participation mode for proportional weighting and deduplication.</summary>
public enum LibraryWeightMode
{
    Primary,
    DedupOnly,
    Excluded,
}

/// <summary>Canonical 0-token evening quick-picker preset identifiers (Spec v2.1).</summary>
public enum EveningPresetId
{
    All,
    CatchUpNew,
    Anime,
    QuickAnime = Anime,
    BingeSeries,
    MovieNight,
    HiddenGems,
    Surprise,
}

/// <summary>Configuration matching <c>defaults</c> in shared/recommendation-spec/recommendation-spec.json.</summary>
public sealed record RecommendationProfileConfig
{
    public int SeriesRatioPct { get; init; } = -1;

    public int AnimeRatioPct { get; init; } = -1;

    public int AutoSeriesFallbackPct { get; init; } = 50;

    public int AutoAnimeFallbackPct { get; init; } = 0;

    public bool ExcludeWatched { get; init; } = true;

    public bool ExcludeInProgress { get; init; } = true;

    public bool EarlyDropPenalty { get; init; } = true;

    public double MinRating { get; init; } = 6.8;

    public int MinEpisodes { get; init; } = 6;

    public int MinYear { get; init; }

    public int MaxYear { get; init; }

    public IReadOnlyList<string> ExcludedTags { get; init; } = [];

    public IReadOnlyList<string> ExcludedLanguages { get; init; } = [];

    public IReadOnlyList<string> SubscribedStreamingProviders { get; init; } = [];

    public bool ExcludeSubscribedProviders { get; init; }

    public int ManualScrollPauseSec { get; init; } = 20;

    public string SourceMode { get; init; } = "hybrid";
}

/// <summary>Normalized watch-history record consumed by <see cref="WatchDepthAnalyzer"/>.</summary>
public sealed record WatchHistoryEntry
{
    public required string Title { get; init; }

    /// <summary><c>series</c> or <c>movie</c>.</summary>
    public required string MediaType { get; init; }

    public bool IsAnime { get; init; }

    public bool IsFavorite { get; init; }

    public bool IsCompleted { get; init; }

    public int PlayCount { get; init; }

    public int PlayedEpisodes { get; init; }

    public int TotalEpisodes { get; init; }

    public int MaxPlayCount { get; init; }

    public int RewatchEpisodeCount { get; init; }

    public double? DaysSinceLastPlayed { get; init; }

    public bool HasPartialPlayback { get; init; }

    public int? Year { get; init; }

    public IReadOnlyList<string> Genres { get; init; } = [];

    public IReadOnlyList<string> Tags { get; init; } = [];

    public IReadOnlyList<DateTimeOffset> EpisodeAirDates { get; init; } = [];

    public string? LibraryId { get; init; }

    public string? LibraryName { get; init; }

    public string? LibraryCollectionType { get; init; }

    public string? OriginalLanguage { get; init; }
}

/// <summary>Aggregated taste profile produced by <see cref="WatchDepthAnalyzer"/>.</summary>
public sealed record UserTasteSummary
{
    public IReadOnlyDictionary<string, double> GenreWeights { get; init; } = new Dictionary<string, double>(StringComparer.OrdinalIgnoreCase);

    public double AnimeAffinityRatio { get; init; }

    public double SeriesAffinityRatio { get; init; } = 0.5;

    public int ResolvedSeriesRatioPct { get; init; } = 50;

    public int ResolvedAnimeRatioPct { get; init; }

    public IReadOnlyDictionary<string, double> EarlyDropGenrePenalties { get; init; } = new Dictionary<string, double>(StringComparer.OrdinalIgnoreCase);

    public IReadOnlySet<string> DroppedFranchiseKeys { get; init; } = new HashSet<string>(StringComparer.Ordinal);

    public IReadOnlyList<string> DroppedEarlyTitles { get; init; } = [];

    public IReadOnlySet<string> InProgressKeys { get; init; } = new HashSet<string>(StringComparer.Ordinal);

    public IReadOnlySet<string> WatchedKeys { get; init; } = new HashSet<string>(StringComparer.Ordinal);

    public double? MedianPreferredYear { get; init; }

    public double? P25Year { get; init; }

    public double? P75Year { get; init; }

    public bool HasEraCurve { get; init; }

    public double? MedianEpisodes { get; init; }

    public double? AnimeMedianEpisodes { get; init; }

    public double? LiveMedianEpisodes { get; init; }

    public bool HasLengthCurve { get; init; }

    public IReadOnlyDictionary<string, double> LibraryShares { get; init; } = new Dictionary<string, double>(StringComparer.OrdinalIgnoreCase);

    public IReadOnlyDictionary<string, LibraryWeightMode> LibraryModes { get; init; } = new Dictionary<string, LibraryWeightMode>(StringComparer.OrdinalIgnoreCase);

    /// <summary>Explicit user ratings normalized to 0-10 scale (0-10 plugin ratings take precedence over 1-5 stars).</summary>
    public IReadOnlyDictionary<string, double> ExplicitRatings { get; init; } = new Dictionary<string, double>(StringComparer.OrdinalIgnoreCase);

    /// <summary>Preferred language shares inferred from watched items (e.g., de/en/ja).</summary>
    public IReadOnlyDictionary<string, double> PreferredLanguages { get; init; } = new Dictionary<string, double>(StringComparer.OrdinalIgnoreCase);

    public int LanguageTaggedWatchCount { get; init; }

    public IReadOnlySet<string> FavoritePeople { get; init; } = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
}

/// <summary>Candidate movie or series evaluated by <see cref="TasteScorer"/>.</summary>
public sealed record RecommendationCandidate
{
    public required string Title { get; init; }

    /// <summary><c>series</c> or <c>movie</c>.</summary>
    public required string MediaType { get; init; }

    public double? Rating { get; init; }

    public int VoteCount { get; init; }

    public IReadOnlyList<string> Genres { get; init; } = [];

    public IReadOnlyList<string> Tags { get; init; } = [];

    public string? OriginalLanguage { get; init; }

    public bool HasOverview { get; init; }

    public int? TmdbId { get; init; }

    public bool IsLocalLibrary { get; init; }

    public bool IsAnime { get; init; }

    public int? EpisodeCount { get; init; }

    public int? EpisodeRuntimeMin { get; init; }

    public int? Year { get; init; }

    public string? LibraryId { get; init; }

    public string? LibraryName { get; init; }

    public bool IsContinuingNewEpisodes { get; init; }

    public int NewEpisodeCount { get; init; }

    public int? LatestSeason { get; init; }

    public int? LatestEpisode { get; init; }

    public DateTimeOffset? LatestAddedUtc { get; init; }

    public IReadOnlyList<string> StreamingProviders { get; init; } = [];

    public IReadOnlyList<string> People { get; init; } = [];
}

/// <summary>Scored and ranked recommendation output.</summary>
public sealed record RankedRecommendation(
    RecommendationCandidate Candidate,
    double Score,
    double BayesianRating,
    IReadOnlyList<string> NormalizedGenres,
    string FranchiseKey,
    int? MatchPercent = null);

/// <summary>Episode metadata used for continuing-series detection.</summary>
public sealed record EpisodeReleaseEntry(
    int Season,
    int Episode,
    double AddedDaysAgo,
    double? PremiereDaysAgo = null);

/// <summary>Input record for <see cref="ContinuingSeriesDetector"/>.</summary>
public sealed record ContinuingSeriesInput
{
    public required string Title { get; init; }

    public bool IsAnime { get; init; }

    public bool IsFavorite { get; init; }

    public double? LastPlayedDaysAgo { get; init; }

    public int PlayedRegularEpisodes { get; init; }

    public int TotalRegularEpisodes { get; init; }

    public int MaxEpisodePlayCount { get; init; } = 1;

    public IReadOnlyList<EpisodeReleaseEntry> NewRegularEpisodes { get; init; } = [];

    public IReadOnlyList<EpisodeReleaseEntry> NewSpecialEpisodes { get; init; } = [];

    public IReadOnlyList<string> Tags { get; init; } = [];
}

/// <summary>Eligibility result produced by <see cref="ContinuingSeriesDetector"/>.</summary>
public sealed record ContinuingSeriesMatch(
    string Title,
    bool IsEligible,
    int NewEpisodeCount,
    int WindowDays,
    string Reason);

/// <summary>Library engagement summary consumed by <see cref="ProportionalLibraryWeighter"/>.</summary>
public sealed record LibraryEngagementInput(
    string Name,
    string CollectionType,
    int WatchedEpisodes,
    int WatchedMovies,
    string? LibraryId = null);

/// <summary>Weighted library result produced by <see cref="ProportionalLibraryWeighter"/>.</summary>
public sealed record LibraryWeightResult(
    string Name,
    string CollectionType,
    LibraryWeightMode Mode,
    double EngagementUnits,
    double ObservedShare,
    double EffectiveShare,
    string? LibraryId = null);

/// <summary>Definition of a canonical 0-token evening quick-picker preset (Spec v2.1).</summary>
public sealed record EveningPreset(
    EveningPresetId Id,
    string Key,
    string Label,
    IReadOnlyList<string> MediaTypes,
    bool AnimeOnly,
    int? MaxEpisodeRuntimeMin,
    int? MinEpisodeCount,
    double? MinBayesianRating,
    IReadOnlyList<string>? Aliases = null);
