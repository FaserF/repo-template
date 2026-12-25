using System.Collections.Concurrent;

namespace FaserF.Jellyfin.Common.Ai;

/// <summary>
/// Thread-safe LRU + TTL cache with in-flight request coalescing decoupled from individual
/// caller cancellation tokens.
/// </summary>
public sealed class CoalescingAiCache<TValue>
{
    private readonly int _maxEntries;
    private readonly TimeSpan _defaultTtl;
    private readonly TimeProvider _timeProvider;
    private readonly Lock _sync = new();
    private readonly Dictionary<string, LinkedListNode<CacheEntry>> _entries = new(StringComparer.Ordinal);
    private readonly LinkedList<CacheEntry> _lru = new();
    private readonly ConcurrentDictionary<string, Lazy<Task<TValue>>> _inFlight = new(StringComparer.Ordinal);

    private long _hits;
    private long _misses;
    private long _coalesced;

    public CoalescingAiCache(int maxEntries = 512, TimeSpan? defaultTtl = null, TimeProvider? timeProvider = null)
    {
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(maxEntries);
        _maxEntries = maxEntries;
        _defaultTtl = defaultTtl ?? TimeSpan.FromSeconds(86400);
        _timeProvider = timeProvider ?? TimeProvider.System;
    }

    /// <summary>Returns a snapshot of hit/miss/coalesced counters and current entry count.</summary>
    public CoalescingCacheStats GetStats()
    {
        lock (_sync)
        {
            return new CoalescingCacheStats(
                Interlocked.Read(ref _hits),
                Interlocked.Read(ref _misses),
                Interlocked.Read(ref _coalesced),
                _entries.Count);
        }
    }

    /// <summary>Attempts to read a non-expired value and promotes it to MRU position.</summary>
    public bool TryGet(string key, out TValue value)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(key);
        var now = _timeProvider.GetUtcNow();
        lock (_sync)
        {
            if (_entries.TryGetValue(key, out var node))
            {
                if (node.Value.ExpiresAtUtc > now)
                {
                    _lru.Remove(node);
                    _lru.AddFirst(node);
                    value = node.Value.Value;
                    return true;
                }

                _lru.Remove(node);
                _entries.Remove(key);
            }
        }

        value = default!;
        return false;
    }

    /// <summary>Stores a value with optional per-entry TTL, evicting least-recently-used entries as needed.</summary>
    public void Set(string key, TValue value, TimeSpan? ttl = null)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(key);
        var expiresAt = _timeProvider.GetUtcNow() + (ttl ?? _defaultTtl);
        lock (_sync)
        {
            if (_entries.TryGetValue(key, out var existing))
            {
                _lru.Remove(existing);
                _entries.Remove(key);
            }

            var node = _lru.AddFirst(new CacheEntry(key, value, expiresAt));
            _entries[key] = node;

            while (_entries.Count > _maxEntries && _lru.Last is { } oldest)
            {
                _lru.RemoveLast();
                _entries.Remove(oldest.Value.Key);
            }
        }
    }

    /// <summary>
    /// Gets a cached value or coalesces concurrent callers onto a single execution of <paramref name="factory"/>.
    /// Individual caller cancellation does not cancel the shared factory execution.
    /// </summary>
    public async Task<TValue> GetOrCreateAsync(
        string key,
        Func<Task<TValue>> factory,
        TimeSpan? ttl = null,
        CancellationToken cancellationToken = default)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(key);
        ArgumentNullException.ThrowIfNull(factory);

        if (TryGet(key, out var cached))
        {
            Interlocked.Increment(ref _hits);
            return cached;
        }

        var isOwner = false;
        var lazyTask = _inFlight.GetOrAdd(key, k =>
        {
            isOwner = true;
            return new Lazy<Task<TValue>>(async () =>
            {
                try
                {
                    var created = await factory().ConfigureAwait(false);
                    Set(k, created, ttl);
                    return created;
                }
                finally
                {
                    _inFlight.TryRemove(k, out _);
                }
            }, LazyThreadSafetyMode.ExecutionAndPublication);
        });

        if (isOwner)
        {
            Interlocked.Increment(ref _misses);
        }
        else
        {
            Interlocked.Increment(ref _coalesced);
        }

        // Wait decoupled from the shared work so one cancelled caller cannot abort siblings.
        return await lazyTask.Value.WaitAsync(cancellationToken).ConfigureAwait(false);
    }

    /// <summary>Clears all cached entries (telemetry counters are preserved).</summary>
    public void Clear()
    {
        lock (_sync)
        {
            _entries.Clear();
            _lru.Clear();
        }
    }

    private sealed record CacheEntry(string Key, TValue Value, DateTimeOffset ExpiresAtUtc);
}
