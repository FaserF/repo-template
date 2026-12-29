using System.Text.Json;
using FaserF.Jellyfin.Common.Recommendations;
using Xunit;

namespace FaserF.Jellyfin.Common.Tests;

public class RecommendationSpecConformanceTests
{
    private static JsonDocument LoadSpec()
    {
        var path = Path.GetFullPath(Path.Combine(
            AppContext.BaseDirectory, "..", "..", "..", "..", "..",
            "shared", "recommendation-spec", "recommendation-spec.json"));
        return JsonDocument.Parse(File.ReadAllText(path));
    }

    private static JsonElement GetVector(JsonDocument doc, string id) =>
        doc.RootElement.GetProperty("testVectors")
            .EnumerateArray()
            .First(v => v.GetProperty("id").GetString() == id);

    [Fact]
    public void Vector1_ScoringAcclaimedVsFluke_MatchesExactly()
    {
        using var doc = LoadSpec();
        var vec = GetVector(doc, "scoring_acclaimed_vs_fluke");

        var genreWeights = vec.GetProperty("profile").GetProperty("genreWeights")
            .EnumerateObject()
            .ToDictionary(p => p.Name, p => p.Value.GetDouble(), StringComparer.OrdinalIgnoreCase);

        var profile = new UserTasteSummary
        {
            GenreWeights = genreWeights,
            AnimeAffinityRatio = vec.GetProperty("profile").GetProperty("animeAffinityRatio").GetDouble(),
        };

        var config = new RecommendationProfileConfig
        {
            MinEpisodes = vec.GetProperty("config").GetProperty("minEpisodes").GetInt32(),
            EarlyDropPenalty = vec.GetProperty("config").GetProperty("earlyDropPenalty").GetBoolean(),
        };

        foreach (var candEl in vec.GetProperty("candidates").EnumerateArray())
        {
            var candidate = ParseCandidate(candEl);
            var expected = candEl.GetProperty("expectedScore").GetDouble();
            var ranked = TasteScorer.Score(candidate, profile, config);
            Assert.Equal(expected, ranked.Score, 2);
        }
    }

    [Fact]
    public void Vector2_EarlyDropDetectionAndPenalty_MatchesExactly()
    {
        using var doc = LoadSpec();
        var vec = GetVector(doc, "early_drop_detection_and_penalty");

        var history = vec.GetProperty("history").EnumerateArray().Select(h => new WatchHistoryEntry
        {
            Title = h.GetProperty("title").GetString()!,
            MediaType = h.GetProperty("mediaType").GetString()!,
            PlayedEpisodes = h.GetProperty("playedEpisodes").GetInt32(),
            TotalEpisodes = h.GetProperty("totalEpisodes").GetInt32(),
            DaysSinceLastPlayed = h.GetProperty("daysSinceLastPlayed").GetDouble(),
            Genres = h.GetProperty("genres").EnumerateArray().Select(g => g.GetString()!).ToList(),
        }).ToList();

        var summary = WatchDepthAnalyzer.Analyze(history);
        var expected = vec.GetProperty("expected");

        Assert.Equal(
            expected.GetProperty("droppedEarly").EnumerateArray().Select(x => x.GetString()!),
            summary.DroppedEarlyTitles);

        Assert.Equal(
            expected.GetProperty("droppedFranchiseKeys").EnumerateArray().Select(x => x.GetString()!).ToHashSet(),
            summary.DroppedFranchiseKeys);

        Assert.Equal(
            expected.GetProperty("inProgressKeys").EnumerateArray().Select(x => x.GetString()!).ToHashSet(),
            summary.InProgressKeys);

        foreach (var prop in expected.GetProperty("earlyDropGenrePenalties").EnumerateObject())
        {
            Assert.True(summary.EarlyDropGenrePenalties.TryGetValue(prop.Name, out var actual));
            Assert.Equal(prop.Value.GetDouble(), actual, 4);
        }

        var candEl = expected.GetProperty("candidateScoreWithPenalty");
        var ranked = TasteScorer.Score(ParseCandidate(candEl), summary);
        Assert.Equal(candEl.GetProperty("expectedScore").GetDouble(), ranked.Score, 2);
    }

