// SPDX-License-Identifier: MIT
package de.faserf.plugin

/**
 * Minimal, zero-reflection YAML subset parser tailored for HA-style plugin manifests
 * (`config.yaml`) and localization files (`translations/<locale>.yaml`).
 */
internal object SimpleYamlReader {
    private data class YamlLine(val number: Int, val indent: Int, val text: String)

    fun parseToMap(yaml: String): Map<String, Any?> {
        val lines = yaml.replace("\r\n", "\n").split('\n').mapIndexedNotNull { idx, raw ->
            val leading = raw.takeWhile { it == ' ' || it == '\t' }
            if (leading.contains('\t')) {
                throw IllegalArgumentException("Tabs are not allowed in YAML indentation (line ${idx + 1})")
            }
            val stripped = stripComment(raw)
            if (stripped.isBlank()) null else YamlLine(idx + 1, stripped.takeWhile { it == ' ' }.length, stripped.trim())
        }
        if (lines.isEmpty()) return emptyMap()
        val (node, _) = parseMapping(lines, 0, lines[0].indent)
        return node
    }

    private fun parseMapping(lines: List<YamlLine>, start: Int, baseIndent: Int): Pair<Map<String, Any?>, Int> {
        val map = LinkedHashMap<String, Any?>()
        var idx = start
        while (idx < lines.size) {
            val line = lines[idx]
            if (line.indent < baseIndent) break
            if (line.indent > baseIndent) {
                throw IllegalArgumentException("Unexpected indentation at line ${line.number}: ${line.text}")
            }
            val colon = findMappingColon(line.text)
                ?: throw IllegalArgumentException("Expected key: value at line ${line.number}: ${line.text}")
            val key = unquote(line.text.substring(0, colon).trim())
            val rest = line.text.substring(colon + 1).trim()
            idx++
            when {
                rest == "|" || rest == ">" || rest == "|-" || rest == ">-" -> {
                    val (block, next) = parseBlockScalar(lines, idx, baseIndent, rest.startsWith(">"))
                    map[key] = block
                    idx = next
                }
                rest.isEmpty() -> {
                    if (idx < lines.size && lines[idx].indent > baseIndent) {
                        val child = lines[idx]
                        if (child.text.startsWith("- ") || child.text == "-") {
                            val (list, next) = parseSequence(lines, idx, child.indent)
                            map[key] = list
                            idx = next
                        } else {
                            val (nested, next) = parseMapping(lines, idx, child.indent)
                            map[key] = nested
                            idx = next
                        }
                    } else {
                        map[key] = null
                    }
                }
                else -> map[key] = parseScalar(rest)
            }
        }
        return map to idx
    }

    private fun parseSequence(lines: List<YamlLine>, start: Int, baseIndent: Int): Pair<List<Any?>, Int> {
        val list = mutableListOf<Any?>()
        var idx = start
        while (idx < lines.size) {
            val line = lines[idx]
            if (line.indent < baseIndent) break
            if (!line.text.startsWith("- ") && line.text != "-") break
            val rest = line.text.removePrefix("-").trim()
            idx++
            if (rest.isEmpty()) {
                if (idx < lines.size && lines[idx].indent > baseIndent) {
                    val child = lines[idx]
                    val (nested, next) = if (child.text.startsWith("- ") || child.text == "-") {
                        parseSequence(lines, idx, child.indent)
                    } else {
                        parseMapping(lines, idx, child.indent)
                    }
                    list.add(nested)
                    idx = next
                } else {
                    list.add(null)
                }
                continue
            }
            val colon = findMappingColon(rest)
            if (colon != null) {
                val entry = LinkedHashMap<String, Any?>()
                val key = unquote(rest.substring(0, colon).trim())
                val valRest = rest.substring(colon + 1).trim()
                if (valRest.isEmpty() && idx < lines.size && lines[idx].indent > baseIndent) {
                    val child = lines[idx]
                    val (nested, next) = if (child.text.startsWith("- ") || child.text == "-") {
                        parseSequence(lines, idx, child.indent)
                    } else {
                        parseMapping(lines, idx, child.indent)
                    }
                    entry[key] = nested
                    idx = next
                } else {
                    entry[key] = if (valRest.isEmpty()) null else parseScalar(valRest)
                }
                if (idx < lines.size && lines[idx].indent > baseIndent) {
                    val (more, next) = parseMapping(lines, idx, lines[idx].indent)
                    entry.putAll(more)
                    idx = next
                }
                list.add(entry)
            } else {
                list.add(parseScalar(rest))
            }
        }
        return list to idx
    }

    private fun parseBlockScalar(
        lines: List<YamlLine>,
        start: Int,
        parentIndent: Int,
        folded: Boolean,
    ): Pair<String, Int> {
        val buf = mutableListOf<String>()
        var idx = start
        while (idx < lines.size && lines[idx].indent > parentIndent) {
            buf.add(lines[idx].text)
            idx++
        }
        return buf.joinToString(if (folded) " " else "\n") to idx
    }

    private fun parseScalar(raw: String): Any? {
        if (raw.startsWith("[") && raw.endsWith("]")) {
            val inner = raw.substring(1, raw.length - 1).trim()
            if (inner.isEmpty()) return emptyList<Any?>()
            return splitInlineList(inner).map { parseScalar(it.trim()) }
        }
        if ((raw.startsWith("\"") && raw.endsWith("\"")) || (raw.startsWith("'") && raw.endsWith("'"))) {
            return unquote(raw)
        }
        return when (raw.lowercase()) {
            "true", "yes" -> true
            "false", "no" -> false
            "null", "~" -> null
            else -> raw.toLongOrNull() ?: raw.toDoubleOrNull() ?: raw
        }
    }

    private fun unquote(s: String): String {
        if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            return s.substring(1, s.length - 1)
                .replace("\\\"", "\"")
                .replace("\\n", "\n")
                .replace("\\\\", "\\")
        }
        if (s.length >= 2 && s.startsWith("'") && s.endsWith("'")) {
            return s.substring(1, s.length - 1).replace("''", "'")
        }
        return s
    }

    private fun stripComment(line: String): String {
        var inSingle = false
        var inDouble = false
        for (i in line.indices) {
            val ch = line[i]
            if (ch == '\'' && !inDouble) inSingle = !inSingle
            else if (ch == '"' && !inSingle && (i == 0 || line[i - 1] != '\\')) inDouble = !inDouble
            else if (ch == '#' && !inSingle && !inDouble && (i == 0 || line[i - 1].isWhitespace())) {
                return line.substring(0, i)
            }
        }
        return line
    }

    private fun findMappingColon(text: String): Int? {
        var inSingle = false
        var inDouble = false
        for (i in text.indices) {
            val ch = text[i]
            if (ch == '\'' && !inDouble) inSingle = !inSingle
            else if (ch == '"' && !inSingle && (i == 0 || text[i - 1] != '\\')) inDouble = !inDouble
            else if (ch == ':' && !inSingle && !inDouble && (i == text.lastIndex || text[i + 1].isWhitespace())) {
                return i
            }
        }
        return null
    }

    private fun splitInlineList(inner: String): List<String> {
        val parts = mutableListOf<String>()
        val cur = StringBuilder()
        var inSingle = false
        var inDouble = false
        for (ch in inner) {
            if (ch == '\'' && !inDouble) inSingle = !inSingle
            else if (ch == '"' && !inSingle) inDouble = !inDouble
            if (ch == ',' && !inSingle && !inDouble) {
                parts.add(cur.toString())
                cur.setLength(0)
            } else {
                cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) parts.add(cur.toString())
        return parts
    }
}
