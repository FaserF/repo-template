// SPDX-License-Identifier: MIT
package de.faserf.plugin

import de.faserf.network.FaserfHttpPool

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Supported lifecycle hooks for sandboxed third-party and AI-generated plugins.
 */
enum class PluginHook(val wireName: String) {
    ON_HOME_SHELVES("onHomeShelves"),
    ON_SEARCH("onSearch"),
    ON_ACTION("onAction"),
    ON_SETTINGS_CHANGED("onSettingsChanged"),
    ON_VIRTUAL_APP_PAGE("onVirtualAppPage"),
    ON_MEDIA_BROWSE("onMediaBrowse"),
    ON_MEDIA_RESOLVE_STREAM("onMediaResolveStream"),
    ON_AUDIO_SEARCH("onAudioSearch"),
    ON_AUDIO_RESOLVE_STREAM("onAudioResolveStream"),
    ON_SMARTHOME_ENTITIES("onSmartHomeEntities"),
    ON_SMARTHOME_CALL("onSmartHomeCall"),
    ON_CONNECTOR_CARDS("onConnectorCards"),
    ON_NOTIFICATION_TRIAGE("onNotificationTriage"),
    ON_ASSISTANT_JOB("onAssistantJob"),
    ON_REFLEX_FEEDBACK("onReflexFeedback"),
    ON_NOTIFICATION_SOURCE_POLL("onNotificationSourcePoll"),
    ON_NOTIFICATION_SOURCE_ACT("onNotificationSourceAct"),
    ON_NOTIFICATION_SOURCE_DISMISS("onNotificationSourceDismiss"),
    ON_UPDATE_CHECK("onUpdateCheck"),
    ON_UPDATE_INSTALL("onUpdateInstall"),
    ON_UPDATE_SKIP("onUpdateSkip"),
    ON_UPDATE_CLEAR_SKIP("onUpdateClearSkip"),
    ON_UPDATE_CANCEL("onUpdateCancel"),
    ON_UPDATE_RELEASE_NOTES("onUpdateReleaseNotes"),
    ON_INLINE_PREVIEW_RESOLVE("resolvePreview"),
}

/**
 * Security policy violation raised when a plugin attempts forbidden code or network actions.
 */
class PluginSecurityException(message: String) : SecurityException(message)

/**
 * Resource guardrails applied to every sandboxed plugin hook invocation.
 */
data class PluginExecutionLimits(
    val timeoutMs: Long = 2_000L,
    val maxPayloadBytes: Int = 256 * 1024,
    val maxStorageEntries: Int = 200,
    val maxHttpRequests: Int = 8,
)

/**
 * HTTP response returned to sandboxed plugin hooks via domain-allowlisted `http.fetch`.
 */
