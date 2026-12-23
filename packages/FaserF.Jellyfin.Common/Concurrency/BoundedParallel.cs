namespace FaserF.Jellyfin.Common.Concurrency;

/// <summary>
/// Executes async work across sequences with safe bounded concurrency and cancellation support.
/// </summary>
public static class BoundedParallel
{
    /// <summary>
    /// Runs <paramref name="body"/> for each item with concurrency clamped to [1, 16].
    /// </summary>
    public static Task ForEachAsync<T>(
        IEnumerable<T> source,
        int maxConcurrency,
        Func<T, CancellationToken, ValueTask> body,
        CancellationToken cancellationToken = default)
    {
        ArgumentNullException.ThrowIfNull(source);
        ArgumentNullException.ThrowIfNull(body);

        var options = new ParallelOptions
        {
            MaxDegreeOfParallelism = Math.Clamp(maxConcurrency, 1, 16),
            CancellationToken = cancellationToken,
        };

        return Parallel.ForEachAsync(source, options, body);
    }
}
