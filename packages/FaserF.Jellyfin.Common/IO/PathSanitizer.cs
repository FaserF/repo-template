using System.Text.RegularExpressions;

namespace FaserF.Jellyfin.Common.IO;

/// <summary>
/// Produces deterministic, cross-platform safe file and folder names for Jellyfin libraries.
/// </summary>
public static partial class PathSanitizer
{
    private const string DefaultFallback = "Unknown";

    [GeneratedRegex(@"[<>:""/\\|?*\x00-\x1F]+", RegexOptions.Compiled)]
    private static partial Regex UnsafeCharsRegex();

    [GeneratedRegex(@"\s+", RegexOptions.Compiled)]
    private static partial Regex MultiSpaceRegex();

    /// <summary>
    /// Sanitizes <paramref name="name"/> by replacing invalid path characters, collapsing whitespace,
    /// trimming leading/trailing dots and spaces, and truncating to <paramref name="maxLength"/>.
    /// </summary>
    public static string SanitizeFileName(string? name, int maxLength = 140, string fallback = DefaultFallback)
    {
        var effectiveFallback = string.IsNullOrWhiteSpace(fallback) ? DefaultFallback : fallback.Trim();
        var effectiveMax = Math.Max(8, maxLength);

        var raw = string.IsNullOrWhiteSpace(name) ? effectiveFallback : name.Trim();
        var cleaned = UnsafeCharsRegex().Replace(raw, " - ");
        cleaned = MultiSpaceRegex().Replace(cleaned, " ").Trim(' ', '.');
        if (cleaned.Length > effectiveMax)
        {
            cleaned = cleaned[..effectiveMax].Trim(' ', '.');
        }

        return string.IsNullOrWhiteSpace(cleaned) ? effectiveFallback : cleaned;
    }
}