    [Fact]
    public void Vector3_Quota2D_80_20_Series_60_40_Anime_MatchesExactly()
    {
        using var doc = LoadSpec();
        var vec = GetVector(doc, "quota_2d_80_20_series_60_40_anime");
        var targets = RatioQuotaSelector.ComputeTargets(
            vec.GetProperty("totalCount").GetInt32(),
            vec.GetProperty("seriesRatioPct").GetInt32(),
            vec.GetProperty("animeRatioPct").GetInt32());

        var exp = vec.GetProperty("expectedBuckets");
        Assert.Equal(exp.GetProperty("seriesAnime").GetInt32(), targets.SeriesAnime);
        Assert.Equal(exp.GetProperty("seriesNonAnime").GetInt32(), targets.SeriesNonAnime);
        Assert.Equal(exp.GetProperty("movieAnime").GetInt32(), targets.MovieAnime);
        Assert.Equal(exp.GetProperty("movieNonAnime").GetInt32(), targets.MovieNonAnime);

        // Verify actual selection enforces franchise dedup (minLen=5) and exact bucket picks.
        var pool = new List<RankedRecommendation>();
        for (var i = 0; i < 6; i++)
        {
            pool.Add(MakeRanked($"AnimeSeries{i} Alpha", "series", true, 90 - i));
            pool.Add(MakeRanked($"LiveSeries{i} Beta", "series", false, 88 - i));
            pool.Add(MakeRanked($"AnimeMovie{i} Gamma", "movie", true, 86 - i));
            pool.Add(MakeRanked($"LiveMovie{i} Delta", "movie", false, 84 - i));
        }

        pool.Add(MakeRanked("AnimeSeries0 Alpha: Season 2", "series", true, 99));

        var selected = RatioQuotaSelector.Select(pool, 10, 80, 60);
        Assert.Equal(10, selected.Count);
        Assert.Equal(5, selected.Count(r => r.Candidate.MediaType == "series" && r.Candidate.IsAnime));
        Assert.Equal(3, selected.Count(r => r.Candidate.MediaType == "series" && !r.Candidate.IsAnime));
        Assert.Equal(1, selected.Count(r => r.Candidate.MediaType == "movie" && r.Candidate.IsAnime));
        Assert.Equal(1, selected.Count(r => r.Candidate.MediaType == "movie" && !r.Candidate.IsAnime));
    }

    [Fact]
    public void Vector4_QuotaAutoModeAndTagExclusion_MatchesExactly()
    {
        using var doc = LoadSpec();
        var vec = GetVector(doc, "quota_auto_mode_and_tag_exclusion");
        var excludedTags = vec.GetProperty("excludedTags").EnumerateArray().Select(t => t.GetString()!).ToList();
        var fallback = vec.GetProperty("fallbackWhenEmpty");
        var config = new RecommendationProfileConfig
        {
            SeriesRatioPct = fallback.GetProperty("seriesRatioPct").GetInt32(),
            AnimeRatioPct = fallback.GetProperty("animeRatioPct").GetInt32(),
            ExcludedTags = excludedTags,
        };

        var emptySummary = WatchDepthAnalyzer.Analyze([], config);
        Assert.Equal(fallback.GetProperty("resolvedSeriesRatioPct").GetInt32(), emptySummary.ResolvedSeriesRatioPct);
        Assert.Equal(fallback.GetProperty("resolvedAnimeRatioPct").GetInt32(), emptySummary.ResolvedAnimeRatioPct);

        var sample = vec.GetProperty("excludedItemSample");
        var sampleTags = sample.GetProperty("tags").EnumerateArray().Select(t => t.GetString()!).ToList();
        Assert.True(RecommendationGenreHelpers.HasExcludedTag(sampleTags, excludedTags));

        var filteredSummary = WatchDepthAnalyzer.Analyze(
        [
            new WatchHistoryEntry
            {
                Title = sample.GetProperty("title").GetString()!,
                MediaType = "series",
                PlayedEpisodes = 12,
                TotalEpisodes = 12,
                IsCompleted = true,
                Genres = ["Drama"],
                Tags = sampleTags,
            },
        ], config);
        Assert.Empty(filteredSummary.GenreWeights);

        var ranked = TasteScorer.ScoreAndRank(
        [
            new RecommendationCandidate
            {
                Title = sample.GetProperty("title").GetString()!,
                MediaType = "series",
                Rating = 9.0,
                VoteCount = 500,
                Genres = ["Drama"],
                Tags = sampleTags,
            },
        ], filteredSummary, config);
        Assert.Empty(ranked);
    }

