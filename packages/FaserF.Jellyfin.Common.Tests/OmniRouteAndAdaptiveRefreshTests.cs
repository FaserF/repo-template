using System.Net;
using System.Text;
using System.Text.Json;
using FaserF.Jellyfin.Common.Ai;
using Xunit;

namespace FaserF.Jellyfin.Common.Tests;

public class OmniRouteAndAdaptiveRefreshTests
{
    private static JsonDocument LoadSpec()
    {
        var path = Path.GetFullPath(Path.Combine(
            AppContext.BaseDirectory, "..", "..", "..", "..", "..",
            "shared", "ai-spec", "omniroute-spec.json"));
        return JsonDocument.Parse(File.ReadAllText(path));
    }

    [Fact]
    public void AdaptiveRefreshPolicy_MatchesAllSpecTestVectors()
    {
        using var doc = LoadSpec();
        var cases = doc.RootElement.GetProperty("testVectors")[0].GetProperty("cases");
        var now = new DateTimeOffset(2026, 12, 25, 12, 0, 0, TimeSpan.Zero);

        foreach (var c in cases.EnumerateArray())
        {
            var input = new AdaptiveRefreshInput
            {
                IsHidden = c.GetProperty("isHidden").GetBoolean(),
                IsDisabled = c.GetProperty("isDisabled").GetBoolean(),
                Username = c.GetProperty("username").GetString()!,
                LastActivityDaysAgo = c.GetProperty("lastActivityDaysAgo").GetDouble(),
                LastFeatureAccessDaysAgo = c.GetProperty("lastFeatureAccessDaysAgo").GetDouble(),
                HasCache = c.GetProperty("hasCache").GetBoolean(),
                CacheAgeHours = c.GetProperty("cacheAgeHours").ValueKind == JsonValueKind.Null
                    ? null
                    : c.GetProperty("cacheAgeHours").GetDouble(),
                WatchedItemsDelta = c.GetProperty("watchedItemsDelta").GetInt32(),
                DismissalsDelta = c.GetProperty("dismissalsDelta").GetInt32(),
                ProfileHashChanged = c.GetProperty("profileHashChanged").GetBoolean(),
                NowUtc = now,
            };

            var expectedDecision = c.GetProperty("expectedDecision").GetString()! switch
            {
                "refresh" => AdaptiveRefreshDecisionKind.Refresh,
                "skip_excluded_account" => AdaptiveRefreshDecisionKind.SkipExcludedAccount,
                "skip_unused_feature" => AdaptiveRefreshDecisionKind.SkipUnusedFeature,
                "skip_unchanged_delta" => AdaptiveRefreshDecisionKind.SkipUnchangedDelta,
                "skip_decay_cooldown" => AdaptiveRefreshDecisionKind.SkipDecayCooldown,
                "skip_dormant_paused" => AdaptiveRefreshDecisionKind.SkipDormantPaused,
                var other => throw new InvalidOperationException($"Unknown decision: {other}"),
            };

            var expectedTier = c.GetProperty("expectedTier").GetString()! switch
            {
                "active" => AdaptiveActivityTier.Active,
                "moderate" => AdaptiveActivityTier.Moderate,
                "low" => AdaptiveActivityTier.Low,
                "dormant" => AdaptiveActivityTier.Dormant,
                "excluded" => AdaptiveActivityTier.Excluded,
                var other => throw new InvalidOperationException($"Unknown tier: {other}"),
            };

            var actual = ActivityAdaptiveRefreshGate.Default.Evaluate(input);
            Assert.Equal(expectedDecision, actual.Decision);
            Assert.Equal(expectedTier, actual.Tier);
            Assert.False(string.IsNullOrWhiteSpace(actual.Reason));
        }
    }

