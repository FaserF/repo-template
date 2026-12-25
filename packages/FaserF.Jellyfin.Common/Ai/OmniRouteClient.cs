using System.Collections.Concurrent;
using System.Net;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace FaserF.Jellyfin.Common.Ai;

/// <summary>
/// Resilient OpenAI-compatible OmniRoute client implementing role cascades, parameter negotiation
/// (<c>max_tokens</c> vs <c>max_completion_tokens</c>, dropping <c>temperature</c> on reasoning reject),
/// retry with <c>Retry-After</c> + jittered backoff, per-endpoint circuit breaker, and coalescing cache.
/// </summary>
public sealed class OmniRouteClient
{
    public const string HeaderSessionSource = "X-Session-Source";
    public const string HeaderCacheStrategy = "X-Cache-Strategy";
    public const string HeaderFailoverZeroDelay = "X-Failover-Zero-Delay";

    private static readonly HashSet<HttpStatusCode> RetryableStatusCodes =
    [
        HttpStatusCode.TooManyRequests,
        HttpStatusCode.BadGateway,
        HttpStatusCode.ServiceUnavailable,
        HttpStatusCode.GatewayTimeout,
    ];

    private static readonly IReadOnlyDictionary<OmniRouteCascadeRole, IReadOnlyList<string>> DefaultCascades =
        new Dictionary<OmniRouteCascadeRole, IReadOnlyList<string>>
        {
            [OmniRouteCascadeRole.Fast] = ["auto/fast", "auto/system1-router"],
            [OmniRouteCascadeRole.Smart] = ["auto/smart", "chat-cascade", "auto/fast"],
            [OmniRouteCascadeRole.Reasoning] = ["auto/reasoning", "auto/smart", "chat-cascade"],
            [OmniRouteCascadeRole.Coding] = ["auto/coding", "auto/smart", "auto/fast"],
            [OmniRouteCascadeRole.Security] = ["auto/smart", "auto/coding", "auto/fast"],
            [OmniRouteCascadeRole.Vision] = ["auto/vision", "auto/smart"],
            [OmniRouteCascadeRole.Embed] = ["auto/embed", "text-embedding-3-small"],
        };

    private readonly OmniRouteClientOptions _options;
    private readonly Func<HttpClient> _httpClientFactory;
    private readonly CoalescingAiCache<string>? _cache;
    private readonly TimeProvider _timeProvider;
    private readonly Func<TimeSpan, CancellationToken, Task> _delayAsync;
    private readonly Func<double> _randomDouble;

    private readonly ConcurrentDictionary<string, bool> _useMaxCompletionTokens = new(StringComparer.OrdinalIgnoreCase);
    private readonly ConcurrentDictionary<string, bool> _omitTemperature = new(StringComparer.OrdinalIgnoreCase);
    private readonly ConcurrentDictionary<string, CircuitState> _circuits = new(StringComparer.OrdinalIgnoreCase);

    public OmniRouteClient(
        HttpClient httpClient,
        OmniRouteClientOptions? options = null,
        CoalescingAiCache<string>? responseCache = null,
        TimeProvider? timeProvider = null,
        Func<TimeSpan, CancellationToken, Task>? delayAsync = null,
        Func<double>? randomDouble = null)
        : this(() => httpClient, options, responseCache, timeProvider, delayAsync, randomDouble)
    {
        ArgumentNullException.ThrowIfNull(httpClient);
    }

    public OmniRouteClient(
        IHttpClientFactory httpClientFactory,
        string? clientName = null,
        OmniRouteClientOptions? options = null,
        CoalescingAiCache<string>? responseCache = null,
        TimeProvider? timeProvider = null,
        Func<TimeSpan, CancellationToken, Task>? delayAsync = null,
        Func<double>? randomDouble = null)
        : this(() => clientName is null ? httpClientFactory.CreateClient() : httpClientFactory.CreateClient(clientName), options, responseCache, timeProvider, delayAsync, randomDouble)
    {
        ArgumentNullException.ThrowIfNull(httpClientFactory);
    }

    private OmniRouteClient(
        Func<HttpClient> httpClientFactory,
        OmniRouteClientOptions? options,
        CoalescingAiCache<string>? responseCache,
        TimeProvider? timeProvider,
        Func<TimeSpan, CancellationToken, Task>? delayAsync,
        Func<double>? randomDouble)
    {
        _httpClientFactory = httpClientFactory;
        _options = options ?? new OmniRouteClientOptions();
        _cache = responseCache;
        _timeProvider = timeProvider ?? TimeProvider.System;
        _delayAsync = delayAsync ?? Task.Delay;
        _randomDouble = randomDouble ?? (() => Random.Shared.NextDouble());
    }

