// SPDX-License-Identifier: MIT
package de.faserf.plugin

import de.faserf.network.FaserfHttpPool

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Normalized coordinates for a GitHub or raw-hosted HA-style plugin repository.
 */
data class NormalizedGitHubRepo(
    val owner: String,
    val repo: String,
    val branch: String,
    val subPath: String,
    val rawBaseUrl: String,
    val repositoryJsonUrl: String,
    val htmlUrl: String,
)

/**
 * Fetched plugin package contents ready for validation, permission diffing, and installation.
 */
data class RemotePluginPackage(
    val repo: NormalizedGitHubRepo,
    val entry: PluginRepositoryEntry,
    val manifest: PluginManifest,
    val uiDocument: PluginUiDocument? = null,
    val pluginJs: String? = null,
    val docsMd: String? = null,
    val translations: Map<String, PluginTranslations> = emptyMap(),
)

/**
 * Security diff computed before applying an update to an installed third-party plugin.
 */
data class PermissionEscalationDiff(
    val slug: String,
    val oldVersion: String,
    val newVersion: String,
    val addedPermissions: Set<PluginPermission>,
    val removedPermissions: Set<PluginPermission>,
    val addedDomains: Set<String>,
    val removedDomains: Set<String>,
) {
    val hasEscalation: Boolean
        get() = addedPermissions.isNotEmpty() || addedDomains.isNotEmpty()
}

/**
 * Result of verifying and safely extracting a release `.zip` archive.
 */
data class ZipExtractResult(
    val extractedFiles: List<String>,
    val verifiedSha256: String,
)

/**
 * Client for normalizing GitHub/raw plugin repository URLs, fetching HA-style plugin
 * packages, verifying release ZIPs with zip-slip protection, and diffing permissions.
 */