    [Fact]
    public void LlmJsonExtractor_HandlesThinkTagsFencesReasoningAndParts()
    {
        var raw = "<think>internal reasoning</think>\nHere is the payload:\n```json\n{\"items\":[{\"id\":1}]}\n```";
        Assert.Equal("{\"items\":[{\"id\":1}]}", LlmJsonExtractor.CleanMessageContent(raw));
        var el = LlmJsonExtractor.ExtractJsonElement(raw);
        Assert.Equal(1, el.GetProperty("items")[0].GetProperty("id").GetInt32());

        var envelope = """
            {"choices":[{"message":{"content":"","reasoning_content":"<think>skip</think>{\"ok\":true}"}}]}
            """;
        var envEl = LlmJsonExtractor.ExtractJsonElement(envelope);
        Assert.True(envEl.GetProperty("ok").GetBoolean());

        var parts = """
            {"content":[{"type":"text","text":"{\"part\":"},{"type":"text","text":"\"joined\"}"}]}
            """;
        Assert.Equal("joined", LlmJsonExtractor.ExtractJsonElement(parts).GetProperty("part").GetString());
        Assert.Equal("[1,2,3]", LlmJsonExtractor.ExtractBalancedJsonArrayOrObject("prefix [1,2,3] suffix"));
    }

    [Fact]
    public async Task CoalescingAiCache_CoalescesConcurrentCallersAndDecouplesCancellation()
    {
        var cache = new CoalescingAiCache<string>(maxEntries: 2, defaultTtl: TimeSpan.FromMinutes(5));
        var tcs = new TaskCompletionSource<string>(TaskCreationOptions.RunContinuationsAsynchronously);
        var executions = 0;

        Task<string> Factory()
        {
            Interlocked.Increment(ref executions);
            return tcs.Task;
        }

        using var cancelledCts = new CancellationTokenSource();
        var t1 = cache.GetOrCreateAsync("k1", Factory, cancellationToken: cancelledCts.Token);
        var t2 = cache.GetOrCreateAsync("k1", Factory);

        await cancelledCts.CancelAsync();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(async () => await t1);

        tcs.SetResult("value-1");
        Assert.Equal("value-1", await t2);
        Assert.Equal(1, executions);
        Assert.Equal("value-1", await cache.GetOrCreateAsync("k1", Factory));

        var stats = cache.GetStats();
        Assert.Equal(1, stats.Misses);
        Assert.Equal(1, stats.Coalesced);
        Assert.Equal(1, stats.Hits);

        // Verify LRU eviction at maxEntries=2.
        cache.Set("k2", "v2");
        cache.Set("k3", "v3");
        Assert.False(cache.TryGet("k1", out _));
        Assert.True(cache.TryGet("k2", out _));
        Assert.True(cache.TryGet("k3", out _));
    }

    [Fact]
    public async Task OmniRouteClient_RetriesNegotiatesParamsAndCaches()
    {
        var observedPayloads = new List<string>();
        var observedHeaders = new List<(string? Source, string? Strategy, bool Failover)>();
        var recordedDelays = new List<TimeSpan>();
        var step = 0;

        var handler = new StubHttpMessageHandler(async (req, ct) =>
        {
            var body = await req.Content!.ReadAsStringAsync(ct);
            observedPayloads.Add(body);
            observedHeaders.Add((
                req.Headers.GetValues(OmniRouteClient.HeaderSessionSource).FirstOrDefault(),
                req.Headers.GetValues(OmniRouteClient.HeaderCacheStrategy).FirstOrDefault(),
                req.Headers.Contains(OmniRouteClient.HeaderFailoverZeroDelay)));

            step++;
            if (step == 1)
            {
                return new HttpResponseMessage(HttpStatusCode.BadRequest)
                {
                    Content = new StringContent("{\"error\":\"Use max_completion_tokens and temperature is unsupported\"}", Encoding.UTF8, "application/json"),
                };
            }

            if (step == 2)
            {
                var retryResp = new HttpResponseMessage(HttpStatusCode.TooManyRequests)
                {
                    Content = new StringContent("rate limited", Encoding.UTF8, "text/plain"),
                };
                retryResp.Headers.RetryAfter = new System.Net.Http.Headers.RetryConditionHeaderValue(TimeSpan.FromSeconds(2));
                return retryResp;
            }

            return new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent(
                    "{\"choices\":[{\"message\":{\"content\":\"<think>hmm</think>```json\\n{\\\"result\\\":\\\"ok\\\"}\\n```\"}}]}",
                    Encoding.UTF8,
                    "application/json"),
            };
        });

