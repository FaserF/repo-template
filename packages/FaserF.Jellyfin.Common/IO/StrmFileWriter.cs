using System.Text;
using Microsoft.Extensions.Logging;

namespace FaserF.Jellyfin.Common.IO;

/// <summary>
/// Writes .strm, .nfo, and similar text assets only when normalized content differs,
/// preserving file mtime to avoid unnecessary Jellyfin rescans.
/// </summary>
public static class StrmFileWriter
{
    private static readonly UTF8Encoding Utf8NoBom = new(false);

    /// <summary>
    /// Writes <paramref name="content"/> to <paramref name="path"/> only when the file does not exist
    /// or its normalized text differs. Returns <c>true</c> if the file was created or updated.
    /// </summary>
    public static async Task<bool> WriteIfChangedAsync(
        string path,
        string content,
        ILogger? logger = null,
        CancellationToken cancellationToken = default)
    {
        if (string.IsNullOrWhiteSpace(path))
        {
            return false;
        }

        try
        {
            if (File.Exists(path))
            {
                var info = new FileInfo(path);
                if (Math.Abs(info.Length - Utf8NoBom.GetByteCount(content)) <= 8)
                {
                    var existing = await File.ReadAllTextAsync(path, Encoding.UTF8, cancellationToken).ConfigureAwait(false);
                    if (string.Equals(Normalize(existing), Normalize(content), StringComparison.Ordinal))
                    {
                        return false;
                    }
                }
            }

            var dir = Path.GetDirectoryName(path);
            if (!string.IsNullOrWhiteSpace(dir))
            {
                Directory.CreateDirectory(dir);
            }

            var tempPath = $"{path}.tmp.{Environment.ProcessId}.{Guid.NewGuid():N}";
            try
            {
                await File.WriteAllTextAsync(tempPath, content, Utf8NoBom, cancellationToken).ConfigureAwait(false);
                File.Move(tempPath, path, overwrite: true);
            }
            catch
            {
                try
                {
                    if (File.Exists(tempPath))
                    {
                        File.Delete(tempPath);
                    }
                }
                catch (IOException cleanupEx)
                {
                    logger?.LogDebug(cleanupEx, "Failed to remove temporary file {TempPath}", tempPath);
                }

                throw;
            }

            return true;
        }
        catch (OperationCanceledException)
        {
            throw;
        }
        catch (UnauthorizedAccessException ex)
        {
            logger?.LogWarning(ex, "Access denied writing {Path}", path);
            return false;
        }
        catch (IOException ex)
        {
            logger?.LogWarning(ex, "I/O error writing {Path}", path);
            return false;
        }
    }

    /// <summary>
    /// Normalizes line endings, optional BOM, and trailing newlines for stable comparison.
    /// </summary>
    public static string Normalize(string text)
    {
        if (string.IsNullOrEmpty(text))
        {
            return string.Empty;
        }

        return text
            .TrimStart('\uFEFF')
            .Replace("\r\n", "\n", StringComparison.Ordinal)
            .TrimEnd('\r', '\n');
    }
}
