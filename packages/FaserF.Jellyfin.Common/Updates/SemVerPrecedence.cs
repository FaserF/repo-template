using System.Text.RegularExpressions;

namespace FaserF.Jellyfin.Common.Updates;

/// <summary>Lenient SemVer 2.0 + CalVer version precedence matching update-check-spec.md.</summary>
public static partial class SemVerPrecedence
{
    private static readonly HashSet<string> MutableTags = new(StringComparer.OrdinalIgnoreCase)
    {
        "latest", "main", "master", "edge", "nightly", "snapshot", "canary", "dev",
    };

    private static readonly Dictionary<string, string> StageAliases = new(StringComparer.OrdinalIgnoreCase)
    {
        ["a"] = "alpha",
        ["b"] = "beta",
    };

    private static readonly Dictionary<string, int> StageRank = new(StringComparer.OrdinalIgnoreCase)
    {
        ["dev"] = 0,
        ["alpha"] = 1,
        ["beta"] = 2,
        ["rc"] = 3,
        ["post"] = 5,
    };

    [GeneratedRegex(@"\s*[(\[].*?[)\]]")]
    private static partial Regex BracketMetaRegex();

    [GeneratedRegex(@"-(alpine|slim|bookworm|bullseye|jammy|noble)$", RegexOptions.IgnoreCase)]
    private static partial Regex VariantSuffixRegex();

    [GeneratedRegex(@"^[a-zA-Z][a-zA-Z0-9._-]*?-v?(?=\d+\.)")]
    private static partial Regex PrefixBeforeVerRegex();

    [GeneratedRegex(@"^dev-[0-9a-f]{4,}$", RegexOptions.IgnoreCase)]
    private static partial Regex DevShaRegex();

    [GeneratedRegex(@"(?:_[a-zA-Z0-9-]+|-latest)$", RegexOptions.IgnoreCase)]
    private static partial Regex IncomparableSuffixRegex();

    [GeneratedRegex(@"^(\d+(?:\.\d+)*)(.*)$")]
    private static partial Regex CoreSplitRegex();

    [GeneratedRegex(@"[0-9]+|[a-zA-Z]+")]
    private static partial Regex TokenRegex();

    [GeneratedRegex(@"[._-]+")]
    private static partial Regex DelimRegex();

    public static bool IsMutableTag(string? tag) =>
        !string.IsNullOrWhiteSpace(tag) && MutableTags.Contains(tag.Trim());

    public static bool IsDevSha(string? version) =>
        !string.IsNullOrWhiteSpace(version) && DevShaRegex().IsMatch(Normalize(version));

    public static string Normalize(string? version)
    {
        if (string.IsNullOrWhiteSpace(version))
        {
            return string.Empty;
        }

        var cleaned = BracketMetaRegex().Replace(version, string.Empty).Trim();
        if (cleaned.Length == 0)
        {
            return string.Empty;
        }

        var plusIdx = cleaned.IndexOf('+', StringComparison.Ordinal);
        if (plusIdx >= 0)
        {
            cleaned = cleaned[..plusIdx].Trim();
        }

        if (!DevShaRegex().IsMatch(cleaned))
        {
            cleaned = PrefixBeforeVerRegex().Replace(cleaned, string.Empty);
        }

        if (cleaned.Length >= 2 && (cleaned[0] == 'v' || cleaned[0] == 'V') && char.IsDigit(cleaned[1]))
        {
            cleaned = cleaned[1..];
        }

        return VariantSuffixRegex().Replace(cleaned, string.Empty).Trim();
    }

    private static List<object> TokenizePre(string pre)
    {
        var list = new List<object>();
        foreach (var part in DelimRegex().Split(pre.Trim('.', '_', '-')))
        {
            if (part.Length == 0)
            {
                continue;
            }

            foreach (Match m in TokenRegex().Matches(part))
            {
                if (long.TryParse(m.Value, out var num))
                {
                    list.Add(num);
                }
                else
                {
                    var low = m.Value.ToLowerInvariant();
                    list.Add(StageAliases.TryGetValue(low, out var alias) ? alias : low);
                }
            }
        }

        return list;
    }

    private static (long[] Core, List<object> Pre)? ParseParts(string version)
    {
        var norm = Normalize(version);
        if (norm.Length == 0 || IsMutableTag(norm) || DevShaRegex().IsMatch(norm))
        {
            return null;
        }

        var m = CoreSplitRegex().Match(norm);
        if (!m.Success)
        {
            return null;
        }

        var core = m.Groups[1].Value.Split('.').Select(long.Parse).ToArray();
        var preRaw = m.Groups[2].Value.Trim();
        if (IncomparableSuffixRegex().IsMatch(preRaw))
        {
            return null;
        }
        if (preRaw.Length == 0 || preRaw.StartsWith('+'))
        {
            return (core, []);
        }

        return (core, TokenizePre(preRaw));
    }

    public static int? Compare(string? a, string? b, string? aPublished = null, string? bPublished = null)
    {
        if (string.IsNullOrWhiteSpace(a) || string.IsNullOrWhiteSpace(b) || IsMutableTag(a) || IsMutableTag(b))
        {
            return null;
        }

        if (IsDevSha(a) || IsDevSha(b))
        {
            if (!DateTimeOffset.TryParse(aPublished, out var ta) || !DateTimeOffset.TryParse(bPublished, out var tb))
            {
                return null;
            }

            return ta.CompareTo(tb);
        }

        var pa = ParseParts(a);
        var pb = ParseParts(b);
        if (pa is null || pb is null)
        {
            return null;
        }

        var maxCore = Math.Max(pa.Value.Core.Length, pb.Value.Core.Length);
        for (var i = 0; i < maxCore; i++)
        {
            var av = i < pa.Value.Core.Length ? pa.Value.Core[i] : 0;
            var bv = i < pb.Value.Core.Length ? pb.Value.Core[i] : 0;
            if (av != bv)
            {
                return av.CompareTo(bv);
            }
        }

        var preA = pa.Value.Pre;
        var preB = pb.Value.Pre;
        if (preA.Count == 0 && preB.Count == 0)
        {
            return 0;
        }

        if (preA.Count == 0)
        {
            return preB[0] is string sb && sb == "post" ? -1 : 1;
        }

        if (preB.Count == 0)
        {
            return preA[0] is string sa && sa == "post" ? 1 : -1;
        }

        if (preA[0] is string fa && preB[0] is string fb && StageRank.TryGetValue(fa, out var ra) && StageRank.TryGetValue(fb, out var rb) && ra != rb)
        {
            return ra.CompareTo(rb);
        }

        var minPre = Math.Min(preA.Count, preB.Count);
        for (var i = 0; i < minPre; i++)
        {
            var ia = preA[i];
            var ib = preB[i];
            if (Equals(ia, ib))
            {
                continue;
            }

            if (ia is long la && ib is long lb)
            {
                return la.CompareTo(lb);
            }

            if (ia is long && ib is string)
            {
                return -1;
            }

            if (ia is string && ib is long)
            {
                return 1;
            }

            return Math.Sign(string.Compare(ia.ToString(), ib.ToString(), StringComparison.Ordinal));
        }

        return preA.Count.CompareTo(preB.Count);
    }

    public static bool IsNewer(string? candidate, string? installed, string? candidatePublished = null, string? installedPublished = null) =>
        Compare(candidate, installed, candidatePublished, installedPublished) == 1;
}
