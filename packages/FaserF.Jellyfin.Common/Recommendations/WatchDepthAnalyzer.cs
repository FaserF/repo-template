namespace FaserF.Jellyfin.Common.Recommendations;

/// <summary>
/// Builds a <see cref="UserTasteSummary"/> from watch history using exact Spec v2.0 watch-depth,
/// recency tiers, rewatch depth, early-drop detection, quantile era/length curves, and auto ratios.
/// </summary>
public static class WatchDepthAnalyzer
{
    public const double EpisodeDepthPerEp = 0.6;
    public const int EpisodeDepthCap = 80;
    public const double CompletionRatioWeight = 25.0;
    public const double FavoriteBonus = 100.0;
    public const double MoviePlayCountMultiplier = 12.0;
    public const int MoviePlayCountCap = 6;
    public const double MoviePlayedBonus = 25.0;
    public const double SeriesPlayedBonus = 35.0;
    public const double PrimaryLibraryBonus = 5.0;

    public const double SeriesMaxPlayCountBonusPerExtra = 10.0;
    public const int SeriesMaxPlayCountExtraCap = 4;
    public const double RewatchEpisodeBonus = 0.75;
    public const int RewatchEpisodeCap = 20;

    public const int MaxTrackedGenres = 15;
    public const int MinSamplesForCurve = 3;

    public const int EarlyDropMinPlayedEpisodes = 1;
    public const int EarlyDropMaxPlayedEpisodes = 2;
    public const int EarlyDropMinTotalEpisodes = 6;
    public const double EarlyDropStaleDays = 45.0;
    public const double PartialPlaybackStaleDays = 45.0;

    /// <summary>Computes the Spec v2.0 series rewatch bonus from max episode play count and rewatched episode count.</summary>
    public static double ComputeSeriesRewatchBonus(int maxPlayCount, int rewatchEpisodeCount)
    {
        var extraPlays = Math.Clamp(maxPlayCount - 1, 0, SeriesMaxPlayCountExtraCap);
        var cappedRewatchEps = Math.Clamp(rewatchEpisodeCount, 0, RewatchEpisodeCap);
        return (extraPlays * SeriesMaxPlayCountBonusPerExtra) + (cappedRewatchEps * RewatchEpisodeBonus);
    }

    /// <summary>Computes the Spec v2.0 recency boost from days since last played.</summary>
    public static double ComputeRecencyBoost(double? daysSinceLastPlayed)
    {
        if (daysSinceLastPlayed is null || double.IsNaN(daysSinceLastPlayed.Value))
        {
            return 0.0;
        }

        var days = Math.Max(0.0, daysSinceLastPlayed.Value);
        if (days <= 14.0)
        {
            return 20.0;
        }

        if (days <= 45.0)
        {
            return 12.0;
        }

        if (days <= 180.0)
        {
            return 5.0;
        }

        return 0.0;
    }

    /// <summary>Returns whether a watch history entry triggers the Spec v2.0 early-drop rule.</summary>
    public static bool IsEarlyDrop(WatchHistoryEntry entry)
    {
        ArgumentNullException.ThrowIfNull(entry);
        var isSeries = entry.MediaType.Equals("series", StringComparison.OrdinalIgnoreCase);

        if (isSeries)
        {
            var stale = entry.DaysSinceLastPlayed is { } d && d > EarlyDropStaleDays;
            if (stale
                && !entry.IsCompleted
                && entry.PlayedEpisodes >= EarlyDropMinPlayedEpisodes
                && entry.PlayedEpisodes <= EarlyDropMaxPlayedEpisodes
                && entry.TotalEpisodes >= EarlyDropMinTotalEpisodes)
            {
                return true;
            }
        }

        return entry.HasPartialPlayback
               && !entry.IsCompleted
               && entry.DaysSinceLastPlayed is { } partialDays
               && partialDays > PartialPlaybackStaleDays;
    }

