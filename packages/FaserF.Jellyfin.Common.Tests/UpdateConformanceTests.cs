using System.Text.Json;
using FaserF.Jellyfin.Common.Updates;
using Xunit;

namespace FaserF.Jellyfin.Common.Tests;

public class UpdateConformanceTests
{
    private static string FixturePath(string name) =>
        Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "..", "..", "shared", "ecosystem", "update-conformance", name));

    [Fact]
    public void VersionCompareFixturesPass()
    {
        using var doc = JsonDocument.Parse(File.ReadAllText(FixturePath("version_compare.json")));
        foreach (var tag in doc.RootElement.GetProperty("mutable_tags").EnumerateArray())
        {
            Assert.True(SemVerPrecedence.IsMutableTag(tag.GetString()));
        }

        foreach (var c in doc.RootElement.GetProperty("normalize_cases").EnumerateArray())
        {
            Assert.Equal(c.GetProperty("expected").GetString(), SemVerPrecedence.Normalize(c.GetProperty("input").GetString()));
        }

        foreach (var c in doc.RootElement.GetProperty("compare_cases").EnumerateArray())
        {
            var expEl = c.GetProperty("expected");
            int? expected = expEl.ValueKind == JsonValueKind.Null ? null : expEl.GetInt32();
            var aPub = c.TryGetProperty("a_published", out var ap) ? ap.GetString() : null;
            var bPub = c.TryGetProperty("b_published", out var bp) ? bp.GetString() : null;
            Assert.Equal(expected, SemVerPrecedence.Compare(c.GetProperty("a").GetString(), c.GetProperty("b").GetString(), aPub, bPub));
        }
    }
}
