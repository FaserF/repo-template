// SPDX-License-Identifier: MIT
package de.faserf.tvremote.debloat

import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.ecosystem.logging.FaserfLogger
import de.faserf.tvremote.devices.TvKeyValueStore
import de.faserf.tvremote.transport.AdbWirelessPairing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class CatalogDeviceEntry(
    val id: String,
    val name: String,
    val file: String,
    val sha256: String,
    val matchModels: List<String> = emptyList(),
    val matchDevices: List<String> = emptyList(),
    val matchManufacturers: List<String> = emptyList(),
    val sdk: Int? = null,
)

data class DebloatAppEntry(
    val packageName: String,
    val label: String,
    val group: String = "Bloatware",
    val recommendation: String = "safe",
    val description: String = "",
    val dependencies: List<String> = emptyList(),
    val warning: String = "",
)

data class ProtectedCatalogData(
    val packages: Map<String, String> = emptyMap(),
)

/**
 * Fetches and caches an MIT-licensed community TV debloat Schema 1 catalog:
 * `index.json`, per-model debloat lists (330+ models) with SHA-256 verification, and `protected.json`.
 * Supports a custom repo base URL override and offline cache fallback.
 */
class TvDebloatDevicesCatalog(
    private val store: TvKeyValueStore,
    private val httpClient: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 6_000, readTimeoutMs = 12_000),
    defaultBaseUrl: String = DEFAULT_BASE_URL,
) {
    var baseUrl: String = defaultBaseUrl.trimEnd('/')
        set(value) { field = value.trim().trimEnd('/').ifBlank { DEFAULT_BASE_URL } }

    suspend fun fetchIndex(forceRefresh: Boolean = false): Result<List<CatalogDeviceEntry>> = withContext(Dispatchers.IO) {
        val cached = store.getString(KEY_INDEX_CACHE, "")
        if (!forceRefresh && cached.isNotBlank()) {
            return@withContext runCatching { parseIndexJson(cached) }
        }
        val fetched = httpGet("$baseUrl/index.json")
        if (fetched.isSuccess) {
            val body = fetched.getOrThrow()
            store.putString(KEY_INDEX_CACHE, body)
            return@withContext runCatching { parseIndexJson(body) }
        }
        if (cached.isNotBlank()) {
            FaserfLogger.w(TAG, "Using cached debloat catalog index.json (offline fallback).")
            return@withContext runCatching { parseIndexJson(cached) }
        }
        val bundled = loadBundledResource("tvremote/index.json")
        if (bundled != null) {
            return@withContext runCatching { parseIndexJson(bundled) }
        }
        Result.failure(fetched.exceptionOrNull() ?: IllegalStateException("Catalog index unavailable"))
    }

    suspend fun fetchProtectedPackages(forceRefresh: Boolean = false): Result<ProtectedCatalogData> = withContext(Dispatchers.IO) {
        val cached = store.getString(KEY_PROTECTED_CACHE, "")
        if (!forceRefresh && cached.isNotBlank()) {
            return@withContext runCatching { parseProtectedJson(cached) }
        }
        val fetched = httpGet("$baseUrl/protected.json")
        if (fetched.isSuccess) {
            val body = fetched.getOrThrow()
            store.putString(KEY_PROTECTED_CACHE, body)
            return@withContext runCatching { parseProtectedJson(body) }
        }
        if (cached.isNotBlank()) {
            return@withContext runCatching { parseProtectedJson(cached) }
        }
        val bundled = loadBundledResource("tvremote/protected.json")
        if (bundled != null) {
            return@withContext runCatching { parseProtectedJson(bundled) }
        }
        Result.success(ProtectedCatalogData())
    }

    suspend fun fetchDeviceList(entry: CatalogDeviceEntry, forceRefresh: Boolean = false): Result<List<DebloatAppEntry>> =
        withContext(Dispatchers.IO) {
            val cacheKey = "$KEY_DEVICE_PREFIX${entry.id}"
            val cached = store.getString(cacheKey, "")
            if (!forceRefresh && cached.isNotBlank()) {
                return@withContext runCatching { parseDeviceListJson(cached) }
            }
            val fetched = httpGet("$baseUrl/${entry.file.trimStart('/')}")
            if (fetched.isSuccess) {
                val body = fetched.getOrThrow()
                if (entry.sha256.isNotBlank()) {
                    val actual = AdbWirelessPairing.sha256Hex(body.toByteArray(Charsets.UTF_8))
                    if (!actual.equals(entry.sha256, ignoreCase = true)) {
                        return@withContext Result.failure(SecurityException("SHA-256 mismatch for ${entry.id}"))
                    }
                }
                store.putString(cacheKey, body)
                return@withContext runCatching { parseDeviceListJson(body) }
            }
            if (cached.isNotBlank()) {
                return@withContext runCatching { parseDeviceListJson(cached) }
            }
            Result.failure(fetched.exceptionOrNull() ?: IllegalStateException("Device list unavailable: ${entry.id}"))
        }

    private fun httpGet(url: String): Result<String> = runCatching {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} for $url")
            resp.body?.string().orEmpty()
        }
    }.onFailure { err ->
        FaserfLogger.w(TAG, "Catalog fetch failed for $url: ${err.message}")
    }

    companion object {
        private const val TAG = "TvDebloatDevicesCatalog"
        const val DEFAULT_BASE_URL = "https://raw.githubusercontent.com/man15h/tellyscope-devices/main"
        private const val KEY_INDEX_CACHE = "catalog_index_json_v1"
        private const val KEY_PROTECTED_CACHE = "catalog_protected_json_v1"
        private const val KEY_DEVICE_PREFIX = "catalog_device_v1_"

        private fun loadBundledResource(path: String): String? = runCatching {
            TvDebloatDevicesCatalog::class.java.classLoader
                ?.getResourceAsStream(path)
                ?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() }
        }.getOrNull()

        fun parseIndexJson(raw: String): List<CatalogDeviceEntry> {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("devices") ?: JSONArray()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").trim()
                val file = o.optString("file").trim()
                if (id.isEmpty() || file.isEmpty()) return@mapNotNull null
                val match = o.optJSONObject("match")
                val reports = o.optJSONArray("reports")
                val reportModels = mutableListOf<String>()
                val reportDevices = mutableListOf<String>()
                val reportMfrs = mutableListOf<String>()
                if (reports != null) {
                    for (r in 0 until reports.length()) {
                        val rep = reports.optJSONObject(r) ?: continue
                        rep.optString("model").trim().ifEmpty { null }?.let(reportModels::add)
                        rep.optString("device").trim().ifEmpty { null }?.let(reportDevices::add)
                        rep.optString("product").trim().ifEmpty { null }?.let(reportDevices::add)
                        rep.optString("manufacturer").trim().ifEmpty { null }?.let(reportMfrs::add)
                        reportDevices.addAll(rep.optJSONArray("codes").toStringList())
                        reportModels.addAll(rep.optJSONArray("names").toStringList())
                    }
                }
                CatalogDeviceEntry(
                    id = id,
                    name = o.optString("name", id),
                    file = file,
                    sha256 = o.optString("sha256"),
                    matchModels = (match.optStringList("model") + reportModels).distinct(),
                    matchDevices = (match.optStringList("device") + match.optStringList("product") + reportDevices).distinct(),
                    matchManufacturers = (match.optStringList("manufacturer") + reportMfrs).distinct(),
                    sdk = if (o.has("sdk") && !o.isNull("sdk")) o.optInt("sdk") else null,
                )
            }
        }

        fun parseProtectedJson(raw: String): ProtectedCatalogData {
            val root = JSONObject(raw)
            val groups = root.optJSONArray("groups") ?: return ProtectedCatalogData()
            val out = linkedMapOf<String, String>()
            for (i in 0 until groups.length()) {
                val pkgs = groups.optJSONObject(i)?.optJSONObject("packages") ?: continue
                val keys = pkgs.keys()
                while (keys.hasNext()) {
                    val pkg = keys.next()
                    out[pkg] = pkgs.optString(pkg, "system")
                }
            }
            return ProtectedCatalogData(out)
        }

        fun parseDeviceListJson(raw: String): List<DebloatAppEntry> {
            val root = JSONObject(raw)
            val list = root.optJSONArray("packages") ?: root.optJSONArray("apps") ?: JSONArray()
            return (0 until list.length()).mapNotNull { i ->
                val o = list.optJSONObject(i) ?: return@mapNotNull null
                val pkg = o.optString("package").ifBlank { o.optString("id") }.trim()
                if (pkg.isEmpty()) return@mapNotNull null
                DebloatAppEntry(
                    packageName = pkg,
                    label = o.optString("label").ifBlank { o.optString("name", pkg.substringAfterLast(".")) },
                    group = o.optString("group", "Bloatware"),
                    recommendation = o.optString("recommendation", "safe"),
                    description = o.optString("description"),
                    dependencies = o.optJSONArray("dependencies").toStringList(),
                    warning = o.optString("warning"),
                )
            }
        }

        private fun JSONObject?.optStringList(key: String): List<String> =
            this?.optJSONArray(key).toStringList()

        private fun JSONArray?.toStringList(): List<String> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).trim().ifEmpty { null } }
    }
}