    /// <summary>Computes watch-depth score for a single non-excluded history entry.</summary>
    public static double ComputeEntryWeight(WatchHistoryEntry entry, bool isPrimaryLibrary = true)
    {
        ArgumentNullException.ThrowIfNull(entry);
        var weight = ComputeRecencyBoost(entry.DaysSinceLastPlayed);
        if (entry.IsFavorite)
        {
            weight += FavoriteBonus;
        }

        if (entry.MediaType.Equals("series", StringComparison.OrdinalIgnoreCase))
        {
            if (entry.PlayedEpisodes > 0 || entry.IsCompleted || entry.PlayCount > 0)
            {
                weight += SeriesPlayedBonus;
            }

            weight += Math.Min(entry.PlayedEpisodes, EpisodeDepthCap) * EpisodeDepthPerEp;
            if (entry.TotalEpisodes > 0)
            {
                weight += Math.Clamp((double)entry.PlayedEpisodes / entry.TotalEpisodes, 0.0, 1.0) * CompletionRatioWeight;
            }

            weight += ComputeSeriesRewatchBonus(entry.MaxPlayCount, entry.RewatchEpisodeCount);
        }
        else
        {
            if (entry.PlayCount > 0 || entry.IsCompleted)
            {
                weight += MoviePlayedBonus;
            }

            weight += Math.Min(entry.PlayCount, MoviePlayCountCap) * MoviePlayCountMultiplier;
        }

        if (isPrimaryLibrary && weight > 0.0)
        {
            weight += PrimaryLibraryBonus;
        }

        return weight;
    }

