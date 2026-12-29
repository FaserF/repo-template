namespace FaserF.Jellyfin.Common.Recommendations;

/// <summary>
/// Implements soft-proportional library weighting and mirror-library deduplication from
/// Recommendation Spec v2.0 (<c>libraryProportionality</c>).
/// </summary>
public static class ProportionalLibraryWeighter
{
    public const double MovieEngagementUnits = 4.0;
    public const double ObservedShareWeight = 0.85;
    public const double UniformShareWeight = 0.15;
    public const double DedupOnlyMaxShare = 0.15;
    public const double DedupOnlyFloorShare = 0.02;
    public const double MaxLibraryBoost = 8.0;

    public static readonly IReadOnlySet<string> ExcludedCollectionTypes = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
    {
        "books",
        "playlists",
        "music",
        "photos",
        "boxsets",
    };

    public static readonly IReadOnlyList<string> ExcludedNamePatterns =
    [
        "misc",
        "z-misc",
        "youtube",
        "podcasts",
        "playlist",
        "sammlung",
        "collection",
        "bücher",
        "books",
        "manga",
    ];

    public static readonly IReadOnlyList<string> MirrorSuffixPatterns =
    [
        "(emby)",
        "(silo)",
        "(mirror)",
        "(archive)",
        "emby",
    ];

    /// <summary>Classifies a library into <c>primary</c>, <c>dedup_only</c>, or <c>excluded</c>.</summary>
    public static LibraryWeightMode ClassifyLibrary(string name, string collectionType)
    {
        if (!string.IsNullOrWhiteSpace(collectionType) && ExcludedCollectionTypes.Contains(collectionType.Trim()))
        {
            return LibraryWeightMode.Excluded;
        }

        var lowName = (name ?? string.Empty).Trim().ToLowerInvariant();
        if (ExcludedNamePatterns.Any(p => lowName.Contains(p, StringComparison.OrdinalIgnoreCase)))
        {
            return LibraryWeightMode.Excluded;
        }

        if (MirrorSuffixPatterns.Any(p => lowName.EndsWith(p, StringComparison.OrdinalIgnoreCase) || lowName.Contains(p, StringComparison.OrdinalIgnoreCase)))
        {
            return LibraryWeightMode.DedupOnly;
        }

        return LibraryWeightMode.Primary;
    }

    /// <summary>Computes soft-proportional effective shares across all libraries.</summary>
    public static IReadOnlyList<LibraryWeightResult> ComputeWeights(IEnumerable<LibraryEngagementInput> libraries)
    {
        ArgumentNullException.ThrowIfNull(libraries);
        var list = libraries.ToList();
        var classified = list
            .Select(lib => (
                Lib: lib,
                Mode: ClassifyLibrary(lib.Name, lib.CollectionType),
                Units: Math.Max(0, lib.WatchedEpisodes) + (Math.Max(0, lib.WatchedMovies) * MovieEngagementUnits)))
            .ToList();

        var primaryItems = classified.Where(c => c.Mode == LibraryWeightMode.Primary).ToList();
        var primaryUnitsSum = primaryItems.Sum(c => c.Units);
        var primaryCount = primaryItems.Count;
        var allEligibleUnitsSum = classified.Where(c => c.Mode != LibraryWeightMode.Excluded).Sum(c => c.Units);

        var results = new List<LibraryWeightResult>(classified.Count);
        foreach (var (lib, mode, units) in classified)
        {
            if (mode == LibraryWeightMode.Excluded)
            {
                results.Add(new LibraryWeightResult(lib.Name, lib.CollectionType, mode, 0.0, 0.0, 0.0, lib.LibraryId));
                continue;
            }

            if (mode == LibraryWeightMode.Primary)
            {
                var uniform = primaryCount > 0 ? 1.0 / primaryCount : 0.0;
                var observed = primaryUnitsSum > 0.0 ? units / primaryUnitsSum : uniform;
                var effective = (ObservedShareWeight * observed) + (UniformShareWeight * uniform);
                results.Add(new LibraryWeightResult(lib.Name, lib.CollectionType, mode, units, observed, effective, lib.LibraryId));
                continue;
            }

            // DedupOnly mirror libraries remain eligible for unique secondary gems with clamped share [0.02..0.15].
            var rawMirrorShare = allEligibleUnitsSum > 0.0 ? units / allEligibleUnitsSum : 0.0;
            var clampedMirrorShare = Math.Clamp(rawMirrorShare, DedupOnlyFloorShare, DedupOnlyMaxShare);
            results.Add(new LibraryWeightResult(lib.Name, lib.CollectionType, mode, units, rawMirrorShare, clampedMirrorShare, lib.LibraryId));
        }

        return results;
    }