    [Fact]
    public void Vector5_ContinuingAnimeNewEpisodesIgnoringS00_MatchesExactly()
    {
        using var doc = LoadSpec();
        var vec = GetVector(doc, "continuing_anime_new_episodes_after_90d_hiatus_ignoring_s00_specials");

        foreach (var el in vec.GetProperty("series").EnumerateArray())
        {
            var input = new ContinuingSeriesInput
            {
                Title = el.GetProperty("title").GetString()!,
                IsAnime = el.GetProperty("isAnime").GetBoolean(),
                IsFavorite = el.GetProperty("isFavorite").GetBoolean(),
                LastPlayedDaysAgo = el.GetProperty("lastPlayedDaysAgo").GetDouble(),
                PlayedRegularEpisodes = el.GetProperty("playedRegularEpisodes").GetInt32(),
                TotalRegularEpisodes = el.GetProperty("totalRegularEpisodes").GetInt32(),
                MaxEpisodePlayCount = el.GetProperty("maxEpisodePlayCount").GetInt32(),
                NewRegularEpisodes = el.GetProperty("newRegularEpisodes").EnumerateArray()
                    .Select(ep => new EpisodeReleaseEntry(
                        ep.GetProperty("season").GetInt32(),
                        ep.GetProperty("episode").GetInt32(),
                        ep.GetProperty("addedDaysAgo").GetDouble(),
                        ep.GetProperty("premiereDaysAgo").GetDouble()))
                    .ToList(),
                NewSpecialEpisodes = el.GetProperty("newSpecialEpisodes").EnumerateArray()
                    .Select(ep => new EpisodeReleaseEntry(
                        ep.GetProperty("season").GetInt32(),
                        ep.GetProperty("episode").GetInt32(),
                        ep.GetProperty("addedDaysAgo").GetDouble(),
                        ep.GetProperty("premiereDaysAgo").GetDouble()))
                    .ToList(),
            };

            var match = ContinuingSeriesDetector.Evaluate(input);
            Assert.Equal(el.GetProperty("expectedEligible").GetBoolean(), match.IsEligible);
            Assert.Equal(el.GetProperty("expectedNewCount").GetInt32(), match.NewEpisodeCount);
            if (el.TryGetProperty("expectedWindowDays", out var winEl))
            {
                Assert.Equal(winEl.GetInt32(), match.WindowDays);
            }
        }
    }

    [Fact]
    public void Vector6_ProportionalLibraryWeightingAndMirrorDedup_MatchesExactly()
    {
        using var doc = LoadSpec();
        var vec = GetVector(doc, "proportional_library_weighting_and_silo_emby_dedup");
        var libEls = vec.GetProperty("libraries").EnumerateArray().ToList();

        var inputs = libEls.Select(l => new LibraryEngagementInput(
            l.GetProperty("name").GetString()!,
            l.GetProperty("collectionType").GetString()!,
            l.GetProperty("watchedEpisodes").GetInt32(),
            l.GetProperty("watchedMovies").GetInt32())).ToList();

        var weights = ProportionalLibraryWeighter.ComputeWeights(inputs)
            .ToDictionary(w => w.Name, StringComparer.OrdinalIgnoreCase);

        foreach (var el in libEls)
        {
            var name = el.GetProperty("name").GetString()!;
            var expectedMode = el.GetProperty("expectedMode").GetString()! switch
            {
                "primary" => LibraryWeightMode.Primary,
                "dedup_only" => LibraryWeightMode.DedupOnly,
                "excluded" => LibraryWeightMode.Excluded,
                var other => throw new InvalidOperationException($"Unknown mode: {other}"),
            };

            Assert.Equal(expectedMode, weights[name].Mode);
            Assert.Equal(el.GetProperty("expectedEffectiveShare").GetDouble(), weights[name].EffectiveShare, 4);
        }

        // Verify primary wins on duplicate TMDb ID while unique secondary gem stays eligible.
        var modes = weights.ToDictionary(kv => kv.Key, kv => kv.Value.Mode, StringComparer.OrdinalIgnoreCase);
        var shares = weights.ToDictionary(kv => kv.Key, kv => kv.Value.EffectiveShare, StringComparer.OrdinalIgnoreCase);
        var deduped = ProportionalLibraryWeighter.DeduplicateCandidatesByLibraryPriority(
        [
            new RecommendationCandidate { Title = "Shared Film", MediaType = "movie", TmdbId = 42, LibraryName = "Movies (Silo)", Rating = 8.0 },
            new RecommendationCandidate { Title = "Shared Film", MediaType = "movie", TmdbId = 42, LibraryName = "Movies", Rating = 8.0 },
            new RecommendationCandidate { Title = "Unique Silo Gem", MediaType = "movie", TmdbId = 99, LibraryName = "Movies (Silo)", Rating = 8.5 },
            new RecommendationCandidate { Title = "Book Entry", MediaType = "movie", TmdbId = 100, LibraryName = "Books and Mangas", Rating = 9.0 },
        ], modes, shares);

        Assert.Equal(2, deduped.Count);
        Assert.Equal("Movies", deduped.First(c => c.TmdbId == 42).LibraryName);
        Assert.Contains(deduped, c => c.TmdbId == 99);
    }

