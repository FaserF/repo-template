// SPDX-License-Identifier: MIT
package de.faserf.common.news

import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import de.faserf.common.text.SmartCharsetDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * Bounded parallel `og:image` / `twitter:image` enricher for direct publisher articles
 * whose RSS/Atom item omitted a thumbnail. Caches results in memory across refreshes.
 */
object NewsImageEnricher {
    private const val MAX_ENRICH_PER_BATCH = 8
    private const val MAX_HEAD_BYTES = 180_000
    private val imageCache = ConcurrentHashMap<String, String>()

    private val client = FaserfHttpPool.client(
        connectTimeoutMs = 2_000,
        readTimeoutMs = 2_500,
        callTimeoutMs = 3_000,
        followRedirects = true,
    )

    private val META_PATTERNS = listOf(
        Regex("""<meta[^>]+property=["']og:image(?::secure_url)?["'][^>]+content=["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE),
        Regex("""<meta[^>]+content=["'](https?://[^"']+)["'][^>]+property=["']og:image(?::secure_url)?["']""", RegexOption.IGNORE_CASE),
        Regex("""<meta[^>]+name=["']twitter:image(?::src)?["'][^>]+content=["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE),
        Regex("""<meta[^>]+content=["'](https?://[^"']+)["'][^>]+name=["']twitter:image(?::src)?["']""", RegexOption.IGNORE_CASE),
    )

    fun extractMetaImageUrl(html: String): String {
        if (html.isBlank()) return ""
        val head = if (html.length > MAX_HEAD_BYTES) html.substring(0, MAX_HEAD_BYTES) else html
        for (pattern in META_PATTERNS) {
            val found = pattern.find(head)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (found.startsWith("http") && !GoogleNewsUrlResolver.isPlaceholderImage(found) && !isLowValueIcon(found)) {
                return found.replace("&amp;", "&")
            }
        }
        return ""
    }

    suspend fun enrichMissingImages(
        articles: List<NewsArticle>,
        maxFetch: Int = MAX_ENRICH_PER_BATCH,
    ): List<NewsArticle> = withContext(Dispatchers.IO) {
        val candidates = articles
            .filter { it.imageUrl.isBlank() && it.url.startsWith("http") && !GoogleNewsUrlResolver.isGoogleNewsWrapperUrl(it.url) }
        if (candidates.isEmpty()) return@withContext articles

        val resolvedMap = ConcurrentHashMap<String, String>()
        val toFetch = mutableListOf<NewsArticle>()
        for (art in candidates) {
            val cached = imageCache[art.url]
            if (cached != null) {
                if (cached.isNotBlank()) resolvedMap[art.url] = cached
            } else if (toFetch.size < maxFetch) {
                toFetch.add(art)
            }
        }

        if (toFetch.isNotEmpty()) {
            coroutineScope {
                toFetch.map { art ->
                    async {
                        val found = fetchOgImage(art.url)
                        imageCache[art.url] = found
                        if (found.isNotBlank()) resolvedMap[art.url] = found
                    }
                }.awaitAll()
            }
        }

        if (resolvedMap.isEmpty()) articles
        else articles.map { art ->
            val enriched = resolvedMap[art.url]
            if (art.imageUrl.isBlank() && !enriched.isNullOrBlank()) art.copy(imageUrl = enriched) else art
        }
    }

    private fun fetchOgImage(url: String): String = try {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 17) CevlonHub/1.0")
            .header("Accept", "text/html,application/xhtml+xml")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return ""
            val ct = resp.header("Content-Type").orEmpty()
            if (ct.isNotBlank() && !ct.contains("html", ignoreCase = true)) return ""
            val body = resp.body ?: return ""
            val buf = ByteArray(minOf(body.contentLength().takeIf { it > 0 }?.toInt() ?: MAX_HEAD_BYTES, MAX_HEAD_BYTES))
            val stream = body.byteStream()
            var total = 0
            while (total < buf.size) {
                val read = stream.read(buf, total, buf.size - total)
                if (read <= 0) break
                total += read
            }
            if (total <= 0) "" else extractMetaImageUrl(SmartCharsetDecoder.decodeBytes(buf.copyOf(total), resp.header("Content-Type")))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ""
    }

    private fun isLowValueIcon(url: String): Boolean {
        val l = url.lowercase()
        return l.endsWith(".ico") || l.endsWith(".svg") || l.contains("favicon") || l.contains("1x1")
    }
}
