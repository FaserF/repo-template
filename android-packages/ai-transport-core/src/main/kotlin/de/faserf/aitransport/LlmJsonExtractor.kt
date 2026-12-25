// SPDX-License-Identifier: MIT
package de.faserf.aitransport

import org.json.JSONArray
import org.json.JSONObject

/**
 * Utilities for cleaning and extracting structured text/JSON from OpenAI/OmniRoute
 * chat completion responses, including reasoning models that emit `<think>` blocks
 * or Markdown code fences.
 */
object LlmJsonExtractor {
    private val THINK_BLOCK_REGEX = Regex("(?is)<think>.*?</think>")
    private val UNCLOSED_THINK_REGEX = Regex("(?is)<think>.*$")

    /**
     * Removes `<think>...</think>` reasoning blocks (and any truncated trailing `<think>` block).
     */
    fun stripThinkTags(raw: String): String {
        if (!raw.contains("<think>", ignoreCase = true)) return raw.trim()
        val withoutClosed = THINK_BLOCK_REGEX.replace(raw, "")
        return UNCLOSED_THINK_REGEX.replace(withoutClosed, "").trim()
    }

    /**
     * Strips optional Markdown triple-backtick fences around structured JSON responses.
     */
    fun stripCodeFences(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstNewline = trimmed.indexOf('\n')
        val withoutOpen = if (firstNewline >= 0) {
            trimmed.substring(firstNewline + 1)
        } else {
            trimmed.removePrefix("```")
        }
        val closeIdx = withoutOpen.lastIndexOf("```")
        return (if (closeIdx >= 0) withoutOpen.substring(0, closeIdx) else withoutOpen).trim()
    }

    /**
     * Extracts the first balanced JSON object (`{...}`) or array (`[...]`) from [raw],
     * respecting JSON string literals and backslash escapes. Returns `null` if none exists.
     */
    fun extractBalancedJson(raw: String): String? {
        val cleaned = stripCodeFences(stripThinkTags(raw))
        val startIdx = cleaned.indexOfFirst { it == '{' || it == '[' }
        if (startIdx < 0) return null

        val opener = cleaned[startIdx]
        val closer = if (opener == '{') '}' else ']'
        var depth = 0
        var inString = false
        var escaped = false

        for (i in startIdx until cleaned.length) {
            val ch = cleaned[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                opener -> depth++
                closer -> {
                    depth--
                    if (depth == 0) {
                        return cleaned.substring(startIdx, i + 1)
                    }
                }
            }
        }
        return null
    }

    /**
     * Extracts assistant text content from an OpenAI/OmniRoute `choices[i]` JSON object.
     * Supports string `message.content`, array-of-parts `message.content`,
     * fallback `message.reasoning_content`, and legacy completion `text`.
     */
    fun extractContentFromChoiceJson(choice: JSONObject, stripThinking: Boolean = true): String {
        val message = choice.optJSONObject("message")
        val raw = if (message != null) {
            val fromContent = extractContentField(message.opt("content"))
            if (fromContent.isNotBlank()) {
                fromContent
            } else {
                message.optString("reasoning_content", "")
            }
        } else {
            ""
        }.ifBlank {
            choice.optString("text", "")
        }

        return if (stripThinking) stripThinkTags(raw) else raw.trim()
    }

    /**
     * Extracts content from the first choice in a full `/chat/completions` JSON response body.
     */
    fun extractContentFromResponseJson(responseBody: String, stripThinking: Boolean = true): String {
        val root = JSONObject(responseBody)
        val choices = root.optJSONArray("choices") ?: return ""
        if (choices.length() == 0) return ""
        val first = choices.optJSONObject(0) ?: return ""
        return extractContentFromChoiceJson(first, stripThinking = stripThinking)
    }

    private fun extractContentField(value: Any?): String = when (value) {
        null, JSONObject.NULL -> ""
        is String -> value
        is JSONArray -> buildList {
            for (i in 0 until value.length()) {
                when (val part = value.opt(i)) {
                    is String -> if (part.isNotBlank()) add(part)
                    is JSONObject -> {
                        val type = part.optString("type", "").lowercase()
                        if (type.isNotEmpty() && type != "text" && type != "output_text") continue
                        val text = part.optString("text", "").ifBlank { part.optString("content", "") }
                        if (text.isNotBlank()) add(text)
                    }
                }
            }
        }.joinToString("\n")
        else -> value.toString()
    }
}
