using System.Net;
using System.Net.Http.Headers;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.RegularExpressions;
using System.Xml.Linq;

namespace FaserF.Jellyfin.Common.Updates;

public sealed record ReleaseInfo(
    [property: JsonPropertyName("tag_name")] string TagName,
    [property: JsonPropertyName("name")] string Name = "",
    [property: JsonPropertyName("prerelease")] bool Prerelease = false,
    [property: JsonPropertyName("draft")] bool Draft = false,
    [property: JsonPropertyName("published_at")] string PublishedAt = "",
    [property: JsonPropertyName("html_url")] string HtmlUrl = "",
    [property: JsonPropertyName("body")] string Body = "");

public sealed record UpdateCheckResult(
    string Status,
    string InstalledVersion,
    string Source,
    bool Stale,
    ReleaseInfo? Target,
    IReadOnlyList<ReleaseInfo> Between,
    string? SkippedVersion = null,
    string? Reason = null);

/// <summary>Notify-only GitHub Releases checker for Jellyfin plugins (ETag + disk cache + Atom fallback).</summary>
public sealed partial class GitHubReleaseChecker
{
    private static readonly TimeSpan DefaultTtl = TimeSpan.FromHours(24);
    private static readonly TimeSpan DefaultCooldown = TimeSpan.FromMinutes(15);
    private readonly HttpClient _http;
    private readonly string? _cachePath;
    private readonly SemaphoreSlim _lock = new(1, 1);

    [GeneratedRegex(@"(^|[-.])dev([-.]|\d|$)", RegexOptions.IgnoreCase)]
    private static partial Regex DevTagRegex();

    [GeneratedRegex(@"-(alpha|a|beta|b|rc)([-.]?\d+)?", RegexOptions.IgnoreCase)]
    private static partial Regex BetaTagRegex();

    [GeneratedRegex(@"/releases/tag/([^/?#]+)")]
    private static partial Regex AtomTagRegex();

    public GitHubReleaseChecker(HttpClient? httpClient = null, string? cachePath = null)
    {
        _http = httpClient ?? new HttpClient { Timeout = TimeSpan.FromSeconds(10) };
        _cachePath = cachePath;
    }

    public static string Classify(ReleaseInfo rel)
    {
        var norm = SemVerPrecedence.Normalize(rel.TagName);
        if (SemVerPrecedence.IsDevSha(norm) || DevTagRegex().IsMatch(norm))
        {
            return "dev";
        }

        return rel.Prerelease || BetaTagRegex().IsMatch(norm) ? "beta" : "stable";
    }

    public static (ReleaseInfo? Target, List<ReleaseInfo> Between, string? Skipped) SelectCandidate(
        IEnumerable<ReleaseInfo> releases,
        string channel,
        string installedVersion,
        string? skipVersion = null)
    {
        var ch = string.IsNullOrWhiteSpace(channel) ? "stable" : channel.ToLowerInvariant();
        var eligible = releases
            .Where(r => !r.Draft && !SemVerPrecedence.IsMutableTag(r.TagName))
            .Where(r =>
            {
                var rc = Classify(r);
                return ch == "dev" || (ch == "beta" ? rc is "stable" or "beta" : rc == "stable");
            })
            .Where(r => string.IsNullOrWhiteSpace(installedVersion) || SemVerPrecedence.IsNewer(r.TagName, installedVersion, r.PublishedAt))
            .ToList();

        eligible.Sort((a, b) =>
        {
            var c = SemVerPrecedence.Compare(b.TagName, a.TagName, b.PublishedAt, a.PublishedAt);
            return c.HasValue && c.Value != 0 ? c.Value : string.Compare(b.PublishedAt, a.PublishedAt, StringComparison.Ordinal);
        });

        if (eligible.Count == 0)
        {
            return (null, [], null);
        }

        var target = eligible[0];
        if (!string.IsNullOrWhiteSpace(skipVersion))
        {
            var ns = SemVerPrecedence.Normalize(skipVersion);
            var nt = SemVerPrecedence.Normalize(target.TagName);
            if (string.Equals(ns, nt, StringComparison.OrdinalIgnoreCase) || SemVerPrecedence.Compare(target.TagName, skipVersion) == 0)
            {
                return (null, [], target.TagName);
            }
        }

        return (target, eligible, null);
    }

