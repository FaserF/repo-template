namespace FaserF.Jellyfin.Common.Recommendations;

/// <summary>
/// Implements the exact Recommendation Spec v2.0 scoring formula with Bayesian shrinkage,
/// genre affinity, completeness, early-drop penalties, and v1 flat / v2 smooth era &amp; length curves.
/// </summary>
public static class TasteScorer
{
    public const double PriorMean = 6.8;
    public const double ConfidenceVotes = 180.0;
    public const double UnknownVoteWeight = 0.25;
    public const double MissingRatingPenalty = 0.8;
    public const double RatingMultiplier = 5.0;

    public const double GenreAffinityWeight = 26.0;
    public const double GenreSaturationDivisor = 2.2;

    public const double HasGenresBonus = 6.0;
    public const double MissingGenresPenalty = -8.0;
    public const double HasOverviewBonus = 5.0;
    public const double MissingOverviewPenalty = -6.0;
    public const double HasTmdbIdBonus = 3.0;
    public const double IsLocalLibraryBonus = 2.5;

    public const double AnimeThresholdRatio = 0.35;
    public const double AnimeBonus = 6.0;
    public const int SeriesLongRunMinFloor = 10;
    public const double SeriesLongRunBonus = 3.0;
    public const int SeriesShortPenaltyThreshold = 4;
    public const double SeriesShortPenalty = -4.0;
    public const int YearRecentMin = 2018;
    public const double YearRecentBonus = 2.5;
    public const int YearMidMin = 2010;
    public const double YearMidBonus = 1.0;

    public const double YearMaxBonus = 3.0;
    public const double YearMinPenalty = -2.0;
    public const double YearMinIqr = 4.0;
    public const double YearIqrMultiplier = 1.5;

    public const double EpisodeMaxBonus = 3.0;
    public const double EpisodeMinPenalty = -3.0;
    public const double EpisodeLogSpread = 2.5;

    public const double EarlyDropGenrePenaltyWeight = 8.0;
    public const double EarlyDropMaxGenrePenalty = 12.0;
    public const double EarlyDropFranchisePenalty = 30.0;

    public const double ExplicitRatingPositiveThreshold = 8.0;
    public const double ExplicitRatingNegativeThreshold = 5.5;
    public const double ExplicitRatingPositiveBoost = 4.5;
    public const double ExplicitRatingNegativePenalty = -6.0;

    public const int LanguageAffinityMinTaggedWatches = 5;
    public const double LanguageAffinityUnmatchedPenalty = -4.5;
    public const double SubscribedProviderDemotePenalty = -3.5;

    /// <summary>Computes the Bayesian-shrunk rating using Spec v2.1 constants.</summary>
    public static double ComputeBayesianRating(double? rating, int voteCount)
    {
        if (rating is null || double.IsNaN(rating.Value) || rating.Value <= 0.0)
        {
            return PriorMean - MissingRatingPenalty;
        }

        if (voteCount <= 0)
        {
            return (UnknownVoteWeight * rating.Value) + ((1.0 - UnknownVoteWeight) * PriorMean);
        }

        return ((voteCount * rating.Value) + (ConfidenceVotes * PriorMean)) / (voteCount + ConfidenceVotes);
    }

    /// <summary>Computes the smooth era affinity curve bonus from user year quantiles (linear [+3.0, -2.0]).</summary>
    public static double ComputeEraAffinityBonus(double candidateYear, double p25Year, double medianYear, double p75Year)
    {
        var iqr = Math.Max(p75Year - p25Year, YearMinIqr);
        var spread = iqr * YearIqrMultiplier;
        var t = Math.Min(1.0, Math.Abs(candidateYear - medianYear) / spread);
        return YearMaxBonus - ((YearMaxBonus - YearMinPenalty) * t);
    }

    /// <summary>Computes the smooth log2 episode-length affinity curve bonus from median episodes.</summary>
    public static double ComputeLengthAffinityBonus(double candidateEpisodes, double medianEpisodes)
    {
        if (candidateEpisodes <= 0.0 || medianEpisodes <= 0.0)
        {
            return 0.0;
        }

        var dist = Math.Abs(Math.Log2(candidateEpisodes / medianEpisodes));
        return Math.Clamp(EpisodeMaxBonus * (1.0 - (dist / EpisodeLogSpread)), EpisodeMinPenalty, EpisodeMaxBonus);
    }