        using var http = new HttpClient(handler);
        var cache = new CoalescingAiCache<string>();
        var client = new OmniRouteClient(
            http,
            new OmniRouteClientOptions
            {
                BaseUrl = "http://omniroute.local/v1",
                SessionSource = "test-suite",
                CacheStrategy = "prefer-cache",
            },
            cache,
            delayAsync: (d, _) =>
            {
                recordedDelays.Add(d);
                return Task.CompletedTask;
            });

        var req = new OmniRouteChatRequest
        {
            Role = OmniRouteCascadeRole.Reasoning,
            Messages = [new OmniRouteChatMessage("user", "ping")],
            MaxTokens = 256,
            Temperature = 0.5,
            CacheKey = "chat:ping",
        };

        var res1 = await client.ChatCompletionAsync(req);
        Assert.Equal("{\"result\":\"ok\"}", res1.Content);
        Assert.Equal("auto/reasoning", res1.ModelUsed);
        Assert.False(res1.FromCache);
        Assert.Contains("\"max_tokens\":256", observedPayloads[0]);
        Assert.Contains("\"temperature\":0.5", observedPayloads[0]);
        Assert.Contains("\"max_completion_tokens\":256", observedPayloads[1]);
        Assert.DoesNotContain("\"temperature\"", observedPayloads[1]);
        Assert.Single(recordedDelays);
        Assert.Equal(TimeSpan.FromSeconds(2), recordedDelays[0]);
        Assert.Equal("test-suite", observedHeaders[0].Source);
        Assert.Equal("prefer-cache", observedHeaders[0].Strategy);

        var res2 = await client.ChatCompletionAsync(req);
        Assert.True(res2.FromCache);
        Assert.Equal(res1.Content, res2.Content);
        Assert.Equal(3, step);
    }

    [Fact]
    public async Task OmniRouteClient_FallsBackAndOpensCircuitBreakerAfterFiveFailures()
    {
        var calls = 0;
        var handler = new StubHttpMessageHandler((_, _) =>
        {
            calls++;
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.ServiceUnavailable)
            {
                Content = new StringContent("down", Encoding.UTF8, "text/plain"),
            });
        });

        using var http = new HttpClient(handler);
        var client = new OmniRouteClient(
            http,
            new OmniRouteClientOptions
            {
                BaseUrl = "http://omniroute-cb.local/v1",
                MaxRetriesPerModel = 0,
                CircuitBreakerFailureThreshold = 5,
                CircuitBreakerCooldownSeconds = 1800,
            },
            delayAsync: (_, _) => Task.CompletedTask);

        var req = new OmniRouteChatRequest
        {
            Role = OmniRouteCascadeRole.Fast,
            Messages = [new OmniRouteChatMessage("user", "hi")],
        };

        for (var i = 0; i < 5; i++)
        {
            await Assert.ThrowsAsync<HttpRequestException>(() => client.ChatCompletionAsync(req));
        }

        Assert.True(client.IsCircuitOpen());
        Assert.Equal(10, calls); // 5 requests * 2 models in fast cascade

        await Assert.ThrowsAsync<InvalidOperationException>(() => client.ChatCompletionAsync(req));
        Assert.Equal(10, calls);
    }

    private sealed class StubHttpMessageHandler(Func<HttpRequestMessage, CancellationToken, Task<HttpResponseMessage>> responder)
        : HttpMessageHandler
    {
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken) =>
            responder(request, cancellationToken);
    }
}
