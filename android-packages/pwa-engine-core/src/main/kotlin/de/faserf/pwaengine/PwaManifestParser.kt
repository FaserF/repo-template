// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import android.util.Log
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal object PwaManifestParser {
    private const val TAG = "PwaManifestParser"
    private val LINK_TAG_REGEX = Regex("""<link\b([^>]*)/?>""", RegexOption.IGNORE_CASE)
    private val META_TAG_REGEX = Regex("""<meta\b([^>]*)/?>""", RegexOption.IGNORE_CASE)
    private val TITLE_TAG_REGEX = Regex(
        """<title\b[^>]*>(.*?)</title>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val ATTR_REGEX = Regex("""([a-zA-Z_:][a-zA-Z0-9_.:-]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""")
    private val SIZE_REGEX = Regex("""(\d+)\s*x\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val VALID_DISPLAY_MODES = setOf("fullscreen", "standalone", "minimal-ui", "browser")

    fun normalizeUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty()) { "URL must not be empty" }
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val uri = URI(withScheme)
        val scheme = (uri.scheme ?: "https").lowercase(Locale.ROOT)
        require(scheme == "http" || scheme == "https") { "Only http and https URLs are supported" }
        val host = uri.host?.lowercase(Locale.ROOT)
            ?: throw IllegalArgumentException("URL is missing a host: $rawUrl")
        val defaultPort = (scheme == "https" && uri.port == 443) || (scheme == "http" && uri.port == 80)
        val portPart = if (uri.port != -1 && !defaultPort) ":${uri.port}" else ""
        val path = uri.rawPath.orEmpty().let { if (it.isEmpty() || it == "/") "/" else it.trimEnd('/') }
        val query = uri.rawQuery?.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
        return "$scheme://$host$portPart$path$query"
    }

    fun pwaIdFromUrl(url: String): String {
        val normalized = runCatching { normalizeUrl(url) }.getOrDefault(url.trim().lowercase(Locale.ROOT))
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(StandardCharsets.UTF_8))
        return digest.take(8).joinToString(separator = "") { byte -> "%02x".format(Locale.ROOT, byte) }
    }

    fun resolveUrl(baseUrl: String, relativeOrAbsolute: String): String {
        val candidate = relativeOrAbsolute.trim()
        if (candidate.isEmpty()) return baseUrl
        return runCatching {
            val base = URI(baseUrl)
            if (candidate.startsWith("//")) "${base.scheme ?: "https"}:$candidate" else base.resolve(candidate).toString()
        }.getOrElse { ex ->
            Log.w(TAG, "Failed to resolve URL '$candidate' against '$baseUrl': ${ex.message}")
            candidate
        }
    }

    fun extractHtmlMetadata(html: String, pageUrl: String): HtmlPageMetadata {
        val title = TITLE_TAG_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?.let(::decodeHtmlEntities)?.trim()?.takeIf { it.isNotEmpty() }
        var applicationName: String? = null
        var description: String? = null
        var themeColorHex: String? = null
        var manifestUrl: String? = null
        var appleTouchIconUrl: String? = null
        var iconUrl: String? = null
        var bestIconScore = -1

        for (match in META_TAG_REGEX.findAll(html)) {
            val attrs = parseAttributes(match.groupValues[1])
            val name = attrs["name"]?.lowercase(Locale.ROOT) ?: continue
            val content = attrs["content"]?.let(::decodeHtmlEntities)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            when (name) {
                "theme-color" -> if (themeColorHex == null) themeColorHex = normalizeHexColor(content)
                "application-name" -> if (applicationName == null) applicationName = content
                "description" -> if (description == null) description = content
            }
        }

        for (match in LINK_TAG_REGEX.findAll(html)) {
            val attrs = parseAttributes(match.groupValues[1])
            val relTokens = attrs["rel"]?.lowercase(Locale.ROOT)?.split(Regex("""\s+"""))?.toSet().orEmpty()
            val href = attrs["href"]?.let(::decodeHtmlEntities)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val resolved = resolveUrl(pageUrl, href)
            when {
                "manifest" in relTokens && manifestUrl == null -> manifestUrl = resolved
                "apple-touch-icon" in relTokens || "apple-touch-icon-precomposed" in relTokens -> {
                    val size = maxIconDimension(attrs["sizes"].orEmpty())
                    if (appleTouchIconUrl == null || size > bestIconScore) {
                        appleTouchIconUrl = resolved
                        bestIconScore = maxOf(bestIconScore, size)
                    }
                }
                "icon" in relTokens -> {
                    val candidateScore = scoreIcon(PwaIconCandidate(resolved, attrs["sizes"].orEmpty(), attrs["type"].orEmpty()))
                    if (iconUrl == null || candidateScore > bestIconScore) {
                        iconUrl = resolved
                        bestIconScore = candidateScore
                    }
                }
            }
        }

        return HtmlPageMetadata(title, applicationName, description, themeColorHex, manifestUrl, appleTouchIconUrl, iconUrl)
    }

    fun parseManifestJson(
        json: String,
        pageUrl: String,
        baseIconFallback: String? = null,
        manifestUrl: String? = null,
    ): PwaManifestMetadata {
        val obj = JSONObject(json)
        val resolveBase = manifestUrl ?: pageUrl
        val hostFallback = runCatching { URI(pageUrl).host.orEmpty() }.getOrDefault("Web App").ifBlank { "Web App" }
        val rawName = obj.optStringOrNull("name")?.trim()
        val rawShortName = obj.optStringOrNull("short_name")?.trim()
        val startUrl = obj.optStringOrNull("start_url")?.let { resolveUrl(resolveBase, it) } ?: pageUrl
        val scopeUrl = obj.optStringOrNull("scope")?.let { resolveUrl(resolveBase, it) } ?: defaultScopeFor(startUrl)
        val displayMode = obj.optStringOrNull("display")?.lowercase(Locale.ROOT)
            ?.takeIf { it in VALID_DISPLAY_MODES } ?: "standalone"
        val version = (obj.optStringOrNull("version") ?: obj.optStringOrNull("version_name"))
            ?.trim()?.ifBlank { InstalledPwa.DEFAULT_VERSION } ?: InstalledPwa.DEFAULT_VERSION
        val icons = parseIconsArray(obj.optJSONArray("icons"), resolveBase)

        return PwaManifestMetadata(
            name = rawName ?: rawShortName ?: hostFallback,
            shortName = rawShortName ?: rawName ?: hostFallback,
            startUrl = startUrl,
            scopeUrl = scopeUrl,
            iconUrl = selectBestIcon(icons)?.url ?: baseIconFallback,
            themeColorHex = normalizeHexColor(obj.optStringOrNull("theme_color")),
            backgroundColorHex = normalizeHexColor(obj.optStringOrNull("background_color")),
            displayMode = displayMode,
            description = obj.optStringOrNull("description")?.trim(),
            manifestUrl = manifestUrl,
            icons = icons,
            version = version,
            lastUpdatedMs = System.currentTimeMillis(),
        )
    }

    fun defaultScopeFor(startUrl: String): String =
        runCatching {
            val uri = URI(startUrl)
            "${uri.scheme}://${uri.authority}/"
        }.getOrDefault(startUrl)

    fun selectBestIcon(icons: List<PwaIconCandidate>): PwaIconCandidate? = icons.maxByOrNull(::scoreIcon)

    private fun parseIconsArray(array: JSONArray?, resolveBase: String): List<PwaIconCandidate> {
        if (array == null) return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val iconObj = array.optJSONObject(i) ?: continue
                val src = iconObj.optStringOrNull("src") ?: continue
                add(
                    PwaIconCandidate(
                        url = resolveUrl(resolveBase, src),
                        sizes = iconObj.optString("sizes", ""),
                        type = iconObj.optString("type", ""),
                        purpose = iconObj.optString("purpose", "any"),
                    ),
                )
            }
        }
    }

    private fun scoreIcon(icon: PwaIconCandidate): Int {
        val typeLower = icon.type.lowercase(Locale.ROOT)
        val urlLower = icon.url.lowercase(Locale.ROOT)
        val formatBonus = when {
            typeLower.contains("png") || urlLower.endsWith(".png") -> 10_000
            typeLower.contains("webp") || urlLower.endsWith(".webp") -> 9_500
            typeLower.contains("jpeg") || typeLower.contains("jpg") || urlLower.endsWith(".jpg") -> 5_000
            typeLower.contains("svg") || urlLower.endsWith(".svg") -> 1_000
            else -> 4_000
        }
        val sizeScore = maxIconDimension(icon.sizes).coerceAtMost(2048)
        val purposeBonus = if (icon.purpose.lowercase(Locale.ROOT).contains("any")) 100 else 0
        return formatBonus + sizeScore + purposeBonus
    }

    private fun maxIconDimension(sizes: String): Int =
        SIZE_REGEX.findAll(sizes).fold(0) { acc, m ->
            maxOf(acc, m.groupValues[1].toIntOrNull() ?: 0, m.groupValues[2].toIntOrNull() ?: 0)
        }

    private fun normalizeHexColor(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() && it.startsWith("#") } ?: return null
        val hex = trimmed.substring(1)
        return when (hex.length) {
            3 -> "#${hex.map { "$it$it" }.joinToString("")}".uppercase(Locale.ROOT)
            6, 8 -> if (hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) "#$hex".uppercase(Locale.ROOT) else null
            else -> null
        }
    }

    private fun parseAttributes(rawAttrs: String): Map<String, String> =
        ATTR_REGEX.findAll(rawAttrs).associate { match ->
            match.groupValues[1].lowercase(Locale.ROOT) to
                match.groupValues[2].ifEmpty { match.groupValues[3].ifEmpty { match.groupValues[4] } }
        }

    private fun decodeHtmlEntities(input: String): String =
        input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
}