    /// <summary>
    /// Deduplicates candidates by TMDb ID or normalized title+mediaType, preferring primary libraries
    /// and higher effective library share while keeping unique secondary gems eligible.
    /// </summary>
    public static IReadOnlyList<RecommendationCandidate> DeduplicateCandidatesByLibraryPriority(
        IEnumerable<RecommendationCandidate> candidates,
        IReadOnlyDictionary<string, LibraryWeightMode>? libraryModes = null,
        IReadOnlyDictionary<string, double>? libraryShares = null)
    {
        ArgumentNullException.ThrowIfNull(candidates);
        var bestByKey = new Dictionary<string, RecommendationCandidate>(StringComparer.OrdinalIgnoreCase);

        foreach (var candidate in candidates)
        {
            var mode = ResolveMode(candidate, libraryModes);
            if (mode == LibraryWeightMode.Excluded)
            {
                continue;
            }

            var key = candidate.TmdbId is > 0
                ? $"tmdb:{candidate.MediaType}:{candidate.TmdbId}"
                : $"title:{candidate.MediaType}:{RecommendationGenreHelpers.NormalizeTitleKey(candidate.Title)}";

            if (!bestByKey.TryGetValue(key, out var existing))
            {
                bestByKey[key] = candidate;
                continue;
            }

            if (PriorityTuple(candidate, libraryModes, libraryShares).CompareTo(PriorityTuple(existing, libraryModes, libraryShares)) > 0)
            {
                bestByKey[key] = candidate;
            }
        }

        return bestByKey.Values.ToList();
    }

    private static (int ModeRank, double Share, double Rating) PriorityTuple(
        RecommendationCandidate candidate,
        IReadOnlyDictionary<string, LibraryWeightMode>? libraryModes,
        IReadOnlyDictionary<string, double>? libraryShares)
    {
        var mode = ResolveMode(candidate, libraryModes);
        var modeRank = mode switch
        {
            LibraryWeightMode.Primary => 2,
            LibraryWeightMode.DedupOnly => 1,
            _ => 0,
        };
        var share = ResolveShare(candidate, libraryShares);
        return (modeRank, share, candidate.Rating ?? 0.0);
    }

    private static LibraryWeightMode ResolveMode(
        RecommendationCandidate candidate,
        IReadOnlyDictionary<string, LibraryWeightMode>? libraryModes)
    {
        if (libraryModes is null)
        {
            return LibraryWeightMode.Primary;
        }

        if (!string.IsNullOrWhiteSpace(candidate.LibraryId) && libraryModes.TryGetValue(candidate.LibraryId, out var byId))
        {
            return byId;
        }

        if (!string.IsNullOrWhiteSpace(candidate.LibraryName) && libraryModes.TryGetValue(candidate.LibraryName, out var byName))
        {
            return byName;
        }

        return LibraryWeightMode.Primary;
    }

    private static double ResolveShare(
        RecommendationCandidate candidate,
        IReadOnlyDictionary<string, double>? libraryShares)
    {
        if (libraryShares is null)
        {
            return 0.0;
        }

        if (!string.IsNullOrWhiteSpace(candidate.LibraryId) && libraryShares.TryGetValue(candidate.LibraryId, out var byId))
        {
            return byId;
        }

        if (!string.IsNullOrWhiteSpace(candidate.LibraryName) && libraryShares.TryGetValue(candidate.LibraryName, out var byName))
        {
            return byName;
        }

        return 0.0;
    }
}
