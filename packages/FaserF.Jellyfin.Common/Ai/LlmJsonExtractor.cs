using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace FaserF.Jellyfin.Common.Ai;

/// <summary>
/// Robust extractor for LLM text and JSON payloads, handling think tags, markdown code fences,
/// reasoning_content fallbacks, and OpenAI array-of-parts message content.
/// </summary>
public static partial class LlmJsonExtractor
{
    [GeneratedRegex(@"<think\b[^>]*>.*?</think>", RegexOptions.Singleline | RegexOptions.IgnoreCase)]
    private static partial Regex ThinkBlockRegex();

    [GeneratedRegex(@"<think\b[^>]*>.*$", RegexOptions.Singleline | RegexOptions.IgnoreCase)]
    private static partial Regex UnclosedThinkBlockRegex();

    [GeneratedRegex(@"^\s*```(?:json|JSON|javascript|js|text)?\s*\r?\n?(.*?)\r?\n?```\s*$", RegexOptions.Singleline)]
    private static partial Regex FullCodeFenceRegex();

    [GeneratedRegex(@"```(?:json|JSON)?\s*\r?\n?(.*?)\r?\n?```", RegexOptions.Singleline)]
    private static partial Regex EmbeddedCodeFenceRegex();

    /// <summary>Removes <c>&lt;think&gt;...&lt;/think&gt;</c> reasoning blocks from LLM output.</summary>
    public static string StripThinkTags(string? input)
    {
        if (string.IsNullOrEmpty(input))
        {
            return string.Empty;
        }

        var cleaned = ThinkBlockRegex().Replace(input, string.Empty);
        cleaned = UnclosedThinkBlockRegex().Replace(cleaned, string.Empty);
        return cleaned.Trim();
    }

    /// <summary>Strips surrounding or embedded markdown triple-backtick code fences.</summary>
    public static string StripCodeFences(string? input)
    {
        if (string.IsNullOrEmpty(input))
        {
            return string.Empty;
        }

        var trimmed = input.Trim();
        var fullMatch = FullCodeFenceRegex().Match(trimmed);
        if (fullMatch.Success)
        {
            return fullMatch.Groups[1].Value.Trim();
        }

        var embedded = EmbeddedCodeFenceRegex().Match(trimmed);
        if (embedded.Success)
        {
            return embedded.Groups[1].Value.Trim();
        }

        return trimmed;
    }

    /// <summary>
    /// Cleans raw LLM message text or OpenAI chat-completion message JSON payload (including
    /// <c>reasoning_content</c> fallback and array-of-parts content).
    /// </summary>
    public static string CleanMessageContent(string? input)
    {
        if (string.IsNullOrWhiteSpace(input))
        {
            return string.Empty;
        }

        var trimmed = input.Trim();
        if (trimmed[0] == '{' || trimmed[0] == '[')
        {
            var extracted = TryExtractMessageText(trimmed);
            if (extracted is not null)
            {
                trimmed = extracted;
            }
        }

        return StripCodeFences(StripThinkTags(trimmed)).Trim();
    }

    /// <summary>Extracts the first balanced JSON object or array substring from free-form text.</summary>
    public static string? ExtractBalancedJsonArrayOrObject(string? input)
    {
        if (string.IsNullOrWhiteSpace(input))
        {
            return null;
        }

        var text = StripCodeFences(StripThinkTags(input));
        for (var i = 0; i < text.Length; i++)
        {
            var opener = text[i];
            if (opener is not '{' and not '[')
            {
                continue;
            }

            var closer = opener == '{' ? '}' : ']';
            var end = FindMatchingClose(text, i, opener, closer);
            if (end > i)
            {
                return text[i..(end + 1)];
            }
        }

        return null;
    }

