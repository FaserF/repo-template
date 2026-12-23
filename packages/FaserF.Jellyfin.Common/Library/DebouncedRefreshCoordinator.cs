using System.Collections.Concurrent;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.Providers;
using MediaBrowser.Model.IO;
using Microsoft.Extensions.Logging;

namespace FaserF.Jellyfin.Common.Library;

/// <summary>
/// Aggregates changed directory paths, deduplicates parent/child overlaps, debounces bursts,
/// and triggers targeted non-recursive refreshes without queueing full library scans.
/// </summary>
public sealed class DebouncedRefreshCoordinator : IDisposable
{
    private readonly ILibraryManager _libraryManager;
    private readonly ILibraryMonitor? _libraryMonitor;
    private readonly IDirectoryService? _directoryService;
    private readonly ILogger? _logger;
    private readonly TimeSpan _debounceDelay;
    private readonly ConcurrentDictionary<string, byte> _pendingPaths = new(StringComparer.Ordinal);
    private readonly Lock _timerLock = new();
    private readonly SemaphoreSlim _flushGate = new(1, 1);
    private Timer? _timer;
    private bool _disposed;

    public DebouncedRefreshCoordinator(
        ILibraryManager libraryManager,
        ILibraryMonitor? libraryMonitor = null,
        IDirectoryService? directoryService = null,
        ILogger? logger = null,
        TimeSpan? debounceDelay = null)
    {
        _libraryManager = libraryManager ?? throw new ArgumentNullException(nameof(libraryManager));
        _libraryMonitor = libraryMonitor;
        _directoryService = directoryService;
        _logger = logger;
        _debounceDelay = debounceDelay ?? TimeSpan.FromSeconds(15);
    }

    public int PendingCount => _pendingPaths.Count;

    /// <summary>
    /// Enqueues a changed file or directory path. Files are normalized to their parent directory.
    /// </summary>
    public void ReportChangedPath(string? path)
    {
        if (_disposed || string.IsNullOrWhiteSpace(path))
        {
            return;
        }

        var normalized = NormalizeToDirectory(path);
        if (string.IsNullOrWhiteSpace(normalized))
        {
            return;
        }

        _pendingPaths.TryAdd(normalized, 0);
        ScheduleFlush();
    }

    /// <summary>
    /// Enqueues multiple changed file or directory paths and resets the debounce timer once.
    /// </summary>
    public void ReportChangedPaths(IEnumerable<string?> paths)
    {
        if (_disposed || paths == null)
        {
            return;
        }

        var added = false;
        foreach (var path in paths)
        {
            if (string.IsNullOrWhiteSpace(path))
            {
                continue;
            }

            var normalized = NormalizeToDirectory(path);
            if (!string.IsNullOrWhiteSpace(normalized) && _pendingPaths.TryAdd(normalized, 0))
            {
                added = true;
            }
        }

        if (added)
        {
            ScheduleFlush();
        }
    }

    /// <summary>
    /// Deduplicates nested paths so only the highest common directory per changed branch is refreshed.
    /// </summary>
    public static IReadOnlyList<string> DeduplicatePaths(IEnumerable<string> paths)
    {
        var ordered = paths
            .Where(p => !string.IsNullOrWhiteSpace(p))
            .Select(p => p.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar))
            .Where(p => !string.IsNullOrEmpty(p))
            .Distinct(StringComparer.Ordinal)
            .OrderBy(p => p.Length)
            .ThenBy(p => p, StringComparer.Ordinal)
            .ToList();

        var result = new List<string>(ordered.Count);
        foreach (var candidate in ordered)
        {
            var isCovered = false;
            foreach (var parent in result)
            {
                if (IsSameOrChildPath(candidate, parent))
                {
                    isCovered = true;
                    break;
                }
            }

            if (!isCovered)
            {
                result.Add(candidate);
            }
        }

