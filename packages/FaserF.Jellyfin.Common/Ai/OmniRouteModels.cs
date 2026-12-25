namespace FaserF.Jellyfin.Common.Ai;

/// <summary>Canonical OmniRoute cascade roles from shared/ai-spec/omniroute-spec.json.</summary>
public enum OmniRouteCascadeRole
{
    Fast,
    Smart,
    Reasoning,
    Coding,
    Security,
    Vision,
    Embed,
}

/// <summary>Activity decay tiers governing background AI refresh cadence.</summary>
public enum AdaptiveActivityTier
{
    Active,
    Moderate,
    Low,
    Dormant,
    Excluded,
}

/// <summary>Decision outcomes produced by <see cref="ActivityAdaptiveRefreshGate"/>.</summary>
public enum AdaptiveRefreshDecisionKind
{
    Refresh,
    SkipExcludedAccount,
    SkipUnusedFeature,
    SkipUnchangedDelta,
    SkipDecayCooldown,
    SkipDormantPaused,
}

/// <summary>Configuration options for <see cref="OmniRouteClient"/>.</summary>
public sealed record OmniRouteClientOptions
{
    public string BaseUrl { get; init; } = "http://omniroute:20128/v1";

    public string? ApiKey { get; init; }

    public string SessionSource { get; init; } = "jellyfin-common";

    public string CacheStrategy { get; init; } = "auto";

    public int ConnectTimeoutMs { get; init; } = 8000;

    public int ReadTimeoutMs { get; init; } = 45000;

    public int MaxRetriesPerModel { get; init; } = 2;

    public int BaseBackoffMs { get; init; } = 400;

    public int MaxBackoffMs { get; init; } = 8000;

    public double JitterRatio { get; init; } = 0.25;

    public int CircuitBreakerFailureThreshold { get; init; } = 5;

    public int CircuitBreakerCooldownSeconds { get; init; } = 1800;

    public bool NegotiateMaxCompletionTokens { get; init; } = true;

    public bool DropTemperatureOnReasoningReject { get; init; } = true;

    public bool StripThinkTags { get; init; } = true;

    public bool StripMarkdownFences { get; init; } = true;

    public TimeSpan ResponseCacheTtl { get; init; } = TimeSpan.FromSeconds(86400);

    public IReadOnlyDictionary<OmniRouteCascadeRole, IReadOnlyList<string>>? RoleOverrides { get; init; }
}

/// <summary>Chat message payload for OpenAI-compatible OmniRoute requests.</summary>
public sealed record OmniRouteChatMessage(string Role, string Content);

/// <summary>Chat completion request routed through an OmniRoute cascade role.</summary>
public sealed record OmniRouteChatRequest
{
    public OmniRouteCascadeRole Role { get; init; } = OmniRouteCascadeRole.Smart;

    public IReadOnlyList<string>? ExplicitModels { get; init; }

    public required IReadOnlyList<OmniRouteChatMessage> Messages { get; init; }

    public double? Temperature { get; init; } = 0.2;

    public int? MaxTokens { get; init; } = 1024;

    public bool ForceJsonObject { get; init; }

    public string? CacheKey { get; init; }

    public string? SessionSource { get; init; }

    public string? CacheStrategy { get; init; }
}

/// <summary>Normalized response returned by <see cref="OmniRouteClient"/>.</summary>
public sealed record OmniRouteChatResponse
{
    public required string Content { get; init; }

    public required string ModelUsed { get; init; }

    public required string Endpoint { get; init; }

    public bool FromCache { get; init; }

    public int Attempts { get; init; }

    public string? RawResponse { get; init; }
}

/// <summary>Input snapshot for activity-adaptive background AI refresh gating.</summary>
public sealed record AdaptiveRefreshInput
{
    public bool IsHidden { get; init; }

    public bool IsDisabled { get; init; }

    public string Username { get; init; } = string.Empty;

    public double? LastActivityDaysAgo { get; init; }

    public double? LastFeatureAccessDaysAgo { get; init; }

    public bool HasCache { get; init; }

    public double? CacheAgeHours { get; init; }

    public int WatchedItemsDelta { get; init; }

    public int DismissalsDelta { get; init; }

    public bool ProfileHashChanged { get; init; }

    public DateTimeOffset? NowUtc { get; init; }
}

/// <summary>Evaluated refresh decision returned by <see cref="ActivityAdaptiveRefreshGate"/>.</summary>
public sealed record AdaptiveRefreshDecision(
    AdaptiveActivityTier Tier,
    AdaptiveRefreshDecisionKind Decision,
    DateTimeOffset? NextEligibleUtc,
    string Reason);

/// <summary>Telemetry counters snapshot for <see cref="CoalescingAiCache{TValue}"/>.</summary>
public sealed record CoalescingCacheStats(long Hits, long Misses, long Coalesced, int EntryCount);