data class PluginHttpResponse(
    val statusCode: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Injectable HTTP transport used by [SandboxedPluginRuntime] for allowlisted `fetch` calls.
 */
interface PluginHttpClient {
    suspend fun fetch(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        timeoutMs: Long = 2_000L,
        allowPrivateNetwork: Boolean = false,
    ): PluginHttpResponse
}

/**
 * Default OkHttp-backed [PluginHttpClient] enforcing redirect blocking, SSRF address validation,
 * and bounded streaming response payload size.
 */
class OkHttpPluginHttpClient(
    private val baseClient: OkHttpClient = FaserfHttpPool.baseClient,
    private val maxPayloadBytes: Int = 256 * 1024,
) : PluginHttpClient {
    override suspend fun fetch(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
        timeoutMs: Long,
        allowPrivateNetwork: Boolean,
    ): PluginHttpResponse = withContext(Dispatchers.IO) {
        PluginHttpSecurity.assertResolvedHostSafe(url, allowPrivateNetwork = allowPrivateNetwork)
        val client = baseClient.newBuilder()
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        val reqBuilder = Request.Builder().url(url)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        when (method.uppercase()) {
            "GET" -> reqBuilder.get()
            "POST" -> reqBuilder.post((body ?: "").toRequestBody("application/json; charset=utf-8".toMediaType()))
            "DELETE" -> reqBuilder.delete()
            else -> throw PluginSecurityException("Unsupported HTTP method '$method'")
        }
        client.newCall(reqBuilder.build()).execute().use { resp ->
            val rawBytes = PluginHttpSecurity.readBoundedBytes(resp.body?.byteStream(), maxPayloadBytes)
            PluginHttpResponse(
                statusCode = resp.code,
                body = String(rawBytes, Charsets.UTF_8),
                headers = resp.headers.toMultimap().mapValues { it.value.joinToString(", ") },
            )
        }
    }
}

/**
 * Per-slug sandboxed key/value storage exposed to plugin hooks.
 */
interface PluginScopedStorage {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
    fun keys(): Set<String>
}

/**
 * In-memory [PluginScopedStorage] enforcing entry count and payload size caps.
 */
class InMemoryPluginScopedStorage(
    private val limits: PluginExecutionLimits = PluginExecutionLimits(),
) : PluginScopedStorage {
    private val data = ConcurrentHashMap<String, String>()

    override fun get(key: String): String? = data[key]

    override fun put(key: String, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8).size
        if (bytes > limits.maxPayloadBytes) {
            throw PluginSecurityException("Storage value for '$key' exceeds max payload cap")
        }
        if (!data.containsKey(key) && data.size >= limits.maxStorageEntries) {
            throw PluginSecurityException("Storage exceeds max entry limit (${limits.maxStorageEntries})")
        }
        data[key] = value
    }

    override fun remove(key: String) {
        data.remove(key)
    }

    override fun keys(): Set<String> = data.keys.toSet()
}

/**
 * Cross-platform sandboxed plugin hook evaluator (zero Nashorn/eval/reflection, identical
 * semantics on Android ART and JVM 17-21). Supports static security scanning, domain-allowlisted
 * `http.fetch`, scoped per-slug storage, and declarative hook descriptor execution.
 */
