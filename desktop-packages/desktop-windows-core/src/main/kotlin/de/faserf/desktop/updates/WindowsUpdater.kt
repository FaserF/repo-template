// SPDX-License-Identifier: MIT
package de.faserf.desktop.updates

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.lang.ProcessBuilder.Redirect
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

data class DesktopReleaseAsset(
    val name: String,
    val size: Long,
    val digest: String?,
    val browserDownloadUrl: String,
)

data class DesktopReleaseInfo(
    val tagName: String,
    val name: String = tagName,
    val prerelease: Boolean = false,
    val assets: List<DesktopReleaseAsset> = emptyList(),
)

class UpdateRejectedException(message: String) : Exception(message)

/**
 * Verified Windows self-updater supporting signed Appcast RSS feeds (Ed25519)
 * and GitHub Releases paired with `SHA256SUMS.txt`. Uses JDK `HttpClient` (zero extra deps).
 */
class WindowsUpdater(
    private val currentBuild: Long,
    private val feedUrl: String,
    private val publicKey: String,
    private val directory: Path,
    private val installerName: String = DEFAULT_INSTALLER_NAME,
    private val http: HttpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(15))
        .build(),
    private val start: (installer: Path, arguments: List<String>) -> Unit = ::startDetached,
    private val exit: () -> Unit = {},
) {
    suspend fun check(): AppcastItem? = withContext(Dispatchers.IO) {
        val xml = fetchText(feedUrl, MAX_FEED_BYTES)
        Appcast.parse(xml, OS).firstOrNull()?.takeIf { it.build > currentBuild }
    }

    suspend fun install(update: AppcastItem, progress: (Float) -> Unit = {}) {
        val installer = update.installer
        val file = downloadTo(installer.url, directory.resolve(installerName), installer.length, progress)
        val verified = withContext(Dispatchers.IO) { UpdateSignature.verify(file, installer.signature, publicKey) }
        if (!verified) {
            Files.deleteIfExists(file)
            throw UpdateRejectedException("The installer's Ed25519 signature does not match the update key")
        }
        start(file, INSTALLER_ARGUMENTS)
        exit()
    }

    suspend fun installFromRelease(
        release: DesktopReleaseInfo,
        asset: DesktopReleaseAsset,
        expectedSha256: String?,
        checksumsAsset: DesktopReleaseAsset? = release.assets.firstOrNull { it.name.equals("SHA256SUMS.txt", ignoreCase = true) },
        progress: (Float) -> Unit = {},
    ) {
        val sha256 = expectedSha256?.trim()?.removePrefix("sha256:")?.takeIf { it.length == 64 }
            ?: asset.digest?.trim()?.removePrefix("sha256:")?.takeIf { it.length == 64 }
            ?: checksumsAsset?.let { sums ->
                val text = withContext(Dispatchers.IO) { fetchText(sums.browserDownloadUrl, MAX_FEED_BYTES) }
                UpdateSignature.parseSha256Sums(text)[asset.name]
            }
            ?: throw UpdateRejectedException("No SHA-256 checksum available for ${asset.name}")

        val target = directory.resolve(asset.name)
        downloadTo(asset.browserDownloadUrl, target, asset.size.takeIf { it > 0 }, progress)
        val ok = withContext(Dispatchers.IO) { UpdateSignature.verifySha256(target, sha256) }
        if (!ok) {
            Files.deleteIfExists(target)
            throw UpdateRejectedException("SHA-256 verification failed for ${asset.name}")
        }
        start(target, INSTALLER_ARGUMENTS)
        exit()
    }

    private fun fetchText(url: String, maxBytes: Long): String {
        val request = HttpRequest.newBuilder().uri(URI.create(url)).timeout(Duration.ofSeconds(30)).GET().build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofByteArray())
        if (response.statusCode() !in 200..299) throw IOException("Update fetch answered HTTP ${response.statusCode()}")
        val bytes = response.body()
        if (bytes.size > maxBytes) throw IOException("Update metadata exceeds $maxBytes bytes")
        return String(bytes, StandardCharsets.UTF_8)
    }

    private suspend fun downloadTo(
        url: String,
        target: Path,
        expectedLength: Long?,
        progress: (Float) -> Unit,
    ): Path = withContext(Dispatchers.IO) {
        Files.createDirectories(directory)
        val request = HttpRequest.newBuilder().uri(URI.create(url)).timeout(Duration.ofMinutes(5)).GET().build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofInputStream())
        if (response.statusCode() !in 200..299) throw IOException("Installer download answered HTTP ${response.statusCode()}")
        val total = expectedLength ?: response.headers().firstValueAsLong("Content-Length").orElse(-1L).takeIf { it > 0 }
        var written = 0L
        var lastPercent = -1
        response.body().use { input ->
            Files.newOutputStream(target).use { output ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    written += read
                    if (expectedLength != null && written > expectedLength) break
                    output.write(buffer, 0, read)
                    if (total != null && total > 0) {
                        val pct = ((written * 100) / total).toInt().coerceIn(0, 100)
                        if (pct != lastPercent) { lastPercent = pct; progress(pct / 100f) }
                    }
                }
            }
        }
        if (expectedLength != null && written != expectedLength) {
            Files.deleteIfExists(target)
            throw UpdateRejectedException("Installer size mismatch: expected $expectedLength bytes, got $written")
        }
        target
    }

    companion object {
        private const val OS = "windows"
        const val DEFAULT_INSTALLER_NAME = "app-windows-installer.exe"
        private const val MAX_FEED_BYTES = 1L shl 20
        val INSTALLER_ARGUMENTS: List<String> = listOf("/SILENT", "/SP-")

        fun startDetached(installer: Path, arguments: List<String>) {
            ProcessBuilder(listOf(installer.toString()) + arguments)
                .redirectInput(Redirect.from(Path.of("NUL").toFile()))
                .redirectOutput(Redirect.DISCARD)
                .redirectError(Redirect.DISCARD)
                .start()
        }
    }
}