class GitHubPluginRepositoryClient(
    private val httpClient: OkHttpClient = FaserfHttpPool.baseClient,
    private val maxZipBytes: Long = 32L * 1024L * 1024L,
    private val maxZipEntries: Int = 512,
) {
    suspend fun fetchRepositoryIndex(rawRepoUrl: String): Pair<NormalizedGitHubRepo, PluginRepositoryIndex> =
        withContext(Dispatchers.IO) {
            val repo = normalizeRepoUrl(rawRepoUrl)
            val json = getText(repo.repositoryJsonUrl)
            repo to PluginYamlParser.parseRepositoryIndex(json)
        }

    suspend fun fetchPluginPackage(
        repo: NormalizedGitHubRepo,
        entry: PluginRepositoryEntry,
    ): RemotePluginPackage = withContext(Dispatchers.IO) {
        val base = "${repo.rawBaseUrl.trimEnd('/')}/${entry.path.trim('/')}"
        val configYaml = getText("$base/config.yaml")
        val manifest = PluginYamlParser.parseManifest(configYaml, defaultSlug = entry.slug)
        val uiJson = getOptionalText("$base/ui.json")
        val pluginJs = getOptionalText("$base/plugin.js")
        val docsMd = getOptionalText("$base/DOCS.md")
        val translations = buildMap {
            for (locale in listOf("en", "de")) {
                getOptionalText("$base/translations/$locale.yaml")?.let { yaml ->
                    put(locale, PluginYamlParser.parseTranslations(yaml, locale))
                }
            }
        }
        RemotePluginPackage(
            repo = repo,
            entry = entry,
            manifest = manifest,
            uiDocument = uiJson?.let(PluginUiDslCodec::parse),
            pluginJs = pluginJs,
            docsMd = docsMd,
            translations = translations,
        )
    }

    /**
     * Downloads a plugin release `.zip`, enforces strict SHA-256 verification, and extracts
     * entries into [targetDir] with canonical path zip-slip protection.
     */
    suspend fun downloadAndVerifyZip(
        url: String,
        expectedSha256: String,
        targetDir: File,
    ): ZipExtractResult = withContext(Dispatchers.IO) {
        val normalizedExpected = expectedSha256.trim().lowercase()
        require(normalizedExpected.matches(Regex("""^[0-9a-f]{64}$"""))) {
            "Expected SHA-256 must be a 64-character hex string"
        }
        val bytes = getBytes(url)
        require(bytes.size.toLong() <= maxZipBytes) { "Archive exceeds max allowed size ($maxZipBytes bytes)" }
        val actualHash = sha256Hex(bytes)
        if (actualHash != normalizedExpected) {
            throw SecurityException("SHA-256 mismatch: expected $normalizedExpected, got $actualHash")
        }
        extractZipSafely(bytes, targetDir, actualHash)
    }

    internal fun extractZipSafely(bytes: ByteArray, targetDir: File, verifiedSha256: String): ZipExtractResult {
        targetDir.mkdirs()
        val canonicalRoot = targetDir.canonicalFile.toPath()
        val extracted = mutableListOf<String>()
        var totalWritten = 0L
        var entryCount = 0

        ZipInputStream(bytes.inputStream()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > maxZipEntries) {
                    throw SecurityException("Archive exceeds max allowed entries ($maxZipEntries)")
                }
                val entryName = entry.name.replace('\\', '/')
                if (entryName.startsWith("/") || entryName.contains("..")) {
                    throw SecurityException("Zip-slip attempt blocked: $entryName")
                }
                val outFile = File(targetDir, entryName).canonicalFile
                if (!outFile.toPath().startsWith(canonicalRoot)) {
                    throw SecurityException("Zip-slip canonical escape blocked: $entryName")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { out ->
                        val buf = ByteArray(8192)
                        while (true) {
                            val read = zis.read(buf)
                            if (read <= 0) break
                            totalWritten += read
                            if (totalWritten > maxZipBytes) {
                                throw SecurityException("Extracted archive exceeds max allowed size ($maxZipBytes bytes)")
                            }
                            out.write(buf, 0, read)
                        }
                    }
                    extracted.add(entryName)
                }
                zis.closeEntry()
            }
        }
        return ZipExtractResult(extractedFiles = extracted, verifiedSha256 = verifiedSha256)
    }

    private fun getText(url: String): String {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} fetching $url")
            return body
        }
    }

    private fun getOptionalText(url: String): String? {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 404) return null
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} fetching $url")
            return resp.body?.string()
        }
    }

    private fun getBytes(url: String): ByteArray {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} downloading $url")
            return resp.body?.bytes() ?: ByteArray(0)
        }
    }

    companion object {
        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        /**
         * Computes added/removed permissions and allowed domains when updating an installed plugin.
         */
        fun computePermissionDiff(
            current: PluginManifest,
            incoming: PluginManifest,
        ): PermissionEscalationDiff {
            val oldPerms = current.permissions.toSet()
            val newPerms = incoming.permissions.toSet()
            val oldDomains = current.allowedDomains.map { it.trim().lowercase() }.toSet()
            val newDomains = incoming.allowedDomains.map { it.trim().lowercase() }.toSet()
            return PermissionEscalationDiff(
                slug = incoming.slug,
                oldVersion = current.version,
                newVersion = incoming.version,
                addedPermissions = newPerms - oldPerms,
                removedPermissions = oldPerms - newPerms,
                addedDomains = newDomains - oldDomains,
                removedDomains = oldDomains - newDomains,
            )
        }

        /**
         * Normalizes `github.com/owner/repo`, `/tree/<branch>/<subPath>`, `raw.githubusercontent.com`,
         * or direct `repository.json` URLs (including local MockWebServer HTTP URLs for tests).
         */
        fun normalizeRepoUrl(rawUrl: String, defaultBranch: String = "main"): NormalizedGitHubRepo {
            val trimmed = rawUrl.trim().trimEnd('/')
            require(trimmed.isNotEmpty()) { "Repository URL must not be blank" }
            val uri = URI(trimmed)
            val host = uri.host?.lowercase() ?: throw IllegalArgumentException("Invalid repository URL: $rawUrl")
            val scheme = uri.scheme?.lowercase() ?: "https"
            val segments = uri.path.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }

            if (host == "github.com" || host == "www.github.com") {
                require(segments.size >= 2) { "GitHub URL must include owner and repo: $rawUrl" }
                val owner = segments[0]
                val repo = segments[1].removeSuffix(".git")
                val (branch, subPath) = if (segments.size >= 4 && segments[2] == "tree") {
                    segments[3] to segments.drop(4).joinToString("/")
                } else if (segments.size >= 5 && segments[2] == "blob" && segments.last() == "repository.json") {
                    segments[3] to segments.drop(4).dropLast(1).joinToString("/")
                } else {
                    defaultBranch to ""
                }
                val suffix = if (subPath.isEmpty()) "" else "/$subPath"
                val rawBase = "https://raw.githubusercontent.com/$owner/$repo/$branch$suffix"
                return NormalizedGitHubRepo(
                    owner = owner,
                    repo = repo,
                    branch = branch,
                    subPath = subPath,
                    rawBaseUrl = rawBase,
                    repositoryJsonUrl = "$rawBase/repository.json",
                    htmlUrl = "https://github.com/$owner/$repo",
                )
            }

            if (host == "raw.githubusercontent.com" && segments.size >= 3) {
                val owner = segments[0]
                val repo = segments[1]
                val branch = segments[2]
                val rest = segments.drop(3).let { if (it.lastOrNull() == "repository.json") it.dropLast(1) else it }
                val subPath = rest.joinToString("/")
                val suffix = if (subPath.isEmpty()) "" else "/$subPath"
                val rawBase = "https://raw.githubusercontent.com/$owner/$repo/$branch$suffix"
                return NormalizedGitHubRepo(
                    owner = owner,
                    repo = repo,
                    branch = branch,
                    subPath = subPath,
                    rawBaseUrl = rawBase,
                    repositoryJsonUrl = "$rawBase/repository.json",
                    htmlUrl = "https://github.com/$owner/$repo",
                )
            }

            // Generic raw or test server URL.
            val portPart = if (uri.port != -1) ":${uri.port}" else ""
            val cleanPath = if (segments.lastOrNull() == "repository.json") {
                segments.dropLast(1).joinToString("/")
            } else {
                segments.joinToString("/")
            }
            val rawBase = "$scheme://$host$portPart" + if (cleanPath.isEmpty()) "" else "/$cleanPath"
            return NormalizedGitHubRepo(
                owner = segments.firstOrNull() ?: host,
                repo = segments.getOrNull(1) ?: "plugins",
                branch = defaultBranch,
                subPath = cleanPath,
                rawBaseUrl = rawBase,
                repositoryJsonUrl = "$rawBase/repository.json",
                htmlUrl = rawBase,
            )
        }
    }
}