    /// <summary>Scores a single candidate against the user's taste summary and profile config.</summary>
    public static RankedRecommendation Score(
        RecommendationCandidate candidate,
        UserTasteSummary profile,
        RecommendationProfileConfig? config = null)
    {
        ArgumentNullException.ThrowIfNull(candidate);
        ArgumentNullException.ThrowIfNull(profile);
        var cfg = config ?? new RecommendationProfileConfig();

        var bayesian = ComputeBayesianRating(candidate.Rating, candidate.VoteCount);
        var score = bayesian * RatingMultiplier;

        var normalizedGenres = RecommendationGenreHelpers.NormalizeGenres(candidate.Genres);
        var isSeries = candidate.MediaType.Equals("series", StringComparison.OrdinalIgnoreCase);
        var isAnime = RecommendationGenreHelpers.IsLikelyAnime(
            candidate.IsAnime,
            normalizedGenres,
            candidate.Tags,
            candidate.LibraryName,
            candidate.OriginalLanguage);
        var franchiseKey = RecommendationGenreHelpers.NormalizeFranchiseKey(candidate.Title);

        // Genre affinity normalized against the user's top genre weight.
        if (normalizedGenres.Count > 0 && profile.GenreWeights.Count > 0)
        {
            var maxWeight = profile.GenreWeights.Values.Max();
            if (maxWeight > 0.0)
            {
                var matchedSum = 0.0;
                foreach (var genre in normalizedGenres)
                {
                    if (profile.GenreWeights.TryGetValue(genre, out var w))
                    {
                        matchedSum += w;
                    }
                }

                if (matchedSum > 0.0)
                {
                    score += Math.Min(GenreAffinityWeight, (matchedSum / maxWeight) / GenreSaturationDivisor * GenreAffinityWeight);
                }
            }
        }

        // Metadata completeness.
        score += normalizedGenres.Count > 0 ? HasGenresBonus : MissingGenresPenalty;
        score += candidate.HasOverview ? HasOverviewBonus : MissingOverviewPenalty;
        if (candidate.TmdbId is > 0)
        {
            score += HasTmdbIdBonus;
        }

        if (candidate.IsLocalLibrary)
        {
            score += IsLocalLibraryBonus;
        }

        // Anime affinity bonus.
        if (isAnime && profile.AnimeAffinityRatio >= AnimeThresholdRatio)
        {
            score += AnimeBonus;
        }

        // Series episode count: v2 smooth curve when available, otherwise v1 flat tiers.
        if (isSeries && candidate.EpisodeCount is > 0)
        {
            var epCount = candidate.EpisodeCount.Value;
            var preferredMedian = isAnime
                ? (profile.AnimeMedianEpisodes ?? profile.MedianEpisodes)
                : (profile.LiveMedianEpisodes ?? profile.MedianEpisodes);

            if (profile.HasLengthCurve && preferredMedian is > 0.0)
            {
                score += ComputeLengthAffinityBonus(epCount, preferredMedian.Value);
            }
            else
            {
                var longRunThreshold = Math.Max(cfg.MinEpisodes, SeriesLongRunMinFloor);
                if (epCount >= longRunThreshold)
                {
                    score += SeriesLongRunBonus;
                }
                else if (epCount < SeriesShortPenaltyThreshold)
                {
                    score += SeriesShortPenalty;
                }
            }
        }

        // Year bonus: v2 smooth era curve when available, otherwise v1 flat tiers.
        if (candidate.Year is > 1880 and < 2100)
        {
            var year = candidate.Year.Value;
            if (profile.HasEraCurve
                && profile.P25Year is { } p25
                && profile.MedianPreferredYear is { } median
                && profile.P75Year is { } p75)
            {
                score += ComputeEraAffinityBonus(year, p25, median, p75);
            }
            else if (year >= YearRecentMin)
            {
                score += YearRecentBonus;
            }
            else if (year >= YearMidMin)
            {
                score += YearMidBonus;
            }
        }

        // Early-drop genre and franchise penalties.
        if (cfg.EarlyDropPenalty)
        {
            var dropSum = 0.0;
            foreach (var genre in normalizedGenres)
            {
                if (profile.EarlyDropGenrePenalties.TryGetValue(genre, out var drops))
                {
                    dropSum += drops;
                }
            }

            if (dropSum > 0.0)
            {
                score -= Math.Min(dropSum * EarlyDropGenrePenaltyWeight, EarlyDropMaxGenrePenalty);
            }

            if (franchiseKey.Length > 0 && profile.DroppedFranchiseKeys.Contains(franchiseKey))
            {
                score -= EarlyDropFranchisePenalty;
            }
        }

        // Explicit rating adjustment (0-10 normalized scale; 0-10 plugin ratings take precedence).
        if (profile.ExplicitRatings.Count > 0)
        {
            var titleKey = RecommendationGenreHelpers.NormalizeTitleKey(candidate.Title);
            double? explicitScore = null;
            if (candidate.TmdbId is > 0 && profile.ExplicitRatings.TryGetValue($"tmdb:{candidate.MediaType}:{candidate.TmdbId}", out var byTmdb))
            {
                explicitScore = byTmdb;
            }
            else if (titleKey.Length > 0 && profile.ExplicitRatings.TryGetValue(titleKey, out var byTitle))
            {
                explicitScore = byTitle;
            }
            else if (franchiseKey.Length >= RatioQuotaSelector.FranchiseDedupMinKeyLength && profile.ExplicitRatings.TryGetValue(franchiseKey, out var byFranchise))
            {
                explicitScore = byFranchise;
            }

            if (explicitScore is { } r)
            {
                if (r >= ExplicitRatingPositiveThreshold)
                {
                    score += ExplicitRatingPositiveBoost;
                }
                else if (r <= ExplicitRatingNegativeThreshold)
                {
                    score += ExplicitRatingNegativePenalty;
                }
            }
        }

        // Language affinity penalty when user has >= 5 language-tagged watches and candidate language is unmatched.
        if (profile.PreferredLanguages.Count > 0
            && profile.LanguageTaggedWatchCount >= LanguageAffinityMinTaggedWatches
            && !string.IsNullOrWhiteSpace(candidate.OriginalLanguage))
        {
            var lang = candidate.OriginalLanguage.Trim().ToLowerInvariant();
            if (lang.Length >= 2 && !profile.PreferredLanguages.ContainsKey(lang))
            {
                score += LanguageAffinityUnmatchedPenalty;
            }
        }

        // Favorite people boost (bounded +4.0).
        if (profile.FavoritePeople.Count > 0 && candidate.People.Count > 0)
        {
            var matches = candidate.People.Count(p => !string.IsNullOrWhiteSpace(p) && profile.FavoritePeople.Contains(p.Trim()));
            if (matches > 0)
            {
                score += Math.Min(4.0, matches * 2.0);
            }
        }

        // Subscribed DE streaming provider demotion (when configured and not hard-excluded).
        if (!cfg.ExcludeSubscribedProviders
            && cfg.SubscribedStreamingProviders.Count > 0
            && candidate.StreamingProviders.Count > 0)
        {
            var subSet = new HashSet<string>(
                cfg.SubscribedStreamingProviders.Where(p => !string.IsNullOrWhiteSpace(p)).Select(p => p.Trim()),
                StringComparer.OrdinalIgnoreCase);
            if (candidate.StreamingProviders.Any(p => !string.IsNullOrWhiteSpace(p) && subSet.Contains(p.Trim())))
            {
                score += SubscribedProviderDemotePenalty;
            }
        }

        // Optional soft-proportional library boost when library shares are populated.
        if (profile.LibraryShares.Count > 0)
        {
            double share = 0.0;
            if (!string.IsNullOrWhiteSpace(candidate.LibraryId) && profile.LibraryShares.TryGetValue(candidate.LibraryId, out var byId))
            {
                share = byId;
            }
            else if (!string.IsNullOrWhiteSpace(candidate.LibraryName) && profile.LibraryShares.TryGetValue(candidate.LibraryName, out var byName))
            {
                share = byName;
            }

            if (share > 0.0)
            {
                score += Math.Clamp(share * ProportionalLibraryWeighter.MaxLibraryBoost, 0.0, ProportionalLibraryWeighter.MaxLibraryBoost);
            }
        }

        return new RankedRecommendation(candidate, Math.Round(score, 2), bayesian, normalizedGenres, franchiseKey);
    }

