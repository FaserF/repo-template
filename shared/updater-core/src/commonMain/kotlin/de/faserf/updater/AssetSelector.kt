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

    private fun osAliases(raw: String): List<String> = when (val v = raw.trim().lowercase()) {
        "windows", "win", "win32", "win64" -> listOf("windows", "win", "win64", "win32")
        "macos", "darwin", "osx" -> listOf("macos", "darwin", "osx")
        "android" -> listOf("android")
        "linux" -> listOf("linux")
        else -> listOf(v)
    }

    private fun archAliases(raw: String): List<String> = when (val v = raw.trim().lowercase()) {
        "x86_64", "x86-64", "x64", "amd64" -> listOf("x86_64", "x86-64", "x64", "amd64")
        "arm64", "aarch64", "arm64-v8a" -> listOf("arm64", "aarch64", "arm64-v8a")
        "armeabi-v7a", "armv7", "armhf" -> listOf("armeabi-v7a", "armv7", "armhf")
        else -> listOf(v)
    }

    private fun matchesToken(assetNameLower: String, candidate: String): Boolean {
        val escaped = Regex.escape(candidate)
        if (candidate == "x86") {
            return Regex("""(^|[^a-z0-9])x86($|[^a-z0-9_-]|[_-](?!64($|[^a-z0-9])))""").containsMatchIn(assetNameLower)
        }
        return Regex("""(^|[^a-z0-9])$escaped($|[^a-z0-9])""").containsMatchIn(assetNameLower)
    }

    private fun matchesAnyToken(assetNameLower: String, candidates: List<String>): Boolean =
        candidates.any { matchesToken(assetNameLower, it) }

    private fun isExcludedFormFactor(assetNameLower: String, allowWear: Boolean, allowAuto: Boolean): Boolean {
        val isWear = matchesToken(assetNameLower, "wear") || matchesToken(assetNameLower, "wearos") ||
            matchesToken(assetNameLower, "watch")
        val isAuto = matchesToken(assetNameLower, "automotive") || matchesToken(assetNameLower, "androidauto") ||
            matchesToken(assetNameLower, "car")
        return (!allowWear && isWear) || (!allowAuto && isAuto)
    }

    private fun explicitlyRequests(term: String?, vararg keywords: String): Boolean {
        if (term.isNullOrBlank()) return false
        val low = term.lowercase()
        return keywords.any { low.contains(it) }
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
            val abiNorm = abi?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val flavorNorm = flavor?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val osNorm = os?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val archNorm = arch?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val allowWear = explicitlyRequests(flavorNorm, "wear", "watch")
            val allowAuto = explicitlyRequests(flavorNorm, "automotive", "androidauto", "auto", "car")

            release.assets
                .filter { !it.name.equals("SHA256SUMS.txt", ignoreCase = true) }
                .filter { asset ->
                    val low = asset.name.lowercase()
                    regexes.any { it.matches(low) } &&
                        !isExcludedFormFactor(low, allowWear = allowWear, allowAuto = allowAuto) &&
                        (abiNorm == null || matchesAnyToken(low, archAliases(abiNorm))) &&
                        (flavorNorm == null || low.contains(flavorNorm)) &&
                        (osNorm == null || matchesAnyToken(low, osAliases(osNorm))) &&
                        (archNorm == null || matchesAnyToken(low, archAliases(archNorm)))
                }
                .minWithOrNull(compareBy({ it.name.length }, { it.name }))
        } ?: return AssetSelection(null, null, checksumUrl)

        val sha = parseDigest(chosen.digest)
            ?: sha256SumsText?.let { parseSha256Sums(it, chosen.name) }
        return AssetSelection(chosen, sha, checksumUrl)
    }

    /**
     * Intelligent Android form-factor & ABI selector:
     * - Excludes Wear OS and Automotive APKs unless explicitly requested via [flavor] or [assetHint].
     * - On TV: prefers `tv`/`leanback` APK, then `universal`, then matching ABI.
     * - On Phone: excludes `tv`-only APKs, prefers device ABI (`arm64-v8a`/`armv8`, etc.), then `universal`.
     */
    fun selectAssetForDevice(
        release: ReleaseInfo,
        isTv: Boolean,
        supportedAbis: List<String> = emptyList(),
        flavor: String? = null,
        assetHint: String? = null,
        patterns: List<String> = listOf("*.apk", "*.apkm", "*.xapk", "*.apks"),
        sha256SumsText: String? = null,
    ): AssetSelection {
        val checksumUrl = release.assets
            .firstOrNull { it.name.equals("SHA256SUMS.txt", ignoreCase = true) }
            ?.browserDownloadUrl
        val regexes = patterns.map(::globToRegex)
        val flavorNorm = flavor?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val hintNorm = assetHint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val allowWear = explicitlyRequests(flavorNorm, "wear", "watch") || explicitlyRequests(hintNorm, "wear", "watch")
        val allowAuto = explicitlyRequests(flavorNorm, "automotive", "androidauto", "auto", "car") ||
            explicitlyRequests(hintNorm, "automotive", "androidauto", "auto", "car")

        val candidates = release.assets
            .filter { !it.name.equals("SHA256SUMS.txt", ignoreCase = true) }
            .filter { asset ->
                val low = asset.name.lowercase()
                regexes.any { it.matches(low) } &&
                    !isExcludedFormFactor(low, allowWear = allowWear, allowAuto = allowAuto) &&
                    (flavorNorm == null || low.contains(flavorNorm)) &&
                    (hintNorm == null || low.contains(hintNorm))
            }
        if (candidates.isEmpty()) return AssetSelection(null, null, checksumUrl)

        val scored = candidates.mapNotNull { asset ->
            val low = asset.name.lowercase()
            val isTvAsset = matchesToken(low, "tv") || matchesToken(low, "leanback") || matchesToken(low, "androidtv")
            val isUniversal = matchesToken(low, "universal") || matchesToken(low, "all")
            val isArm64 = matchesToken(low, "arm64") || matchesToken(low, "arm64-v8a") ||
                matchesToken(low, "armv8") || matchesToken(low, "aarch64")
            val isArmV7 = matchesToken(low, "armeabi-v7a") || matchesToken(low, "armv7")
            val isX86_64 = matchesToken(low, "x86_64") || matchesToken(low, "amd64")
            val isX86 = matchesToken(low, "x86") && !isX86_64

            if (!isTv && isTvAsset) return@mapNotNull null

            var score = 0
            if (isTv && isTvAsset) score += 100
            if (isUniversal) score += 25
            if (low.endsWith(".apk")) score += 20
            if (low.contains("release")) score += 5
            if (flavorNorm == null) {
                if (matchesToken(low, "full")) score += 10
                if (low.startsWith("app-") || low.startsWith("app_")) score += 5
            }

            val abiList = if (supportedAbis.isEmpty()) listOf("arm64-v8a", "armeabi-v7a") else supportedAbis
            abiList.forEachIndexed { idx, rawAbi ->
                val weight = (abiList.size - idx) * 40
                val norm = rawAbi.lowercase()
                when {
                    norm.contains("arm64") && isArm64 -> score += weight
                    (norm.contains("armeabi") || norm.contains("v7")) && isArmV7 -> score += weight
                    norm.contains("x86_64") && isX86_64 -> score += weight
                    norm == "x86" && isX86 -> score += weight
                }
            }
            // If no explicit arch token is present, treat as universal fallback
            if (!isArm64 && !isArmV7 && !isX86_64 && !isX86 && !isUniversal) score += 15
            asset to score
        }

        val chosen = scored
            .maxWithOrNull(compareBy<Pair<ReleaseAsset, Int>>({ it.second }, { -it.first.name.length }))
            ?.first ?: candidates.first()

        val sha = parseDigest(chosen.digest)
            ?: sha256SumsText?.let { parseSha256Sums(it, chosen.name) }
        return AssetSelection(chosen, sha, checksumUrl)
    }
}