        return result;
    }

    /// <summary>
    /// Immediately flushes all pending directories without triggering a full library scan.
    /// Returns the number of deduplicated paths dispatched.
    /// </summary>
    public async Task<int> FlushAsync(CancellationToken cancellationToken = default)
    {
        if (_disposed || _pendingPaths.IsEmpty)
        {
            return 0;
        }

        await _flushGate.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            if (_libraryManager.IsScanRunning)
            {
                _logger?.LogDebug("Library scan already running; deferring {Count} changed path(s).", _pendingPaths.Count);
                ScheduleFlush();
                return 0;
            }

            var snapshot = _pendingPaths.Keys.ToList();
            foreach (var key in snapshot)
            {
                _pendingPaths.TryRemove(key, out _);
            }

            var targets = DeduplicatePaths(snapshot);
            var dispatched = 0;

            foreach (var dir in targets)
            {
                cancellationToken.ThrowIfCancellationRequested();
                if (!Directory.Exists(dir))
                {
                    continue;
                }

                try
                {
                    if (_libraryMonitor != null)
                    {
                        _libraryMonitor.ReportFileSystemChanged(dir);
                        dispatched++;
                        continue;
                    }

                    if (_libraryManager.FindByPath(dir, isFolder: true) is Folder folder && _directoryService != null)
                    {
                        var options = new MetadataRefreshOptions(_directoryService)
                        {
                            MetadataRefreshMode = MetadataRefreshMode.Default,
                            ImageRefreshMode = MetadataRefreshMode.Default,
                            ReplaceAllMetadata = false,
                            ReplaceAllImages = false,
                        };
                        await folder.ValidateChildren(new Progress<double>(), options, recursive: false, cancellationToken: cancellationToken).ConfigureAwait(false);
                        dispatched++;
                    }
                    else
                    {
                        _logger?.LogDebug("Skipping unindexed changed directory {Dir} (no ILibraryMonitor available).", dir);
                    }
                }
                catch (OperationCanceledException)
                {
                    throw;
                }
                catch (Exception ex)
                {
                    _logger?.LogWarning(ex, "Targeted refresh failed for {Dir}", dir);
                }
            }

            if (dispatched > 0)
            {
                _logger?.LogInformation("Dispatched targeted refresh for {Count} changed director(ies).", dispatched);
            }

            return dispatched;
        }
        finally
        {
            _flushGate.Release();
        }
    }

    private void ScheduleFlush()
    {
        if (_disposed)
        {
            return;
        }

        lock (_timerLock)
        {
            if (_disposed)
            {
                return;
            }

            _timer ??= new Timer(OnTimerElapsed, null, Timeout.InfiniteTimeSpan, Timeout.InfiniteTimeSpan);
            _timer.Change(_debounceDelay, Timeout.InfiniteTimeSpan);
        }
    }

    private void OnTimerElapsed(object? state)
    {
        if (_disposed)
        {
            return;
        }

        _ = Task.Run(async () =>
        {
            try
            {
                await FlushAsync(CancellationToken.None).ConfigureAwait(false);
            }
            catch (Exception ex)
            {
                _logger?.LogWarning(ex, "Debounced library refresh flush failed.");
            }
        });
    }

    private static string NormalizeToDirectory(string rawPath)
    {
        var trimmed = rawPath.Trim();
        if (File.Exists(trimmed))
        {
            return Path.GetDirectoryName(trimmed) ?? string.Empty;
        }

        if (Path.HasExtension(trimmed) && !Directory.Exists(trimmed))
        {
            var parent = Path.GetDirectoryName(trimmed);
            if (!string.IsNullOrWhiteSpace(parent))
            {
                return parent;
            }
        }

        return trimmed.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
    }

    private static bool IsSameOrChildPath(string candidate, string parent)
    {
        if (string.Equals(candidate, parent, StringComparison.Ordinal))
        {
            return true;
        }

        if (candidate.Length <= parent.Length)
        {
            return false;
        }

        var nextChar = candidate[parent.Length];
        return candidate.StartsWith(parent, StringComparison.Ordinal)
            && (nextChar == Path.DirectorySeparatorChar || nextChar == Path.AltDirectorySeparatorChar);
    }

    public void Dispose()
    {
        if (_disposed)
        {
            return;
        }

        _disposed = true;
        lock (_timerLock)
        {
            _timer?.Dispose();
            _timer = null;
        }

        _flushGate.Dispose();
    }
}