    /// <summary>Analyzes watch history entries into a complete <see cref="UserTasteSummary"/>.</summary>
    public static UserTasteSummary Analyze(
        IEnumerable<WatchHistoryEntry> history,
        RecommendationProfileConfig? config = null,
        IReadOnlyList<LibraryEngagementInput>? libraries = null)
    {
        ArgumentNullException.ThrowIfNull(history);
        var cfg = config ?? new RecommendationProfileConfig();

        var genreWeights = new Dictionary<string, double>(StringComparer.OrdinalIgnoreCase);
        var earlyDropPenalties = new Dictionary<string, double>(StringComparer.OrdinalIgnoreCase);
        var droppedFranchises = new HashSet<string>(StringComparer.Ordinal);
        var droppedTitles = new List<string>();
        var inProgressKeys = new HashSet<string>(StringComparer.Ordinal);
        var watchedKeys = new HashSet<string>(StringComparer.Ordinal);

        var years = new List<double>();
        var allSeriesEpisodes = new List<double>();
        var animeEpisodes = new List<double>();
        var liveEpisodes = new List<double>();

        double seriesWeight = 0.0;
        double movieWeight = 0.0;
        double animeWeight = 0.0;
        double totalWeight = 0.0;
        var languageWeights = new Dictionary<string, double>(StringComparer.OrdinalIgnoreCase);
        int languageTaggedCount = 0;

        foreach (var entry in history)
        {
            if (RecommendationGenreHelpers.HasExcludedTag(entry.Tags, cfg.ExcludedTags))
            {
                continue;
            }

            var titleKey = RecommendationGenreHelpers.NormalizeTitleKey(entry.Title);
            var franchiseKey = RecommendationGenreHelpers.NormalizeFranchiseKey(entry.Title);
            var isSeries = entry.MediaType.Equals("series", StringComparison.OrdinalIgnoreCase);
            var isAnime = RecommendationGenreHelpers.IsLikelyAnime(entry.IsAnime, entry.Genres, entry.Tags, entry.LibraryName, entry.OriginalLanguage);
            var isEarlyDrop = IsEarlyDrop(entry);

            if (isSeries && !entry.IsCompleted && entry.PlayedEpisodes > 0 && (entry.TotalEpisodes == 0 || entry.PlayedEpisodes < entry.TotalEpisodes))
            {
                if (titleKey.Length > 0)
                {
                    inProgressKeys.Add(titleKey);
                }
            }
            else if (entry.HasPartialPlayback && !entry.IsCompleted && titleKey.Length > 0)
            {
                inProgressKeys.Add(titleKey);
            }

            if ((entry.IsCompleted || (!isSeries && entry.PlayCount > 0)) && titleKey.Length > 0)
            {
                watchedKeys.Add(titleKey);
                if (franchiseKey.Length >= RatioQuotaSelector.FranchiseDedupMinKeyLength)
                {
                    watchedKeys.Add(franchiseKey);
                }
            }

            var normalizedGenres = RecommendationGenreHelpers.NormalizeGenres(entry.Genres)
                .Where(g => !RecommendationGenreHelpers.IsNoiseGenre(g))
                .ToList();

            if (isEarlyDrop)
            {
                droppedTitles.Add(entry.Title);
                if (franchiseKey.Length > 0)
                {
                    droppedFranchises.Add(franchiseKey);
                }

                foreach (var genre in normalizedGenres)
                {
                    earlyDropPenalties[genre] = earlyDropPenalties.GetValueOrDefault(genre) + 1.0;
                }

                continue;
            }

            var weight = ComputeEntryWeight(entry);
            if (weight <= 0.0)
            {
                continue;
            }

            var clampedWeight = Math.Clamp(weight / 40.0, 0.5, 4.0);
            totalWeight += clampedWeight;
            if (isSeries)
            {
                seriesWeight += clampedWeight;
                if (entry.TotalEpisodes > 0)
                {
                    allSeriesEpisodes.Add(entry.TotalEpisodes);
                    if (isAnime)
                    {
                        animeEpisodes.Add(entry.TotalEpisodes);
                    }
                    else
                    {
                        liveEpisodes.Add(entry.TotalEpisodes);
                    }
                }
            }
            else
            {
                movieWeight += clampedWeight;
            }

            if (isAnime)
            {
                animeWeight += clampedWeight;
            }

            if (!string.IsNullOrWhiteSpace(entry.OriginalLanguage))
            {
                var lang = entry.OriginalLanguage.Trim().ToLowerInvariant();
                if (lang.Length >= 2)
                {
                    languageWeights[lang] = languageWeights.GetValueOrDefault(lang) + clampedWeight;
                    languageTaggedCount++;
                }
            }

            if (entry.Year is > 1880 and < 2100)
            {
                years.Add(entry.Year.Value);
            }

            foreach (var genre in normalizedGenres)
            {
                genreWeights[genre] = genreWeights.GetValueOrDefault(genre) + clampedWeight;
            }
        }

        var topGenres = genreWeights
            .OrderByDescending(kv => kv.Value)
            .Take(MaxTrackedGenres)
            .ToDictionary(kv => kv.Key, kv => kv.Value, StringComparer.OrdinalIgnoreCase);

        var seriesRatio = totalWeight > 0.0 ? seriesWeight / totalWeight : cfg.AutoSeriesFallbackPct / 100.0;
        var animeRatio = totalWeight > 0.0 ? animeWeight / totalWeight : cfg.AutoAnimeFallbackPct / 100.0;
        var resolvedSeriesPct = cfg.SeriesRatioPct >= 0
            ? Math.Clamp(cfg.SeriesRatioPct, 0, 100)
            : (totalWeight > 0.0 ? (int)Math.Round(seriesRatio * 100.0) : cfg.AutoSeriesFallbackPct);
        var resolvedAnimePct = cfg.AnimeRatioPct >= 0
            ? Math.Clamp(cfg.AnimeRatioPct, 0, 100)
            : (totalWeight > 0.0 ? (int)Math.Round(animeRatio * 100.0) : cfg.AutoAnimeFallbackPct);

        var libShares = new Dictionary<string, double>(StringComparer.OrdinalIgnoreCase);
        var libModes = new Dictionary<string, LibraryWeightMode>(StringComparer.OrdinalIgnoreCase);
        var effectiveLibraries = libraries;
        if ((effectiveLibraries is null || effectiveLibraries.Count == 0))
        {
            var derived = history
                .Where(h => !RecommendationGenreHelpers.HasExcludedTag(h.Tags, cfg.ExcludedTags)
                            && !string.IsNullOrWhiteSpace(h.LibraryName))
                .GroupBy(h => h.LibraryName!, StringComparer.OrdinalIgnoreCase)
                .Select(g => new LibraryEngagementInput(
                    g.Key,
                    g.FirstOrDefault()?.LibraryCollectionType ?? string.Empty,
                    g.Where(x => x.MediaType.Equals("series", StringComparison.OrdinalIgnoreCase)).Sum(x => Math.Max(0, x.PlayedEpisodes)),
                    g.Count(x => !x.MediaType.Equals("series", StringComparison.OrdinalIgnoreCase) && (x.PlayCount > 0 || x.IsCompleted)),
                    g.FirstOrDefault()?.LibraryId))
                .ToList();
            if (derived.Count > 0)
            {
                effectiveLibraries = derived;
            }
        }

        if (effectiveLibraries is { Count: > 0 })
        {
            foreach (var w in ProportionalLibraryWeighter.ComputeWeights(effectiveLibraries))
            {
                libShares[w.Name] = w.EffectiveShare;
                libModes[w.Name] = w.Mode;
                if (!string.IsNullOrWhiteSpace(w.LibraryId))
                {
                    libShares[w.LibraryId] = w.EffectiveShare;
                    libModes[w.LibraryId] = w.Mode;
                }
            }
        }

        var langTotal = languageWeights.Values.Sum();
        var preferredLanguages = langTotal > 0.0
            ? languageWeights
                .Where(kv => kv.Value / langTotal >= 0.08)
                .ToDictionary(kv => kv.Key, kv => Math.Round(kv.Value / langTotal, 4), StringComparer.OrdinalIgnoreCase)
            : new Dictionary<string, double>(StringComparer.OrdinalIgnoreCase);

        var hasEraCurve = years.Count >= MinSamplesForCurve;
        var hasLengthCurve = allSeriesEpisodes.Count >= MinSamplesForCurve;

        return new UserTasteSummary
        {
            GenreWeights = topGenres,
            AnimeAffinityRatio = animeRatio,
            SeriesAffinityRatio = seriesRatio,
            ResolvedSeriesRatioPct = resolvedSeriesPct,
            ResolvedAnimeRatioPct = resolvedAnimePct,
            EarlyDropGenrePenalties = earlyDropPenalties,
            DroppedFranchiseKeys = droppedFranchises,
            DroppedEarlyTitles = droppedTitles,
            InProgressKeys = inProgressKeys,
            WatchedKeys = watchedKeys,
            P25Year = hasEraCurve ? Quantile(years, 0.25) : null,
            MedianPreferredYear = hasEraCurve ? Quantile(years, 0.50) : null,
            P75Year = hasEraCurve ? Quantile(years, 0.75) : null,
            HasEraCurve = hasEraCurve,
            MedianEpisodes = hasLengthCurve ? Quantile(allSeriesEpisodes, 0.50) : null,
            AnimeMedianEpisodes = animeEpisodes.Count >= MinSamplesForCurve ? Quantile(animeEpisodes, 0.50) : null,
            LiveMedianEpisodes = liveEpisodes.Count >= MinSamplesForCurve ? Quantile(liveEpisodes, 0.50) : null,
            HasLengthCurve = hasLengthCurve,
            LibraryShares = libShares,
            LibraryModes = libModes,
            PreferredLanguages = preferredLanguages,
            LanguageTaggedWatchCount = languageTaggedCount,
        };
    }

    private static double Quantile(List<double> values, double q)
    {
        var sorted = values.OrderBy(v => v).ToArray();
        if (sorted.Length == 0)
        {
            return 0.0;
        }

        var pos = q * (sorted.Length - 1);
        var lower = (int)Math.Floor(pos);
        var upper = (int)Math.Ceiling(pos);
        if (lower == upper)
        {
            return sorted[lower];
        }

        var weight = pos - lower;
        return sorted[lower] * (1.0 - weight) + sorted[upper] * weight;
    }
}