    /// <summary>Resolves the ordered cascade model list for a role.</summary>
    public IReadOnlyList<string> ResolveModels(OmniRouteCascadeRole role, IReadOnlyList<string>? explicitModels = null)
    {
        if (explicitModels is { Count: > 0 })
        {
            return explicitModels;
        }

        if (_options.RoleOverrides is not null && _options.RoleOverrides.TryGetValue(role, out var overrideList) && overrideList.Count > 0)
        {
            return overrideList;
        }

        return DefaultCascades[role];
    }

    /// <summary>Returns whether the circuit breaker for the configured endpoint is currently open.</summary>
    public bool IsCircuitOpen(string? baseUrl = null)
    {
        var endpoint = NormalizeEndpoint(baseUrl ?? _options.BaseUrl);
        if (!_circuits.TryGetValue(endpoint, out var state))
        {
            return false;
        }

        lock (state)
        {
            return state.OpenUntilUtc is { } until && until > _timeProvider.GetUtcNow();
        }
    }

    /// <summary>Executes a chat completion with cascade fallback, parameter negotiation, retries, and optional caching.</summary>
    public async Task<OmniRouteChatResponse> ChatCompletionAsync(
        OmniRouteChatRequest request,
        CancellationToken cancellationToken = default)
    {
        ArgumentNullException.ThrowIfNull(request);
        var endpoint = NormalizeEndpoint(_options.BaseUrl);
        var models = ResolveModels(request.Role, request.ExplicitModels);

        if (_cache is not null && !string.IsNullOrWhiteSpace(request.CacheKey))
        {
            var wasCached = _cache.TryGet(request.CacheKey, out _);
            var content = await _cache.GetOrCreateAsync(
                request.CacheKey,
                async () => (await SendWithResilienceRawAsync(endpoint, models, request, cancellationToken).ConfigureAwait(false)).Content,
                _options.ResponseCacheTtl,
                cancellationToken).ConfigureAwait(false);
            return new OmniRouteChatResponse
            {
                Content = content,
                ModelUsed = wasCached ? "cache" : models[0],
                Endpoint = endpoint,
                FromCache = wasCached,
                Attempts = wasCached ? 0 : 1,
            };
        }

        return await SendWithResilienceRawAsync(endpoint, models, request, cancellationToken).ConfigureAwait(false);
    }

    private async Task<OmniRouteChatResponse> SendWithResilienceRawAsync(
        string endpoint,
        IReadOnlyList<string> models,
        OmniRouteChatRequest request,
        CancellationToken cancellationToken)
    {
        if (IsCircuitOpen(endpoint))
        {
            throw new InvalidOperationException($"OmniRoute circuit breaker is open for endpoint '{endpoint}'.");
        }

        var url = $"{endpoint}/chat/completions";
        var client = _httpClientFactory();
        var totalAttempts = 0;
        Exception? lastError = null;

        for (var modelIdx = 0; modelIdx < models.Count; modelIdx++)
        {
            var model = models[modelIdx];
            var capKey = $"{endpoint}|{model}";
            var negotiatedRetries = 0;

            for (var attempt = 0; attempt <= _options.MaxRetriesPerModel; attempt++)
            {
                cancellationToken.ThrowIfCancellationRequested();
                totalAttempts++;

                var payload = BuildPayload(model, capKey, request);
                using var httpReq = new HttpRequestMessage(HttpMethod.Post, url)
                {
                    Content = new StringContent(payload, Encoding.UTF8, "application/json"),
                };
                httpReq.Headers.TryAddWithoutValidation(HeaderSessionSource, request.SessionSource ?? _options.SessionSource);
                httpReq.Headers.TryAddWithoutValidation(HeaderCacheStrategy, request.CacheStrategy ?? _options.CacheStrategy);
                if (modelIdx > 0)
                {
                    httpReq.Headers.TryAddWithoutValidation(HeaderFailoverZeroDelay, "true");
                }

                if (!string.IsNullOrWhiteSpace(_options.ApiKey))
                {
                    httpReq.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _options.ApiKey);
                }

                HttpResponseMessage response;
                string body;
                try
                {
                    response = await client.SendAsync(httpReq, cancellationToken).ConfigureAwait(false);
                    body = await response.Content.ReadAsStringAsync(cancellationToken).ConfigureAwait(false);
                }
                catch (HttpRequestException ex)
                {
                    lastError = ex;
                    if (attempt < _options.MaxRetriesPerModel)
                    {
                        await _delayAsync(ComputeBackoff(attempt, null), cancellationToken).ConfigureAwait(false);
                        continue;
                    }

                    break;
                }

                using (response)
                {
                    if (response.IsSuccessStatusCode)
                    {
                        RecordSuccess(endpoint);
                        var content = _options.StripThinkTags || _options.StripMarkdownFences
                            ? LlmJsonExtractor.CleanMessageContent(body)
                            : body;
                        return new OmniRouteChatResponse
                        {
                            Content = content,
                            ModelUsed = model,
                            Endpoint = endpoint,
                            FromCache = false,
                            Attempts = totalAttempts,
                            RawResponse = body,
                        };
                    }

                    if (response.StatusCode == HttpStatusCode.BadRequest && negotiatedRetries < 2 && TryNegotiateCapabilities(capKey, body))
                    {
                        negotiatedRetries++;
                        attempt--;
                        continue;
                    }

                    lastError = new HttpRequestException($"OmniRoute returned {(int)response.StatusCode} for model '{model}': {Truncate(body, 240)}", null, response.StatusCode);

                    if (RetryableStatusCodes.Contains(response.StatusCode))
                    {
                        if (attempt < _options.MaxRetriesPerModel)
                        {
                            var retryAfter = ParseRetryAfter(response.Headers.RetryAfter);
                            await _delayAsync(ComputeBackoff(attempt, retryAfter), cancellationToken).ConfigureAwait(false);
                            continue;
                        }

                        break;
                    }

                    break;
                }
            }
        }