    /// <summary>Parses the first valid JSON object or array embedded in LLM output.</summary>
    public static JsonElement ExtractJsonElement(string? input)
    {
        var cleaned = CleanMessageContent(input);
        if (TryParseCloned(cleaned, out var direct))
        {
            return direct;
        }

        var balanced = ExtractBalancedJsonArrayOrObject(input);
        if (balanced is not null && TryParseCloned(balanced, out var extracted))
        {
            return extracted;
        }

        throw new JsonException("No valid JSON object or array found in LLM output.");
    }

    private static string? TryExtractMessageText(string json)
    {
        try
        {
            using var doc = JsonDocument.Parse(json);
            var root = doc.RootElement;
            if (root.ValueKind == JsonValueKind.Array)
            {
                var joined = ExtractPartsText(root);
                return joined.Length > 0 ? joined : null;
            }

            if (root.ValueKind != JsonValueKind.Object)
            {
                return null;
            }

            // Full OpenAI chat completion envelope support.
            if (root.TryGetProperty("choices", out var choices)
                && choices.ValueKind == JsonValueKind.Array
                && choices.GetArrayLength() > 0
                && choices[0].TryGetProperty("message", out var nestedMsg)
                && nestedMsg.ValueKind == JsonValueKind.Object)
            {
                return ExtractMessageObjectText(nestedMsg);
            }

            if (root.TryGetProperty("content", out _) || root.TryGetProperty("reasoning_content", out _))
            {
                return ExtractMessageObjectText(root);
            }

            return null;
        }
        catch (JsonException)
        {
            return null;
        }
    }

    private static string? ExtractMessageObjectText(JsonElement message)
    {
        if (message.TryGetProperty("content", out var content))
        {
            if (content.ValueKind == JsonValueKind.String)
            {
                var text = content.GetString();
                if (!string.IsNullOrWhiteSpace(text))
                {
                    return text;
                }
            }
            else if (content.ValueKind == JsonValueKind.Array)
            {
                var parts = ExtractPartsText(content);
                if (!string.IsNullOrWhiteSpace(parts))
                {
                    return parts;
                }
            }
        }

        if (message.TryGetProperty("reasoning_content", out var reasoning) && reasoning.ValueKind == JsonValueKind.String)
        {
            var text = reasoning.GetString();
            if (!string.IsNullOrWhiteSpace(text))
            {
                return text;
            }
        }

        return null;
    }

    private static string ExtractPartsText(JsonElement array)
    {
        var sb = new StringBuilder();
        foreach (var part in array.EnumerateArray())
        {
            if (part.ValueKind == JsonValueKind.String)
            {
                sb.Append(part.GetString());
            }
            else if (part.ValueKind == JsonValueKind.Object
                     && part.TryGetProperty("text", out var textProp)
                     && textProp.ValueKind == JsonValueKind.String)
            {
                sb.Append(textProp.GetString());
            }
        }

        return sb.ToString();
    }

    private static int FindMatchingClose(string text, int start, char opener, char closer)
    {
        var depth = 0;
        var inString = false;
        var escaped = false;

        for (var i = start; i < text.Length; i++)
        {
            var ch = text[i];
            if (inString)
            {
                if (escaped)
                {
                    escaped = false;
                }
                else if (ch == '\\')
                {
                    escaped = true;
                }
                else if (ch == '"')
                {
                    inString = false;
                }

                continue;
            }

            if (ch == '"')
            {
                inString = true;
            }
            else if (ch == opener)
            {
                depth++;
            }
            else if (ch == closer)
            {
                depth--;
                if (depth == 0)
                {
                    return i;
                }
            }
        }

        return -1;
    }

    private static bool TryParseCloned(string candidate, out JsonElement element)
    {
        if (string.IsNullOrWhiteSpace(candidate))
        {
            element = default;
            return false;
        }

        try
        {
            using var doc = JsonDocument.Parse(candidate);
            element = doc.RootElement.Clone();
            return true;
        }
        catch (JsonException)
        {
            element = default;
            return false;
        }
    }
}
