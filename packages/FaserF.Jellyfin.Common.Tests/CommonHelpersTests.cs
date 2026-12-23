using FaserF.Jellyfin.Common.Concurrency;
using FaserF.Jellyfin.Common.IO;
using FaserF.Jellyfin.Common.Library;
using FaserF.Jellyfin.Common.Web;
using Xunit;

namespace FaserF.Jellyfin.Common.Tests;

public sealed class CommonHelpersTests : IDisposable
{
    private readonly string _tempDir;

    public CommonHelpersTests()
    {
        _tempDir = Path.Combine(Path.GetTempPath(), $"faserf-jf-common-{Guid.NewGuid():N}");
        Directory.CreateDirectory(_tempDir);
    }

    [Fact]
    public async Task StrmFileWriter_PreservesMtime_WhenContentIsIdentical()
    {
        var path = Path.Combine(_tempDir, "movie.strm");
        var first = await StrmFileWriter.WriteIfChangedAsync(path, "http://127.0.0.1:8096/play/1\n");
        Assert.True(first);

        var fixedTime = new DateTime(2025, 1, 2, 3, 4, 5, DateTimeKind.Utc);
        File.SetLastWriteTimeUtc(path, fixedTime);

        // Identical content with CRLF line ending should normalize equal and skip rewrite
        var second = await StrmFileWriter.WriteIfChangedAsync(path, "http://127.0.0.1:8096/play/1\r\n");
        Assert.False(second);
        Assert.Equal(fixedTime, File.GetLastWriteTimeUtc(path));

        // Changed content must rewrite
        var third = await StrmFileWriter.WriteIfChangedAsync(path, "http://127.0.0.1:8096/play/2\n");
        Assert.True(third);
        Assert.Contains("/play/2", await File.ReadAllTextAsync(path));
    }

    [Theory]
    [InlineData("Movie: Part 1 / 2?*", "Movie - Part 1 - 2 -")]
    [InlineData("   ...Title...  ", "Title")]
    [InlineData("", "Unknown")]
    public void PathSanitizer_ProducesSafeNames(string input, string expectedPrefix)
    {
        var result = PathSanitizer.SanitizeFileName(input);
        Assert.StartsWith(expectedPrefix.Trim(' ', '-'), result);
        Assert.DoesNotContain(":", result);
        Assert.DoesNotContain("/", result);
        Assert.DoesNotContain("*", result);
    }

    [Fact]
    public void PathSanitizer_TruncatesLongNames()
    {
        var longName = new string('A', 250);
        var result = PathSanitizer.SanitizeFileName(longName, maxLength: 60);
        Assert.Equal(60, result.Length);
    }

    [Fact]
    public void DebouncedRefreshCoordinator_DeduplicatesParentAndChildPaths()
    {
        var root = Path.Combine(_tempDir, "movies");
        var child = Path.Combine(root, "SubFolder");
        var sibling = Path.Combine(_tempDir, "tv");
        var similarPrefix = Path.Combine(_tempDir, "movies-extra");

        var deduped = DebouncedRefreshCoordinator.DeduplicatePaths([child, root, sibling, similarPrefix, root]);

        Assert.Equal(3, deduped.Count);
        Assert.Contains(root, deduped);
        Assert.Contains(sibling, deduped);
        Assert.Contains(similarPrefix, deduped);
        Assert.DoesNotContain(child, deduped);
    }

    [Fact]
    public void WebIndexInjector_IsIdempotent()
    {
        var html = "<html><body><div>app</div></body></html>";
        var marker = "data-faserf-test=\"1\"";
        var snippet = $"<script {marker} src=\"/test.js\"></script>";

        var once = WebIndexInjector.ApplySnippet(html, marker, snippet);
        Assert.Contains(snippet, once);
        Assert.True(once.IndexOf(snippet, StringComparison.Ordinal) < once.IndexOf("</body>", StringComparison.Ordinal));

        var twice = WebIndexInjector.ApplySnippet(once, marker, snippet);
        Assert.Equal(once, twice);
    }

    [Fact]
    public async Task BoundedParallel_RespectsMaxConcurrency()
    {
        var current = 0;
        var maxSeen = 0;
        var items = Enumerable.Range(0, 24).ToList();

        await BoundedParallel.ForEachAsync(items, maxConcurrency: 3, async (_, ct) =>
        {
            var c = Interlocked.Increment(ref current);
            int snapshot;
            do
            {
                snapshot = Volatile.Read(ref maxSeen);
            }
            while (c > snapshot && Interlocked.CompareExchange(ref maxSeen, c, snapshot) != snapshot);

            await Task.Delay(15, ct);
            Interlocked.Decrement(ref current);
        });

        Assert.InRange(maxSeen, 1, 3);
    }

    public void Dispose()
    {
        try
        {
            if (Directory.Exists(_tempDir))
            {
                Directory.Delete(_tempDir, recursive: true);
            }
        }
        catch (IOException)
        {
            // Best-effort temp cleanup.
        }
    }
}
