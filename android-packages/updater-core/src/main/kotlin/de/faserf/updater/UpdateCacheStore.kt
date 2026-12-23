package de.faserf.updater

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class RepoCacheEntry(
    val etag: String = "",
    val fetchedAtSec: Long = 0L,
    val nextAllowedAtSec: Long = 0L,
    val backoffStep: Int = 0,
    val source: UpdateSource = UpdateSource.API,
    val lastError: String? = null,
    val releases: List<ReleaseInfo> = emptyList(),
)

/** Atomic JSON cache store matching update-check-spec.md schema v2. */
class UpdateCacheStore(private val cacheFile: File) {
    constructor(context: Context) : this(File(context.filesDir, "faserf_update/update-cache.json"))

    private val lock = Any()

    private fun readRoot(): JSONObject = runCatching {
        if (cacheFile.isFile) JSONObject(cacheFile.readText(Charsets.UTF_8)) else JSONObject()
    }.getOrDefault(JSONObject())

    fun get(repo: String): RepoCacheEntry = synchronized(lock) {
        val obj = readRoot().optJSONObject("repos")?.optJSONObject(repo) ?: return RepoCacheEntry()
        val relArr = obj.optJSONArray("releases") ?: JSONArray()
        val releases = buildList {
            for (i in 0 until relArr.length()) {
                val r = relArr.optJSONObject(i) ?: continue
                val assets = buildList {
                    val aa = r.optJSONArray("assets") ?: JSONArray()
                    for (j in 0 until aa.length()) {
                        val a = aa.optJSONObject(j) ?: continue
                        add(
                            ReleaseAsset(
                                name = a.optString("name"),
                                size = a.optLong("size"),
                                digest = a.optString("digest").ifEmpty { null },
                                browserDownloadUrl = a.optString("browser_download_url"),
                            ),
                        )
                    }
                }
                add(
                    ReleaseInfo(
                        tagName = r.optString("tag_name"),
                        name = r.optString("name"),
                        prerelease = r.optBoolean("prerelease"),
                        draft = r.optBoolean("draft"),
                        publishedAt = r.optString("published_at"),
                        htmlUrl = r.optString("html_url"),
                        body = r.optString("body"),
                        assets = assets,
                    ),
                )
            }
        }
        RepoCacheEntry(
            etag = obj.optString("etag"),
            fetchedAtSec = obj.optLong("fetched_at"),
            nextAllowedAtSec = obj.optLong("next_allowed_at"),
            backoffStep = obj.optInt("backoff_step"),
            source = UpdateSource.entries.firstOrNull { it.wire == obj.optString("source") } ?: UpdateSource.API,
            lastError = obj.optString("last_error").ifEmpty { null },
            releases = releases,
        )
    }

    fun set(repo: String, entry: RepoCacheEntry) = synchronized(lock) {
        val root = readRoot()
        root.put("schema_version", 2)
        val repos = root.optJSONObject("repos") ?: JSONObject().also { root.put("repos", it) }
        val relArr = JSONArray()
        entry.releases.forEach { r ->
            val aa = JSONArray()
            r.assets.forEach { a ->
                aa.put(
                    JSONObject()
                        .put("name", a.name)
                        .put("size", a.size)
                        .put("digest", a.digest ?: JSONObject.NULL)
                        .put("browser_download_url", a.browserDownloadUrl),
                )
            }
            relArr.put(
                JSONObject()
                    .put("tag_name", r.tagName)
                    .put("name", r.name)
                    .put("prerelease", r.prerelease)
                    .put("draft", r.draft)
                    .put("published_at", r.publishedAt)
                    .put("html_url", r.htmlUrl)
                    .put("body", r.body)
                    .put("assets", aa),
            )
        }
        repos.put(
            repo,
            JSONObject()
                .put("etag", entry.etag)
                .put("fetched_at", entry.fetchedAtSec)
                .put("next_allowed_at", entry.nextAllowedAtSec)
                .put("backoff_step", entry.backoffStep)
                .put("source", entry.source.wire)
                .put("last_error", entry.lastError ?: JSONObject.NULL)
                .put("releases", relArr),
        )
        cacheFile.parentFile?.mkdirs()
        val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
        tmp.writeText(root.toString(2), Charsets.UTF_8)
        tmp.renameTo(cacheFile)
    }
}
