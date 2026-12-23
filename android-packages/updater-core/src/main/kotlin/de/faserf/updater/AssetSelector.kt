package de.faserf.updater

object AssetSelector {
    private val HEX64 = Regex("""^[0-9a-fA-F]{64}$""")

    fun parseDigest(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim().let {
            if (it.startsWith("sha256:", ignoreCase = true)) it.substring(7).trim() else it
        }
        return if (HEX64.matches(text)) text.lowercase() else null
    }

    fun parseSha256Sums(rawText: String, assetName: String): String? {
        val targetBase = assetName.replace('\\', '/').substringAfterLast('/').lowercase()
        for (line in rawText.lineSequence()) {
            val s = line.trim()
            if (s.isEmpty() || s.startsWith("#")) continue
            val parts = s.split(Regex("\\s+"), limit = 2)
            if (parts.size < 2 || !HEX64.matches(parts[0])) continue
            val entryBase = parts[1].trim().trimStart('*').replace('\\', '/').substringAfterLast('/').lowercase()
            if (entryBase == targetBase) return parts[0].lowercase()
        }
        return null
    }

    private fun globToRegex(glob: String): Regex {
        val sb = StringBuilder("^")
        for (ch in glob.lowercase()) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                '.', '(', ')', '+', '|', '^', '$', '[', ']', '{', '}', '\\' -> sb.append('\\').append(ch)
                else -> sb.append(ch)
            }
        }
        return Regex(sb.append('$').toString())
    }

    fun selectAsset(
        release: ReleaseInfo,
        exactName: String? = null,
        patterns: List<String> = listOf("*.apk"),
        abi: String? = null,
        flavor: String? = null,
        os: String? = null,
        arch: String? = null,
        sha256SumsText: String? = null,
    ): AssetSelection {
        val checksumUrl = release.assets
            .firstOrNull { it.name.equals("SHA256SUMS.txt", ignoreCase = true) }
            ?.browserDownloadUrl

        val chosen = if (!exactName.isNullOrBlank()) {
            release.assets.firstOrNull { it.name.equals(exactName.trim(), ignoreCase = true) }
        } else {
            val regexes = patterns.map(::globToRegex)
            val qualifiers = listOfNotNull(abi, flavor, os, arch).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            release.assets
                .filter { !it.name.equals("SHA256SUMS.txt", ignoreCase = true) }
                .filter { asset ->
                    val low = asset.name.lowercase()
                    regexes.any { it.matches(low) } && qualifiers.all { low.contains(it) }
                }
                .minWithOrNull(compareBy({ it.name.length }, { it.name }))
        } ?: return AssetSelection(null, null, checksumUrl)

        val sha = parseDigest(chosen.digest)
            ?: sha256SumsText?.let { parseSha256Sums(it, chosen.name) }
        return AssetSelection(chosen, sha, checksumUrl)
    }
}