        RecordFailure(endpoint);
        throw new HttpRequestException($"All OmniRoute models failed for endpoint '{endpoint}'.", lastError);
    }

    private string BuildPayload(string model, string capKey, OmniRouteChatRequest request)
    {
        var messages = new JsonArray();
        foreach (var msg in request.Messages)
        {
            messages.Add(new JsonObject { ["role"] = msg.Role, ["content"] = msg.Content });
        }

        var obj = new JsonObject
        {
            ["model"] = model,
            ["messages"] = messages,
        };

        if (request.MaxTokens.HasValue)
        {
            var tokenKey = _useMaxCompletionTokens.GetValueOrDefault(capKey) ? "max_completion_tokens" : "max_tokens";
            obj[tokenKey] = request.MaxTokens.Value;
        }

        if (request.Temperature.HasValue && !_omitTemperature.GetValueOrDefault(capKey))
        {
            obj["temperature"] = request.Temperature.Value;
        }

        if (request.ForceJsonObject)
        {
            obj["response_format"] = new JsonObject { ["type"] = "json_object" };
        }

        return obj.ToJsonString();
    }

    private bool TryNegotiateCapabilities(string capKey, string body)
    {
        var changed = false;
        if (_options.NegotiateMaxCompletionTokens
            && !_useMaxCompletionTokens.GetValueOrDefault(capKey)
            && body.Contains("max_completion_tokens", StringComparison.OrdinalIgnoreCase))
        {
            _useMaxCompletionTokens[capKey] = true;
            changed = true;
        }

        if (_options.DropTemperatureOnReasoningReject
            && !_omitTemperature.GetValueOrDefault(capKey)
            && body.Contains("temperature", StringComparison.OrdinalIgnoreCase))
        {
            _omitTemperature[capKey] = true;
            changed = true;
        }

        return changed;
    }

    private TimeSpan ComputeBackoff(int attempt, TimeSpan? retryAfter)
    {
        if (retryAfter.HasValue && retryAfter.Value > TimeSpan.Zero)
        {
            return retryAfter.Value;
        }

        var rawMs = Math.Min(_options.MaxBackoffMs, _options.BaseBackoffMs * Math.Pow(2, attempt));
        var jitterFactor = 1.0 + ((_randomDouble() * 2.0) - 1.0) * _options.JitterRatio;
        return TimeSpan.FromMilliseconds(Math.Max(1.0, rawMs * jitterFactor));
    }

    private TimeSpan? ParseRetryAfter(RetryConditionHeaderValue? header)
    {
        if (header is null)
        {
            return null;
        }

        if (header.Delta.HasValue)
        {
            return header.Delta.Value;
        }

        if (header.Date.HasValue)
        {
            var delta = header.Date.Value - _timeProvider.GetUtcNow();
            return delta > TimeSpan.Zero ? delta : TimeSpan.Zero;
        }

        return null;
    }

    private void RecordSuccess(string endpoint)
    {
        var state = _circuits.GetOrAdd(endpoint, _ => new CircuitState());
        lock (state)
        {
            state.ConsecutiveFailures = 0;
            state.OpenUntilUtc = null;
        }
    }

    private void RecordFailure(string endpoint)
    {
        var state = _circuits.GetOrAdd(endpoint, _ => new CircuitState());
        lock (state)
        {
            state.ConsecutiveFailures++;
            if (state.ConsecutiveFailures >= _options.CircuitBreakerFailureThreshold)
            {
                state.OpenUntilUtc = _timeProvider.GetUtcNow().AddSeconds(_options.CircuitBreakerCooldownSeconds);
            }
        }
    }

    private static string NormalizeEndpoint(string baseUrl) => baseUrl.Trim().TrimEnd('/');

    private static string Truncate(string value, int maxLen) =>
        value.Length <= maxLen ? value : value[..maxLen];

    private sealed class CircuitState
    {
        public int ConsecutiveFailures { get; set; }

        public DateTimeOffset? OpenUntilUtc { get; set; }
    }
}