    public async Task<UpdateCheckResult> CheckAsync(
        string ownerRepo,
        string installedVersion,
        string channel = "stable",
        bool force = false,
        string? skipVersion = null,
        CancellationToken ct = default)
    {
        await _lock.WaitAsync(ct);
        try
        {
            var now = DateTimeOffset.UtcNow.ToUnixTimeSeconds();
            var entry = LoadEntry(ownerRepo);
            var age = entry.FetchedAt > 0 ? now - entry.FetchedAt : long.MaxValue;
            if (entry.NextAllowedAt > now || (entry.Releases.Count > 0 && age < (force ? DefaultCooldown : DefaultTtl).TotalSeconds))
            {
                return BuildResult(entry, installedVersion, channel, skipVersion, age >= DefaultTtl.TotalSeconds);
            }

            using var req = new HttpRequestMessage(HttpMethod.Get, $"https://api.github.com/repos/{ownerRepo}/releases?per_page=30");
            req.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/vnd.github+json"));
            req.Headers.TryAddWithoutValidation("X-GitHub-Api-Version", "2022-11-28");
            req.Headers.UserAgent.ParseAdd($"faserf-update/8.4.0 ({ownerRepo}/{installedVersion})");
            if (!string.IsNullOrEmpty(entry.Etag))
            {
                req.Headers.TryAddWithoutValidation("If-None-Match", entry.Etag);
            }

            try
            {
                using var resp = await _http.SendAsync(req, ct);
                if (resp.StatusCode == HttpStatusCode.NotModified && entry.Releases.Count > 0)
                {
                    entry = entry with { FetchedAt = now, NextAllowedAt = 0, Source = "api" };
                    SaveEntry(ownerRepo, entry);
                    return BuildResult(entry, installedVersion, channel, skipVersion, false);
                }

                if (resp.IsSuccessStatusCode)
                {
                    var body = await resp.Content.ReadAsStringAsync(ct);
                    var rels = JsonSerializer.Deserialize<List<ReleaseInfo>>(body) ?? [];
                    var etag = resp.Headers.ETag?.Tag ?? entry.Etag;
                    entry = new CacheEntry(etag, now, 0, "api", rels);
                    SaveEntry(ownerRepo, entry);
                    return BuildResult(entry, installedVersion, channel, skipVersion, false);
                }
            }
            catch (HttpRequestException)
            {
                // Fall through to Atom fallback.
            }

            var atom = await TryAtomFallbackAsync(ownerRepo, ct);
            if (atom.Count > 0)
            {
                entry = entry with { FetchedAt = now, Source = "atom", Releases = atom };
                SaveEntry(ownerRepo, entry);
                return BuildResult(entry, installedVersion, channel, skipVersion, false);
            }

            return entry.Releases.Count > 0
                ? BuildResult(entry with { Source = "cache" }, installedVersion, channel, skipVersion, true)
                : new UpdateCheckResult("failed", installedVersion, "cache", true, null, [], Reason: "unavailable");
        }
        finally
        {
            _lock.Release();
        }
    }

    private async Task<List<ReleaseInfo>> TryAtomFallbackAsync(string ownerRepo, CancellationToken ct)
    {
        try
        {
            var xml = await _http.GetStringAsync($"https://github.com/{ownerRepo}/releases.atom", ct);
            var doc = XDocument.Parse(xml);
            XNamespace ns = "http://www.w3.org/2005/Atom";
            var outList = new List<ReleaseInfo>();
            foreach (var e in doc.Descendants(ns + "entry"))
            {
                var href = e.Element(ns + "link")?.Attribute("href")?.Value ?? string.Empty;
                var m = AtomTagRegex().Match(href);
                if (!m.Success)
                {
                    continue;
                }

                var tag = m.Groups[1].Value;
                outList.Add(new ReleaseInfo(tag, e.Element(ns + "title")?.Value ?? tag, tag.Contains('-'), false, e.Element(ns + "updated")?.Value ?? string.Empty, href, e.Element(ns + "content")?.Value ?? string.Empty));
            }

            return outList;
        }
        catch (Exception)
        {
            return [];
        }
    }

    private static UpdateCheckResult BuildResult(CacheEntry entry, string installed, string channel, string? skip, bool stale)
    {
        var (target, between, skipped) = SelectCandidate(entry.Releases, channel, installed, skip);
        return target is null
            ? new UpdateCheckResult("up_to_date", installed, entry.Source, stale, null, [], skipped)
            : new UpdateCheckResult("available", installed, entry.Source, stale, target, between);
    }

    private sealed record CacheEntry(string Etag, long FetchedAt, long NextAllowedAt, string Source, List<ReleaseInfo> Releases);

    private CacheEntry LoadEntry(string repo)
    {
        if (string.IsNullOrEmpty(_cachePath) || !File.Exists(_cachePath))
        {
            return new CacheEntry(string.Empty, 0, 0, "api", []);
        }

        try
        {
            var doc = JsonSerializer.Deserialize<Dictionary<string, CacheEntry>>(File.ReadAllText(_cachePath));
            return doc is not null && doc.TryGetValue(repo, out var e) ? e : new CacheEntry(string.Empty, 0, 0, "api", []);
        }
        catch (Exception)
        {
            return new CacheEntry(string.Empty, 0, 0, "api", []);
        }
    }

    private void SaveEntry(string repo, CacheEntry entry)
    {
        if (string.IsNullOrEmpty(_cachePath))
        {
            return;
        }

        try
        {
            var doc = File.Exists(_cachePath)
                ? JsonSerializer.Deserialize<Dictionary<string, CacheEntry>>(File.ReadAllText(_cachePath)) ?? []
                : [];
            doc[repo] = entry;
            Directory.CreateDirectory(Path.GetDirectoryName(_cachePath)!);
            var tmp = _cachePath + ".tmp";
            File.WriteAllText(tmp, JsonSerializer.Serialize(doc));
            File.Move(tmp, _cachePath, true);
        }
        catch (IOException)
        {
            // Cache persistence is best-effort.
        }
    }
}
