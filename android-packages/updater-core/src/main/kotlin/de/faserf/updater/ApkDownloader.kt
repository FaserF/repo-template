package de.faserf.updater

import de.faserf.network.FaserfHttpPool

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Hardened APK downloader with redirect allowlist, Range resume, and streaming SHA-256. */
class ApkDownloader(
    private val client: OkHttpClient = FaserfHttpPool.client(
        connectTimeoutMs = 15_000L,
        readTimeoutMs = 180_000L,
        followRedirects = false,
        followSslRedirects = false,
    ),
    private val maxBytes: Long = 200L * 1024L * 1024L,
    private val allowedHosts: Set<String> = setOf("github.com", "api.github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"),
) {
    fun isAllowedUrl(url: String): Boolean {
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        if (!"https".equals(uri.scheme, ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        return host in allowedHosts || host.endsWith(".githubusercontent.com")
    }

    suspend fun download(
        url: String,
        dest: File,
        expectedSha256: String,
        expectedSize: Long = 0L,
        isCancelled: () -> Boolean = { false },
        onProgress: (ProgressEvent) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        require(expectedSha256.length == 64) { "Refusing download without 64-hex SHA-256" }
        var currentUrl = url
        var redirects = 0
        val part = File(dest.parentFile, "${dest.name}.part")
        dest.parentFile?.mkdirs()

        while (true) {
            require(isAllowedUrl(currentUrl)) { "Disallowed download host: $currentUrl" }
            val existing = if (part.isFile) part.length() else 0L
            val reqBuilder = Request.Builder().url(currentUrl).header("User-Agent", "faserf-update/8.4.0")
            if (existing > 0L) reqBuilder.header("Range", "bytes=$existing-")
            val resp = client.newCall(reqBuilder.build()).execute()
            if (resp.code in 301..308) {
                val loc = resp.header("Location")
                resp.close()
                require(!loc.isNullOrBlank() && ++redirects <= 5) { "Too many or empty redirects" }
                currentUrl = loc
                continue
            }
            resp.use { r ->
                if (r.code == 416) {
                    part.delete()
                    error("Range not satisfiable; retry download")
                }
                check(r.code == 200 || r.code == 206) { "Download HTTP ${r.code}" }
                val append = r.code == 206 && existing > 0L
                val body = r.body ?: error("Empty download body")
                val total = if (append) existing + body.contentLength().coerceAtLeast(0L) else body.contentLength().takeIf { it > 0 } ?: expectedSize
                require(total <= maxBytes) { "APK exceeds size cap ($total > $maxBytes)" }

                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = if (append) existing else 0L
                if (append) {
                    part.inputStream().use { ins ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            digest.update(buf, 0, n)
                        }
                    }
                }
                val startNs = System.nanoTime()
                var lastEmitMs = 0L
                RandomAccessFile(part, "rw").use { raf ->
                    if (append) raf.seek(existing) else raf.setLength(0L)
                    body.byteStream().use { ins ->
                        val buf = ByteArray(65536)
                        while (true) {
                            if (isCancelled()) error("Download cancelled")
                            val n = ins.read(buf)
                            if (n <= 0) break
                            raf.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            downloaded += n
                            require(downloaded <= maxBytes) { "APK exceeded size cap" }
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastEmitMs >= 100L || (total > 0 && downloaded >= total)) {
                                lastEmitMs = nowMs
                                val sec = ((System.nanoTime() - startNs) / 1e9).coerceAtLeast(0.001)
                                val pct = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                                onProgress(ProgressEvent(InstallPhase.DOWNLOADING, pct, downloaded, total, downloaded / sec))
                            }
                        }
                    }
                }
                onProgress(ProgressEvent(InstallPhase.VERIFYING, 100, downloaded, downloaded))
                if (expectedSize > 0L && downloaded != expectedSize) {
                    part.delete()
                    error("APK size mismatch: expected $expectedSize got $downloaded")
                }
                val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualHex.equals(expectedSha256.trim(), ignoreCase = true)) {
                    part.delete()
                    error("APK SHA-256 verification failed")
                }
            }
            check(part.renameTo(dest)) { "Could not finalize APK file" }
            break
        }
        dest
    }
}