class SandboxedPluginRuntime(
    private val httpClient: PluginHttpClient = OkHttpPluginHttpClient(),
    private val limits: PluginExecutionLimits = PluginExecutionLimits(),
    private val privateNetworkApprovedProvider: (String) -> Boolean = { false },
) {
    private val storages = ConcurrentHashMap<String, PluginScopedStorage>()
    private val rhinoSandbox = RhinoPluginSandbox(
        httpClient = httpClient,
        limits = RhinoSandboxLimits(
            timeoutMs = limits.timeoutMs.coerceAtLeast(5_000L),
            maxHttpRequests = limits.maxHttpRequests,
            maxPayloadBytes = limits.maxPayloadBytes,
        ),
        privateNetworkApprovedProvider = privateNetworkApprovedProvider,
    )

    fun storageFor(slug: String): PluginScopedStorage =
        storages.getOrPut(slug) { InMemoryPluginScopedStorage(limits) }

    /**
     * Performs a domain-allowlisted HTTP fetch on behalf of [manifest].
     */
    suspend fun fetchAllowed(
        manifest: PluginManifest,
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
    ): PluginHttpResponse {
        if (!isDomainAllowed(url, manifest.allowedDomains)) {
            throw PluginSecurityException("Domain not allowlisted for plugin '${manifest.slug}': $url")
        }
        if (body != null && body.toByteArray(Charsets.UTF_8).size > limits.maxPayloadBytes) {
            throw PluginSecurityException("Request payload exceeds limit (${limits.maxPayloadBytes} bytes)")
        }
        val allowPrivate = manifest.allowsPrivateNetworkAccess(privateNetworkApprovedProvider(manifest.slug))
        return withTimeout(limits.timeoutMs) {
            httpClient.fetch(url, method, headers, body, limits.timeoutMs, allowPrivateNetwork = allowPrivate)
        }
    }

    /**
     * Validates plugin source statically and executes a declarative hook payload under
     * timeout, payload, storage, and domain-allowlist guardrails.
     */
    suspend fun executeHook(
        manifest: PluginManifest,
        pluginSource: String,
        hook: PluginHook,
        context: JSONObject = JSONObject(),
    ): Result<JSONObject> = runCatching {
        validateSource(pluginSource)
        if (pluginSource.toByteArray(Charsets.UTF_8).size > limits.maxPayloadBytes) {
            throw PluginSecurityException("Plugin source exceeds max payload size (${limits.maxPayloadBytes} bytes)")
        }
        withTimeout(limits.timeoutMs) {
            val trimmedSource = pluginSource.trim()
            val storage = storageFor(manifest.slug)
            if (!trimmedSource.startsWith("{") && !JSON_HOOK_BLOCK.containsMatchIn(pluginSource)) {
                return@withTimeout executeRhinoHook(manifest, pluginSource, hook, context, storage)
            }
            val hooksObj = extractHooksObject(pluginSource)
            val hookSpec = hooksObj.opt(hook.wireName) ?: return@withTimeout JSONObject()
            var httpCount = 0

            val resultObj = when (hookSpec) {
                is JSONObject -> JSONObject(hookSpec.toString())
                else -> JSONObject().put("value", hookSpec)
            }

            resultObj.optJSONObject("storage_set")?.let { writes ->
                for (k in writes.keys()) storage.put(k, writes.optString(k))
            }

            val fetchSpec = resultObj.optJSONObject("fetch")
            if (fetchSpec != null) {
                httpCount++
                if (httpCount > limits.maxHttpRequests) {
                    throw PluginSecurityException("Hook exceeded max HTTP requests (${limits.maxHttpRequests})")
                }
                val url = fetchSpec.optString("url", "")
                val method = fetchSpec.optString("method", "GET")
                val resp = fetchAllowed(manifest, url, method)
                resultObj.put("fetch_status", resp.statusCode)
                resultObj.put("fetch_body", resp.body)
            }

            if (context.length() > 0 && !resultObj.has("context_echo")) {
                resultObj.put("hook", hook.wireName)
            }
            resultObj
        }
    }

    private fun executeRhinoHook(
        manifest: PluginManifest,
        source: String,
        hook: PluginHook,
        context: JSONObject,
        storage: PluginScopedStorage,
    ): JSONObject {
        val result = when (hook) {
            PluginHook.ON_HOME_SHELVES -> rhinoSandbox.invokeFunction(
                manifest, source, "homeShelves", listOf(context), storage, listOf("onHomeShelves"),
            )
            PluginHook.ON_SEARCH -> rhinoSandbox.invokeFunction(
                manifest, source, "search", listOf(context.optString("query", ""), context), storage, listOf("onSearch"),
            )
            PluginHook.ON_ACTION -> rhinoSandbox.invokeFunction(
                manifest,
                source,
                "executeAction",
                listOf(context.optString("actionId", ""), context.optJSONObject("params") ?: JSONObject(), context),
                storage,
                listOf("onAction"),
            )
            PluginHook.ON_SETTINGS_CHANGED -> rhinoSandbox.invokeFunction(
                manifest, source, "onSettingsChanged", listOf(context), storage, listOf("healthCheck"),
            )
            PluginHook.ON_VIRTUAL_APP_PAGE -> rhinoSandbox.invokeFunction(
                manifest,
                source,
                "virtualAppPage",
                listOf(context.optString("route", ""), context.optJSONObject("params") ?: JSONObject(), context),
                storage,
                listOf("onVirtualAppPage"),
            )
            PluginHook.ON_MEDIA_BROWSE -> rhinoSandbox.invokeFunction(
                manifest,
                source,
                "mediaBrowse",
                listOf(context.optString("libraryId", ""), context.optInt("page", 0), context),
                storage,
                listOf("onMediaBrowse"),
            )
            PluginHook.ON_MEDIA_RESOLVE_STREAM -> rhinoSandbox.invokeFunction(
                manifest,
                source,
                "resolveStream",
                listOf(context.optString("itemId", ""), context),
                storage,
                listOf("onMediaResolveStream"),
            )
            PluginHook.ON_AUDIO_SEARCH -> rhinoSandbox.invokeFunction(
                manifest,
                source,
                "searchTracks",
                listOf(context.optString("query", ""), context),
                storage,
                listOf("onAudioSearch"),
            )
            PluginHook.ON_AUDIO_RESOLVE_STREAM -> rhinoSandbox.invokeFunction(
                manifest,
                source,
                "resolveAudioStream",
                listOf(context.optString("trackId", ""), context),
                storage,
                listOf("onAudioResolveStream"),
            )
            PluginHook.ON_SMARTHOME_ENTITIES -> rhinoSandbox.invokeFunction(
                manifest,
                source,
                "listEntities",
                listOf(context.optString("domainFilter", ""), context),
                storage,
                listOf("onSmartHomeEntities"),
            )
            PluginHook.ON_SMARTHOME_CALL -> rhinoSandbox.invokeFunction(
                manifest,
                source,
                "callService",
                listOf(
                    context.optString("domain", ""),
                    context.optString("service", ""),
                    context.optString("entityId", ""),
                    context.optJSONObject("data") ?: JSONObject(),
                    context,
                ),
                storage,
                listOf("onSmartHomeCall"),
            )
            PluginHook.ON_CONNECTOR_CARDS -> rhinoSandbox.invokeFunction(
                manifest,
                source,
                "summaryCards",
                listOf(context),
                storage,
                listOf("onConnectorCards"),
            )
            PluginHook.ON_NOTIFICATION_TRIAGE -> rhinoSandbox.invokeFunction(
                manifest, source, "onNotificationTriage", listOf(context), storage, listOf("triageNotification"),
            )
            PluginHook.ON_ASSISTANT_JOB -> rhinoSandbox.invokeFunction(
                manifest, source, "onAssistantJob", listOf(context.optJSONObject("job") ?: context, context), storage, listOf("runAssistantJob"),
            )
            PluginHook.ON_REFLEX_FEEDBACK -> rhinoSandbox.invokeFunction(
                manifest, source, "onReflexFeedback", listOf(context.optJSONObject("feedback") ?: context, context), storage, listOf("reflexFeedback"),
            )
            PluginHook.ON_NOTIFICATION_SOURCE_POLL -> rhinoSandbox.invokeFunction(
                manifest, source, "onNotificationSourcePoll", listOf(context), storage, listOf("pollNotifications"),
            )
            PluginHook.ON_NOTIFICATION_SOURCE_ACT -> rhinoSandbox.invokeFunction(
                manifest, source, "onNotificationSourceAct", listOf(context.optJSONObject("action") ?: context, context), storage, listOf("executeRemoteAction"),
            )
            PluginHook.ON_NOTIFICATION_SOURCE_DISMISS -> rhinoSandbox.invokeFunction(
                manifest, source, "onNotificationSourceDismiss", listOf(context.optJSONObject("item") ?: context, context), storage, listOf("dismissRemote"),
            )
            PluginHook.ON_UPDATE_CHECK -> rhinoSandbox.invokeFunction(
                manifest, source, "onUpdateCheck", listOf(context), storage, listOf("checkUpdates"),
            )
            PluginHook.ON_UPDATE_INSTALL -> rhinoSandbox.invokeFunction(
                manifest, source, "onUpdateInstall", listOf(context), storage, listOf("installUpdate"),
            )
            PluginHook.ON_UPDATE_SKIP -> rhinoSandbox.invokeFunction(
                manifest, source, "onUpdateSkip", listOf(context), storage, listOf("skipUpdate"),
            )
            PluginHook.ON_UPDATE_CLEAR_SKIP -> rhinoSandbox.invokeFunction(
                manifest, source, "onUpdateClearSkip", listOf(context), storage, listOf("clearSkip"),
            )
            PluginHook.ON_UPDATE_CANCEL -> rhinoSandbox.invokeFunction(
                manifest, source, "onUpdateCancel", listOf(context), storage, listOf("cancelUpdate"),
            )
            PluginHook.ON_UPDATE_RELEASE_NOTES -> rhinoSandbox.invokeFunction(
                manifest, source, "onUpdateReleaseNotes", listOf(context), storage, listOf("fetchReleaseNotes"),
            )
            PluginHook.ON_INLINE_PREVIEW_RESOLVE -> rhinoSandbox.invokeFunction(
                manifest, source, "resolvePreview", listOf(context), storage, listOf("onInlinePreviewResolve"),
            )
        }
        return result.getOrThrow()
    }

    companion object {
        private val FORBIDDEN_PATTERNS: List<Pair<Regex, String>> = listOf(
            Regex("""\beval\s*\(""") to "eval() is forbidden in sandboxed plugins",
            Regex("""\bnew\s+Function\b""") to "new Function() is forbidden in sandboxed plugins",
            Regex("""\bFunction\s*\(""") to "Function() constructor is forbidden in sandboxed plugins",
            Regex("""\bRuntime\.getRuntime\b""") to "Process execution is forbidden",
            Regex("""\bProcessBuilder\b""") to "ProcessBuilder is forbidden",
            Regex("""\bjava\.lang\.reflect\b""") to "Reflection is forbidden",
            Regex("""\bClass\.forName\b""") to "Class.forName reflection is forbidden",
            Regex("""\bchild_process\b""") to "child_process is forbidden",
            Regex("""\brequire\s*\(""") to "require() module loading is forbidden",
            Regex("""\b__proto__\b""") to "Prototype mutation (__proto__) is forbidden",
            Regex("""constructor\s*\.\s*constructor""") to "constructor.constructor escape is forbidden",
            Regex("""\bimportScripts\s*\(""") to "importScripts() is forbidden",
            Regex("""\bprocess\.env\b""") to "process.env access is forbidden",
        )

        private val JSON_HOOK_BLOCK = Regex("""/\*\s*HOOKS_JSON\s*\*/\s*(\{[\s\S]*\})""")

        /**
         * Rejects dangerous constructs (`eval`, `Function`, reflection, process execution, prototype pollution).
         */
        fun validateSource(source: String) {
            for ((pattern, reason) in FORBIDDEN_PATTERNS) {
                if (pattern.containsMatchIn(source)) {
                    throw PluginSecurityException(reason)
                }
            }
        }

        /**
         * Checks whether [rawUrl] uses http/https without userinfo and matches [allowedDomains].
         * Supports exact host matches and `*.example.com` subdomain wildcards.
         */
        fun isDomainAllowed(rawUrl: String, allowedDomains: List<String>): Boolean {
            if (allowedDomains.isEmpty()) return false
            val uri = try {
                URI(rawUrl.trim())
            } catch (_: IllegalArgumentException) {
                return false
            }
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            if (!uri.userInfo.isNullOrEmpty()) return false
            val host = uri.host?.lowercase() ?: return false
            if (isBlockedMetadataHost(host)) return false
            return allowedDomains.any { rawRule ->
                val rule = rawRule.trim().lowercase()
                when {
                    rule.isEmpty() -> false
                    rule.startsWith("*.") -> {
                        val suffix = rule.removePrefix("*.")
                        host == suffix || host.endsWith(".$suffix")
                    }
                    else -> host == rule
                }
            }
        }

        private fun isBlockedMetadataHost(host: String): Boolean =
            PluginHttpSecurity.isBlockedHost(host)

        private fun extractHooksObject(source: String): JSONObject {
            val trimmed = source.trim()
            if (trimmed.startsWith("{")) {
                return try {
                    JSONObject(trimmed)
                } catch (_: JSONException) {
                    JSONObject()
                }
            }
            val match = JSON_HOOK_BLOCK.find(source)
            if (match != null) {
                return try {
                    JSONObject(match.groupValues[1])
                } catch (_: JSONException) {
                    JSONObject()
                }
            }
            return JSONObject()
        }
    }
}
