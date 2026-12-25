// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object PwaManifestFetcher {
    private const val TAG = "PwaManifestFetcher"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 12_000
    private const val MAX_HTML_BYTES = 1_048_576
    private const val MAX_MANIFEST_BYTES = 524_288
    private const val MAX_ICON_BYTES = 2_097_152
    private const val USER_AGENT = "FaserfPwaEngine/1.0 (Android)"
    private const val ICONS_DIR = "pwa_icons"

    fun normalizeUrl(rawUrl: String): String = PwaManifestParser.normalizeUrl(rawUrl)

    fun pwaIdFromUrl(url: String): String = PwaManifestParser.pwaIdFromUrl(url)

    fun resolveUrl(baseUrl: String, relativeOrAbsolute: String): String =
        PwaManifestParser.resolveUrl(baseUrl, relativeOrAbsolute)

    fun extractHtmlMetadata(html: String, pageUrl: String): HtmlPageMetadata =
        PwaManifestParser.extractHtmlMetadata(html, pageUrl)

    fun parseManifestJson(
        json: String,
        pageUrl: String,
        baseIconFallback: String? = null,
        manifestUrl: String? = null,
    ): PwaManifestMetadata = PwaManifestParser.parseManifestJson(json, pageUrl, baseIconFallback, manifestUrl)

    internal fun selectBestIcon(icons: List<PwaIconCandidate>): PwaIconCandidate? =
        PwaManifestParser.selectBestIcon(icons)

    suspend fun fetchManifestPreview(rawUrl: String): PwaManifestMetadata = withContext(Dispatchers.IO) {
        val normalizedUrl = normalizeUrl(rawUrl)
        val html = httpGetBytes(normalizedUrl, MAX_HTML_BYTES)?.toString(StandardCharsets.UTF_8).orEmpty()
        val htmlMeta = extractHtmlMetadata(html, normalizedUrl)
        val fallbackIcon = htmlMeta.appleTouchIconUrl ?: htmlMeta.iconUrl
        val manifestCandidateUrl = htmlMeta.manifestUrl ?: resolveUrl(normalizedUrl, "/manifest.webmanifest")

        val manifestJson = httpGetBytes(manifestCandidateUrl, MAX_MANIFEST_BYTES)
            ?.toString(StandardCharsets.UTF_8)
            ?.trim()
            ?.takeIf { it.startsWith("{") }

        val now = System.currentTimeMillis()
        if (manifestJson != null) {
            val parsed = runCatching {
                parseManifestJson(manifestJson, normalizedUrl, fallbackIcon, manifestCandidateUrl)
            }.onFailure { ex ->
                Log.w(TAG, "Manifest parse failed for $manifestCandidateUrl: ${ex.message}")
            }.getOrNull()
            if (parsed != null) {
                return@withContext parsed.copy(
                    themeColorHex = parsed.themeColorHex ?: htmlMeta.themeColorHex,
                    description = parsed.description ?: htmlMeta.description,
                    lastUpdatedMs = now,
                )
            }
        }

        val hostFallback = runCatching { URI(normalizedUrl).host.orEmpty() }.getOrDefault("Web App").ifBlank { "Web App" }
        val derivedName = htmlMeta.applicationName ?: htmlMeta.title ?: hostFallback
        PwaManifestMetadata(
            name = derivedName,
            shortName = derivedName.take(24),
            startUrl = normalizedUrl,
            scopeUrl = PwaManifestParser.defaultScopeFor(normalizedUrl),
            iconUrl = fallbackIcon,
            themeColorHex = htmlMeta.themeColorHex,
            backgroundColorHex = null,
            displayMode = "standalone",
            description = htmlMeta.description,
            manifestUrl = null,
            icons = fallbackIcon?.let { listOf(PwaIconCandidate(it)) }.orEmpty(),
            version = InstalledPwa.DEFAULT_VERSION,
            lastUpdatedMs = now,
        )
    }

    suspend fun fetchAndInstall(context: Context, url: String): InstalledPwa = withContext(Dispatchers.IO) {
        val meta = fetchManifestPreview(url)
        val id = pwaIdFromUrl(meta.startUrl)
        val existing = PwaRegistryStore.getById(context, id)
        val savedIconPath = meta.iconUrl?.let { downloadAndSaveIcon(context, id, it) } ?: existing?.iconPath
        val now = System.currentTimeMillis()
        val pwa = InstalledPwa(
            id = id,
            name = meta.name,
            shortName = meta.shortName,
            startUrl = meta.startUrl,
            scopeUrl = meta.scopeUrl,
            iconPath = savedIconPath,
            themeColorHex = meta.themeColorHex,
            backgroundColorHex = meta.backgroundColorHex,
            displayMode = meta.displayMode,
            notificationsEnabled = existing?.notificationsEnabled ?: true,
            mediaBridgeEnabled = existing?.mediaBridgeEnabled ?: true,
            pullToRefresh = existing?.pullToRefresh ?: false,
            installedAtMs = existing?.installedAtMs ?: now,
            version = meta.version.ifBlank { InstalledPwa.DEFAULT_VERSION },
            lastUpdatedMs = now,
        )
        if (existing != null) PwaRegistryStore.update(context, pwa) else PwaRegistryStore.install(context, pwa)
    }

    suspend fun refreshInstalled(context: Context, existing: InstalledPwa): InstalledPwa = withContext(Dispatchers.IO) {
        val meta = fetchManifestPreview(existing.startUrl)
        val savedIconPath = meta.iconUrl?.let { downloadAndSaveIcon(context, existing.id, it) } ?: existing.iconPath
        val updated = existing.copy(
            name = meta.name,
            shortName = meta.shortName,
            scopeUrl = meta.scopeUrl,
            iconPath = savedIconPath,
            themeColorHex = meta.themeColorHex ?: existing.themeColorHex,
            backgroundColorHex = meta.backgroundColorHex ?: existing.backgroundColorHex,
            displayMode = meta.displayMode,
            version = meta.version.ifBlank { existing.version },
            lastUpdatedMs = System.currentTimeMillis(),
        )
        PwaRegistryStore.update(context, updated)
    }

    private fun downloadAndSaveIcon(context: Context, id: String, iconUrl: String): String? {
        val bytes = httpGetBytes(iconUrl, MAX_ICON_BYTES) ?: return null
        val dir = File(context.filesDir, ICONS_DIR).apply { mkdirs() }
        val target = File(dir, "$id.png")
        return runCatching {
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            FileOutputStream(target).use { out ->
                if (bitmap != null) {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    bitmap.recycle()
                } else {
                    out.write(bytes)
                }
            }
            target.absolutePath
        }.onFailure { ex ->
            Log.w(TAG, "Failed saving icon for $id from $iconUrl: ${ex.message}")
        }.getOrNull()
    }

    private fun httpGetBytes(urlString: String, maxBytes: Int): ByteArray? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "text/html,application/manifest+json,application/json,image/*;q=0.9,*/*;q=0.5")
            }
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                val out = ByteArrayOutputStream()
                var total = 0
                while (total < maxBytes) {
                    val read = input.read(buffer, 0, minOf(buffer.size, maxBytes - total))
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    total += read
                }
                out.toByteArray()
            }
        } catch (ex: Exception) {
            Log.w(TAG, "HTTP GET failed for $urlString: ${ex.message}")
            null
        } finally {
            connection?.disconnect()
        }
    }
}
