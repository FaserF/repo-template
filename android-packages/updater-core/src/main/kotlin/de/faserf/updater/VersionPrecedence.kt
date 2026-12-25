package de.faserf.updater

import java.time.Instant

object VersionPrecedence {
    val MUTABLE_TAGS: Set<String> = setOf(
        "latest", "main", "master", "edge", "nightly", "snapshot", "canary", "dev",
    )
    private val BRACKET_META = Regex("""\s*[(\[].*?[)\]]""")
    private val VARIANT_SUFFIX = Regex("""-(alpine|slim|bookworm|bullseye|jammy|noble)$""", RegexOption.IGNORE_CASE)
    private val PREFIX_BEFORE_VER = Regex("""^[a-zA-Z][a-zA-Z0-9._-]*?-v?(?=\d+\.)""")
    private val DEV_SHA = Regex("""^dev-[0-9a-f]{4,}$""", RegexOption.IGNORE_CASE)
    private val INCOMPARABLE_SUFFIX = Regex("""(?:_[a-zA-Z0-9-]+|-latest)$""", RegexOption.IGNORE_CASE)
    private val CORE_SPLIT = Regex("""^(\d+(?:\.\d+)*)(.*)$""")
    private val TOKEN = Regex("""[0-9]+|[a-zA-Z]+""")

    private val STAGE_ALIASES = mapOf("a" to "alpha", "b" to "beta")
    private val STAGE_RANK = mapOf("dev" to 0, "alpha" to 1, "beta" to 2, "rc" to 3, "post" to 5)

    fun isMutableTag(tag: String?): Boolean =
        !tag.isNullOrBlank() && tag.trim().lowercase() in MUTABLE_TAGS

    fun isDevSha(version: String?): Boolean =
        !version.isNullOrBlank() && DEV_SHA.matches(normalize(version))

    fun normalize(version: String?): String {
        if (version.isNullOrBlank()) return ""
        var cleaned = BRACKET_META.replace(version, "").trim()
        if (cleaned.isEmpty()) return ""
        val plusIdx = cleaned.indexOf('+')
        if (plusIdx >= 0) cleaned = cleaned.substring(0, plusIdx).trim()
        if (!DEV_SHA.matches(cleaned)) {
            cleaned = PREFIX_BEFORE_VER.replace(cleaned, "")
        }
        if (cleaned.length >= 2 && (cleaned[0] == 'v' || cleaned[0] == 'V') && cleaned[1].isDigit()) {
            cleaned = cleaned.substring(1)
        }
        return VARIANT_SUFFIX.replace(cleaned, "").trim()
    }

    private fun tokenizePre(pre: String): List<Any> {
        val out = mutableListOf<Any>()
        for (part in pre.trim('.', '_', '-').split(Regex("[._-]+"))) {
            if (part.isEmpty()) continue
            for (m in TOKEN.findAll(part)) {
                val tok = m.value
                val num = tok.toLongOrNull()
                if (num != null) out.add(num)
                else {
                    val low = tok.lowercase()
                    out.add(STAGE_ALIASES[low] ?: low)
                }
            }
        }
        return out
    }

    private fun parseParts(version: String): Pair<List<Long>, List<Any>>? {
        val norm = normalize(version)
        if (norm.isEmpty() || isMutableTag(norm) || DEV_SHA.matches(norm)) return null
        val m = CORE_SPLIT.matchEntire(norm) ?: return null
        val core = m.groupValues[1].split(".").map { it.toLong() }
        val preRaw = m.groupValues[2].trim()
        if (INCOMPARABLE_SUFFIX.containsMatchIn(preRaw)) return null
        if (preRaw.isEmpty() || preRaw.startsWith("+")) return core to emptyList()
        return core to tokenizePre(preRaw)
    }

    private fun compareCore(a: List<Long>, b: List<Long>): Int {
        val maxLen = maxOf(a.size, b.size)
        for (i in 0 until maxLen) {
            val av = a.getOrElse(i) { 0L }
            val bv = b.getOrElse(i) { 0L }
            if (av != bv) return av.compareTo(bv)
        }
        return 0
    }

    private fun comparePre(a: List<Any>, b: List<Any>): Int {
        if (a.isEmpty() && b.isEmpty()) return 0
        if (a.isEmpty()) return if (b[0] == "post") -1 else 1
        if (b.isEmpty()) return if (a[0] == "post") 1 else -1

        val af = a[0]
        val bf = b[0]
        if (af is String && bf is String) {
            val ra = STAGE_RANK[af]
            val rb = STAGE_RANK[bf]
            if (ra != null && rb != null && ra != rb) return ra.compareTo(rb)
        }
        val minLen = minOf(a.size, b.size)
        for (i in 0 until minLen) {
            val ia = a[i]
            val ib = b[i]
            if (ia == ib) continue
            return when {
                ia is Long && ib is Long -> ia.compareTo(ib)
                ia is Long && ib is String -> -1
                ia is String && ib is Long -> 1
                else -> ia.toString().compareTo(ib.toString()).coerceIn(-1, 1)
            }
        }
        return a.size.compareTo(b.size)
    }

    fun compare(
        a: String?,
        b: String?,
        aPublished: String? = null,
        bPublished: String? = null,
    ): Int? {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return null
        if (isMutableTag(a) || isMutableTag(b)) return null
        if (isDevSha(a) || isDevSha(b)) {
            val ta = runCatching { Instant.parse(aPublished).toEpochMilli() }.getOrNull() ?: return null
            val tb = runCatching { Instant.parse(bPublished).toEpochMilli() }.getOrNull() ?: return null
            return ta.compareTo(tb)
        }
        val pa = parseParts(a) ?: return null
        val pb = parseParts(b) ?: return null
        val c = compareCore(pa.first, pb.first)
        return if (c != 0) c else comparePre(pa.second, pb.second)
    }

    fun isNewer(
        candidate: String?,
        installed: String?,
        candidatePublished: String? = null,
        installedPublished: String? = null,
    ): Boolean = compare(candidate, installed, candidatePublished, installedPublished) == 1
}
