using System.Text;
using System.Text.RegularExpressions;
using Microsoft.Extensions.Logging;

namespace FaserF.Jellyfin.Common.Web;

/// <summary>
/// Idempotently injects or removes a plugin script tag in Jellyfin's web client index.html.
/// </summary>
public static class WebIndexInjector
{
    private static readonly UTF8Encoding Utf8NoBom = new(false);

    /// <summary>
    /// Ensures <paramref name="snippet"/> is present once in <paramref name="indexPath"/> before <c>&lt;/body&gt;</c>.
    /// Uses <paramref name="marker"/> to avoid duplicate injections and updates only when content changes.
    /// Returns <c>true</c> if the file was modified.
    /// </summary>
    public static bool EnsureInjected(
        string indexPath,
        string marker,
        string snippet,
        ILogger? logger = null)
    {
        if (string.IsNullOrWhiteSpace(indexPath) || !File.Exists(indexPath) || string.IsNullOrWhiteSpace(snippet))
        {
            return false;
        }

        try
        {
            var html = File.ReadAllText(indexPath, Encoding.UTF8);
            var updated = ApplySnippet(html, marker, snippet);
            if (string.Equals(html, updated, StringComparison.Ordinal))
            {
                return false;
            }

            File.WriteAllText(indexPath, updated, Utf8NoBom);
            logger?.LogInformation("Updated Jellyfin web index injection ({Marker}) in {Path}.", marker, indexPath);
            return true;
        }
        catch (UnauthorizedAccessException ex)
        {
            logger?.LogWarning(ex, "Access denied updating Jellyfin index.html at {Path}", indexPath);
            return false;
        }
        catch (IOException ex)
        {
            logger?.LogWarning(ex, "I/O error updating Jellyfin index.html at {Path}", indexPath);
            return false;
        }
    }

    /// <summary>
    /// Removes an existing injected block matching <paramref name="blockPattern"/> if present.
    /// </summary>
    public static bool RemoveInjected(string indexPath, Regex blockPattern, ILogger? logger = null)
    {
        if (string.IsNullOrWhiteSpace(indexPath) || !File.Exists(indexPath))
        {
            return false;
        }

        try
        {
            var html = File.ReadAllText(indexPath, Encoding.UTF8);
            var updated = blockPattern.Replace(html, string.Empty);
            if (string.Equals(html, updated, StringComparison.Ordinal))
            {
                return false;
            }

            File.WriteAllText(indexPath, updated, Utf8NoBom);
            return true;
        }
        catch (UnauthorizedAccessException ex)
        {
            logger?.LogWarning(ex, "Access denied cleaning Jellyfin index.html at {Path}", indexPath);
            return false;
        }
        catch (IOException ex)
        {
            logger?.LogWarning(ex, "I/O error cleaning Jellyfin index.html at {Path}", indexPath);
            return false;
        }
    }

    /// <summary>
    /// Pure helper for applying an idempotent snippet before <c>&lt;/body&gt;</c>.
    /// </summary>
    public static string ApplySnippet(string html, string marker, string snippet)
    {
        if (string.IsNullOrEmpty(html) || (!string.IsNullOrEmpty(marker) && html.Contains(marker, StringComparison.Ordinal)))
        {
            return html;
        }

        var bodyCloseIdx = html.LastIndexOf("</body>", StringComparison.OrdinalIgnoreCase);
        if (bodyCloseIdx >= 0)
        {
            return string.Concat(html.AsSpan(0, bodyCloseIdx), snippet, "\n", html.AsSpan(bodyCloseIdx));
        }

        return html + "\n" + snippet;
    }
}