    /// <summary>Filters excluded tags/languages/watched/in-progress items, scores, and sorts descending.</summary>
    public static IReadOnlyList<RankedRecommendation> ScoreAndRank(
        IEnumerable<RecommendationCandidate> candidates,
        UserTasteSummary profile,
        RecommendationProfileConfig? config = null)
    {
        ArgumentNullException.ThrowIfNull(candidates);
        ArgumentNullException.ThrowIfNull(profile);
        var cfg = config ?? new RecommendationProfileConfig();

        var excludedLangs = new HashSet<string>(
            cfg.ExcludedLanguages.Where(l => !string.IsNullOrWhiteSpace(l)).Select(l => l.Trim()),
            StringComparer.OrdinalIgnoreCase);

        var deduped = ProportionalLibraryWeighter.DeduplicateCandidatesByLibraryPriority(
            candidates,
            profile.LibraryModes.Count > 0 ? profile.LibraryModes : null,
            profile.LibraryShares.Count > 0 ? profile.LibraryShares : null);

        var results = new List<RankedRecommendation>();
        var subscribedSet = cfg.ExcludeSubscribedProviders && cfg.SubscribedStreamingProviders.Count > 0
            ? new HashSet<string>(
                cfg.SubscribedStreamingProviders.Where(p => !string.IsNullOrWhiteSpace(p)).Select(p => p.Trim()),
                StringComparer.OrdinalIgnoreCase)
            : null;
        foreach (var candidate in deduped)
        {
            if (RecommendationGenreHelpers.IsJunkTitle(candidate.Title))
            {
                continue;
            }

            if (RecommendationGenreHelpers.HasExcludedTag(candidate.Tags, cfg.ExcludedTags))
            {
                continue;
            }

            if (candidate.Genres.Any(RecommendationGenreHelpers.IsNoiseGenre))
            {
                continue;
            }

            if (excludedLangs.Count > 0
                && !string.IsNullOrWhiteSpace(candidate.OriginalLanguage)
                && excludedLangs.Contains(candidate.OriginalLanguage.Trim()))
            {
                continue;
            }

            if (subscribedSet is not null
                && candidate.StreamingProviders.Any(p => !string.IsNullOrWhiteSpace(p) && subscribedSet.Contains(p.Trim())))
            {
                continue;
            }

            if (cfg.MinRating > 0.0 && candidate.Rating is { } rating && rating < cfg.MinRating)
            {
                continue;
            }

            if (cfg.MinEpisodes > 0
                && candidate.MediaType.Equals("series", StringComparison.OrdinalIgnoreCase)
                && candidate.EpisodeCount is { } eps
                && eps < cfg.MinEpisodes)
            {
                continue;
            }

            if (cfg.MinYear > 0 && candidate.Year is > 0 && candidate.Year.Value < cfg.MinYear)
            {
                continue;
            }

            if (cfg.MaxYear > 0 && candidate.Year is > 0 && candidate.Year.Value > cfg.MaxYear)
            {
                continue;
            }

            var titleKey = RecommendationGenreHelpers.NormalizeTitleKey(candidate.Title);
            var franchiseKey = RecommendationGenreHelpers.NormalizeFranchiseKey(candidate.Title);
            if (!candidate.IsContinuingNewEpisodes)
            {
                var matchesWatched = (titleKey.Length > 0 && profile.WatchedKeys.Contains(titleKey))
                    || (franchiseKey.Length >= RatioQuotaSelector.FranchiseDedupMinKeyLength && profile.WatchedKeys.Contains(franchiseKey));
                var matchesInProgress = (titleKey.Length > 0 && profile.InProgressKeys.Contains(titleKey))
                    || (franchiseKey.Length >= RatioQuotaSelector.FranchiseDedupMinKeyLength && profile.InProgressKeys.Contains(franchiseKey));
                if (cfg.ExcludeWatched && matchesWatched)
                {
                    continue;
                }

                if (cfg.ExcludeInProgress && matchesInProgress)
                {
                    continue;
                }
            }

            results.Add(Score(candidate, profile, cfg));
        }

        var ordered = results
            .OrderByDescending(r => r.Score)
            .ThenByDescending(r => r.BayesianRating)
            .ToList();
        return RecommendationPoolMetrics.PopulateMatchPercents(ordered);
    }
}
