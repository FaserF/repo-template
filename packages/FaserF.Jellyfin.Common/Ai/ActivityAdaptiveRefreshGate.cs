namespace FaserF.Jellyfin.Common.Ai;

/// <summary>
/// Implements the canonical <c>adaptiveRefreshPolicy</c> from
/// <c>shared/ai-spec/omniroute-spec.json</c>.
/// </summary>
public sealed class ActivityAdaptiveRefreshGate
{
    public const double DefaultActiveConsumerWindowDays = 45.0;

    public static readonly IReadOnlyList<string> DefaultExcludedAccountSubstrings =
    [
        "e2e-test",
        "smoke-test",
        "bot-test",
    ];

    public static readonly IReadOnlyList<string> DefaultConsumerSurfaces =
    [
        "launcher_home",
        "launcher_quick_picker",
        "streamhub_ui",
        "newsletter",
        "aisearch",
    ];

    private sealed record TierSpec(
        AdaptiveActivityTier Tier,
        double? MaxInactiveDays,
        double? MinRefreshHours,
        double? UnchangedDeltaMaxHours,
        bool BackgroundAllowed);

    private static readonly IReadOnlyList<TierSpec> DecayTiers =
    [
        new(AdaptiveActivityTier.Active, 3.0, 24.0, 72.0, true),
        new(AdaptiveActivityTier.Moderate, 14.0, 72.0, 168.0, true),
        new(AdaptiveActivityTier.Low, 30.0, 168.0, 336.0, true),
        new(AdaptiveActivityTier.Dormant, null, null, null, false),
    ];

    private readonly double _activeConsumerWindowDays;
    private readonly IReadOnlyList<string> _excludedSubstrings;
    private readonly bool _skipHiddenAccounts;
    private readonly bool _skipDisabledAccounts;

    public ActivityAdaptiveRefreshGate(
        double activeConsumerWindowDays = DefaultActiveConsumerWindowDays,
        IReadOnlyList<string>? excludedAccountSubstrings = null,
        bool skipHiddenAccounts = true,
        bool skipDisabledAccounts = true)
    {
        _activeConsumerWindowDays = activeConsumerWindowDays;
        _excludedSubstrings = excludedAccountSubstrings ?? DefaultExcludedAccountSubstrings;
        _skipHiddenAccounts = skipHiddenAccounts;
        _skipDisabledAccounts = skipDisabledAccounts;
    }

    public static ActivityAdaptiveRefreshGate Default { get; } = new();

    /// <summary>Evaluates whether a background AI refresh should execute or be skipped.</summary>
    public AdaptiveRefreshDecision Evaluate(AdaptiveRefreshInput input)
    {
        ArgumentNullException.ThrowIfNull(input);
        var now = input.NowUtc ?? DateTimeOffset.UtcNow;

        if ((_skipHiddenAccounts && input.IsHidden)
            || (_skipDisabledAccounts && input.IsDisabled)
            || IsExcludedUsername(input.Username))
        {
            return new AdaptiveRefreshDecision(
                AdaptiveActivityTier.Excluded,
                AdaptiveRefreshDecisionKind.SkipExcludedAccount,
                null,
                "Account is hidden, disabled, or matches an excluded test pattern.");
        }

        var tierSpec = ResolveTier(input.LastActivityDaysAgo);

        if (input.LastFeatureAccessDaysAgo is null
            || double.IsNaN(input.LastFeatureAccessDaysAgo.Value)
            || input.LastFeatureAccessDaysAgo.Value > _activeConsumerWindowDays)
        {
            return new AdaptiveRefreshDecision(
                tierSpec.Tier,
                AdaptiveRefreshDecisionKind.SkipUnusedFeature,
                null,
                $"Feature not accessed within {_activeConsumerWindowDays:0.#} days.");
        }

        if (!tierSpec.BackgroundAllowed)
        {
            return new AdaptiveRefreshDecision(
                tierSpec.Tier,
                AdaptiveRefreshDecisionKind.SkipDormantPaused,
                null,
                "User is dormant; background AI refreshes are paused.");
        }

        if (!input.HasCache || input.CacheAgeHours is null)
        {
            return new AdaptiveRefreshDecision(
                tierSpec.Tier,
                AdaptiveRefreshDecisionKind.Refresh,
                now,
                "No cached recommendation snapshot exists yet.");
        }

        var cacheAge = input.CacheAgeHours.Value;
        var minRefresh = tierSpec.MinRefreshHours!.Value;
        var unchangedMax = tierSpec.UnchangedDeltaMaxHours!.Value;
        var hasDelta = input.WatchedItemsDelta > 0 || input.DismissalsDelta > 0 || input.ProfileHashChanged;

        if (cacheAge < minRefresh)
        {
            return new AdaptiveRefreshDecision(
                tierSpec.Tier,
                AdaptiveRefreshDecisionKind.SkipDecayCooldown,
                now.AddHours(minRefresh - cacheAge),
                $"Cache age {cacheAge:0.#}h is below {tierSpec.Tier} cooldown of {minRefresh:0.#}h.");
        }

        if (!hasDelta && cacheAge < unchangedMax)
        {
            return new AdaptiveRefreshDecision(
                tierSpec.Tier,
                AdaptiveRefreshDecisionKind.SkipUnchangedDelta,
                now.AddHours(unchangedMax - cacheAge),
                $"No taste delta and cache age {cacheAge:0.#}h is below unchanged max of {unchangedMax:0.#}h.");
        }

        return new AdaptiveRefreshDecision(
            tierSpec.Tier,
            AdaptiveRefreshDecisionKind.Refresh,
            now,
            hasDelta
                ? "Taste delta detected and tier cooldown elapsed."
                : $"Cache exceeded unchanged max age of {unchangedMax:0.#}h.");
    }

    private bool IsExcludedUsername(string? username)
    {
        if (string.IsNullOrWhiteSpace(username))
        {
            return false;
        }

        foreach (var sub in _excludedSubstrings)
        {
            if (username.Contains(sub, StringComparison.OrdinalIgnoreCase))
            {
                return true;
            }
        }

        return false;
    }

    private static TierSpec ResolveTier(double? lastActivityDaysAgo)
    {
        if (lastActivityDaysAgo is null || double.IsNaN(lastActivityDaysAgo.Value))
        {
            return DecayTiers[^1];
        }

        var days = Math.Max(0.0, lastActivityDaysAgo.Value);
        foreach (var tier in DecayTiers)
        {
            if (tier.MaxInactiveDays is null || days <= tier.MaxInactiveDays.Value)
            {
                return tier;
            }
        }

        return DecayTiers[^1];
    }
}