    [Fact]
    public void Vector7_RewatchDepthAndEraLengthCurves_MatchesExactly()
    {
        using var doc = LoadSpec();
        var vec = GetVector(doc, "rewatch_depth_and_era_length_affinity_curve");

        var rw = vec.GetProperty("rewatchInput");
        Assert.Equal(
            rw.GetProperty("expectedRewatchBonus").GetDouble(),
            WatchDepthAnalyzer.ComputeSeriesRewatchBonus(
                rw.GetProperty("maxPlayCount").GetInt32(),
                rw.GetProperty("rewatchEpisodeCount").GetInt32()),
            2);

        var era = vec.GetProperty("eraCurve");
        var p25 = era.GetProperty("p25Year").GetDouble();
        var med = era.GetProperty("medianYear").GetDouble();
        var p75 = era.GetProperty("p75Year").GetDouble();
        Assert.Equal(
            era.GetProperty("expectedExactMedianBonus").GetDouble(),
            TasteScorer.ComputeEraAffinityBonus(era.GetProperty("candidateExactMedianYear").GetDouble(), p25, med, p75),
            2);
        Assert.Equal(
            era.GetProperty("expectedFarOldBonus").GetDouble(),
            TasteScorer.ComputeEraAffinityBonus(era.GetProperty("candidateFarOldYear").GetDouble(), p25, med, p75),
            2);

        var len = vec.GetProperty("lengthCurve");
        var medEps = len.GetProperty("medianEpisodes").GetDouble();
        Assert.Equal(
            len.GetProperty("expectedAtMedianBonus").GetDouble(),
            TasteScorer.ComputeLengthAffinityBonus(len.GetProperty("candidateAtMedianEpisodes").GetDouble(), medEps),
            2);
        Assert.Equal(
            len.GetProperty("expectedTinyBonus").GetDouble(),
            TasteScorer.ComputeLengthAffinityBonus(len.GetProperty("candidateTinyEpisodes").GetDouble(), medEps),
            1);
    }

    [Fact]
    public void GenreNormalizationAndEveningPresetsWork()
    {
        Assert.Equal(["Crime"], RecommendationGenreHelpers.NormalizeGenre("Krimi"));
        Assert.Equal(["Science Fiction", "Fantasy"], RecommendationGenreHelpers.NormalizeGenre("Sci-Fi & Fantasy"));
        Assert.Equal(["Crime"], RecommendationGenreHelpers.NormalizeTmdbGenreId(80));
        Assert.True(RecommendationGenreHelpers.IsNoiseGenre("Talk"));
        Assert.Equal("Example Show", RecommendationGenreHelpers.CleanDisplayTitle("Example Show (2023)"));
        Assert.Equal("sample saga", RecommendationGenreHelpers.NormalizeFranchiseKey("Sample Saga: Return of Echo"));
        Assert.True(RecommendationGenreHelpers.IsLikelyAnime(false, ["Animation"], null, null, "ja"));

        var items = new[]
        {
            MakeRanked("Short Anime", "series", true, 80, episodeRuntimeMin: 24, episodeCount: 12, bayesian: 7.4),
            MakeRanked("Long Drama", "series", false, 82, episodeRuntimeMin: 50, episodeCount: 20, bayesian: 7.6, continuing: true),
            MakeRanked("Top Film", "movie", false, 85, bayesian: 7.8),
        };

        Assert.Single(EveningPresetSelector.Filter(items, EveningPresetId.CatchUpNew));
        Assert.Single(EveningPresetSelector.Filter(items, EveningPresetId.Anime));
        Assert.Equal("anime", EveningPresetSelector.NormalizeKey("quick_anime"));
        Assert.Equal("anime", EveningPresetSelector.FindByKey("quick_anime")?.Key);
        Assert.Equal(2, EveningPresetSelector.Filter(items, EveningPresetId.BingeSeries).Count);
        Assert.Single(EveningPresetSelector.Filter(items, EveningPresetId.MovieNight));
        Assert.Equal(3, EveningPresetSelector.Filter(items, EveningPresetId.HiddenGems).Count);
        Assert.Equal(3, EveningPresetSelector.Filter(items, EveningPresetId.Surprise).Count);
        Assert.Equal(3, EveningPresetSelector.Filter(items, EveningPresetId.All).Count);
    }

    [Fact]
    public void Vector8_SpecV21ParityChecks_MatchExactly()
    {
        using var doc = LoadSpec();
        var vec = GetVector(doc, "v21_era_midpoint_and_bulk_import_and_keys");

        var era = vec.GetProperty("eraMidpoint");
        Assert.Equal(
            era.GetProperty("expectedBonus").GetDouble(),
            TasteScorer.ComputeEraAffinityBonus(
                era.GetProperty("candidateYear").GetDouble(),
                era.GetProperty("p25Year").GetDouble(),
                era.GetProperty("medianYear").GetDouble(),
                era.GetProperty("p75Year").GetDouble()),
            2);

        var bulk = vec.GetProperty("bulkImportSeries");
        var bulkEps = Enumerable.Range(1, bulk.GetProperty("newEpisodeCount").GetInt32())
            .Select(ep => new EpisodeReleaseEntry(1, ep, 1, 1))
            .ToList();
        var bulkMatch = ContinuingSeriesDetector.Evaluate(new ContinuingSeriesInput
        {
            Title = bulk.GetProperty("title").GetString()!,
            PlayedRegularEpisodes = bulk.GetProperty("playedRegularEpisodes").GetInt32(),
            TotalRegularEpisodes = bulk.GetProperty("totalRegularEpisodes").GetInt32(),
            NewRegularEpisodes = bulkEps,
        });
        Assert.Equal(bulk.GetProperty("expectedEligible").GetBoolean(), bulkMatch.IsEligible);

        var emby = vec.GetProperty("standaloneEmbyLibrary");
        Assert.Equal(
            LibraryWeightMode.DedupOnly,
            ProportionalLibraryWeighter.ClassifyLibrary(
                emby.GetProperty("name").GetString()!,
                emby.GetProperty("collectionType").GetString()!));

        foreach (var fk in vec.GetProperty("franchiseKeys").EnumerateArray())
        {
            Assert.Equal(
                fk.GetProperty("expected").GetString(),
                RecommendationGenreHelpers.NormalizeFranchiseKey(fk.GetProperty("input").GetString()));
        }

        var mp = vec.GetProperty("matchPercent");
        Assert.Equal(
            mp.GetProperty("expected").GetInt32(),
            RecommendationPoolMetrics.ComputeMatchPercent(
                mp.GetProperty("score").GetDouble(),
                mp.GetProperty("minScore").GetDouble(),
                mp.GetProperty("maxScore").GetDouble()));

        var alias = vec.GetProperty("presetAlias");
        Assert.Equal(
            alias.GetProperty("expectedCanonicalId").GetString(),
            EveningPresetSelector.NormalizeKey(alias.GetProperty("input").GetString()));
    }

    private static RecommendationCandidate ParseCandidate(JsonElement el) => new()
    {
        Title = el.GetProperty("title").GetString()!,
        MediaType = el.GetProperty("mediaType").GetString()!,
        Rating = el.GetProperty("rating").ValueKind == JsonValueKind.Null ? null : el.GetProperty("rating").GetDouble(),
        VoteCount = el.GetProperty("voteCount").GetInt32(),
        Genres = el.GetProperty("genres").EnumerateArray().Select(g => g.GetString()!).ToList(),
        HasOverview = el.GetProperty("hasOverview").GetBoolean(),
        TmdbId = el.GetProperty("tmdbId").ValueKind == JsonValueKind.Null ? null : el.GetProperty("tmdbId").GetInt32(),
        IsLocalLibrary = el.GetProperty("isLocalLibrary").GetBoolean(),
        IsAnime = el.GetProperty("isAnime").GetBoolean(),
        EpisodeCount = el.GetProperty("episodeCount").ValueKind == JsonValueKind.Null ? null : el.GetProperty("episodeCount").GetInt32(),
        Year = el.GetProperty("year").ValueKind == JsonValueKind.Null ? null : el.GetProperty("year").GetInt32(),
    };

    private static RankedRecommendation MakeRanked(
        string title,
        string mediaType,
        bool isAnime,
        double score,
        int? episodeRuntimeMin = null,
        int? episodeCount = null,
        double bayesian = 7.0,
        bool continuing = false) =>
        new(
            new RecommendationCandidate
            {
                Title = title,
                MediaType = mediaType,
                IsAnime = isAnime,
                EpisodeRuntimeMin = episodeRuntimeMin,
                EpisodeCount = episodeCount,
                IsContinuingNewEpisodes = continuing,
            },
            score,
            bayesian,
            [],
            RecommendationGenreHelpers.NormalizeFranchiseKey(title));
}
