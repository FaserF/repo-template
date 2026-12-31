// SPDX-License-Identifier: MIT
package de.faserf.plugin

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Function
import org.mozilla.javascript.NativeJSON
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.json.JsonParser
import java.util.concurrent.TimeUnit

/**
 * Uncatchable termination error thrown from Rhino's instruction observer so plugin JS
 * `try { while (true) {} } catch (e) {}` blocks cannot swallow quota or timeout limits.
 */
private class SandboxQuotaError(message: String) : Error(message)

/**
 * Execution limits specific to the Rhino JS interpreter sandbox.
 */
data class RhinoSandboxLimits(
    val maxInstructions: Long = 250_000L,
    val timeoutMs: Long = 5_000L,
    val maxStackDepth: Int = 64,
    val maxHttpRequests: Int = 8,
    val maxPayloadBytes: Int = 256 * 1024,
)

private class SandboxedContext(
    factory: ContextFactory,
    val maxInstructions: Long,
    val deadlineNanos: Long,
) : Context(factory) {
    var executedInstructions: Long = 0L
}

private class SandboxedContextFactory(
    private val limits: RhinoSandboxLimits,
) : ContextFactory() {
    override fun makeContext(): Context {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limits.timeoutMs.coerceAtLeast(1L))
        return SandboxedContext(this, limits.maxInstructions.coerceAtLeast(1L), deadline).apply {
            optimizationLevel = -1 // Interpreted mode for Android DEX & Desktop JVM compatibility
            languageVersion = Context.VERSION_ES6
            instructionObserverThreshold = INSTRUCTION_SLICE
            maximumInterpreterStackDepth = limits.maxStackDepth
            setClassShutter(DENY_ALL_CLASS_SHUTTER)
        }
    }

    override fun hasFeature(cx: Context?, featureIndex: Int): Boolean = when (featureIndex) {
        Context.FEATURE_ENABLE_JAVA_MAP_ACCESS,
        Context.FEATURE_ENHANCED_JAVA_ACCESS,
        Context.FEATURE_DYNAMIC_SCOPE,
        -> false
        else -> super.hasFeature(cx, featureIndex)
    }

    override fun observeInstructionCount(cx: Context?, instructionCount: Int) {
        val sc = cx as? SandboxedContext ?: return
        sc.executedInstructions += instructionCount
        if (sc.executedInstructions > sc.maxInstructions) {
            throw SandboxQuotaError("Plugin exceeded instruction quota (${sc.maxInstructions})")
        }
        if (System.nanoTime() > sc.deadlineNanos) {
            throw SandboxQuotaError("Plugin exceeded wall-clock timeout (${limits.timeoutMs} ms)")
        }
    }

    companion object {
        private const val INSTRUCTION_SLICE = 1_000

        private val DENIED_PREFIXES = listOf("java.", "javax.", "kotlin.", "android.", "sun.")

        /**
         * Strict ClassShutter denying all Java/Kotlin/Android/JDK classes.
         */
        val DENY_ALL_CLASS_SHUTTER = ClassShutter { className ->
            if (DENIED_PREFIXES.any { className.startsWith(it) }) return@ClassShutter false
            false
        }
    }
}

/**
 * Isolated Mozilla Rhino ES6 interpreter sandbox for SmartHome Launcher JS plugins.
 * Runs exclusively in interpreted mode (`optimizationLevel = -1`), blocks all JVM/Android
 * class access, enforces instruction-count and wall-clock limits, and exposes only
 * allowlisted `http.fetch` and per-slug `storage.get/set`.
 */
class RhinoPluginSandbox(
    private val httpClient: PluginHttpClient = OkHttpPluginHttpClient(),
    private val limits: RhinoSandboxLimits = RhinoSandboxLimits(),
    private val privateNetworkApprovedProvider: (String) -> Boolean = { false },
) {
    /** Invokes `homeShelves(ctx)` in the sandboxed JS plugin. */
    fun homeShelves(
        manifest: PluginManifest,
        source: String,
        storage: PluginScopedStorage,
        context: JSONObject = JSONObject(),
    ): Result<JSONObject> = invokeFunction(manifest, source, "homeShelves", listOf(context), storage)

    /** Invokes `search(query, ctx)` in the sandboxed JS plugin. */
    fun search(
        manifest: PluginManifest,
        source: String,
        query: String,
        storage: PluginScopedStorage,
        context: JSONObject = JSONObject(),
    ): Result<JSONObject> = invokeFunction(manifest, source, "search", listOf(query, context), storage)

    /** Invokes `executeAction(actionId, params, ctx)` in the sandboxed JS plugin. */
    fun executeAction(
        manifest: PluginManifest,
        source: String,
        actionId: String,
        params: JSONObject = JSONObject(),
        storage: PluginScopedStorage,
        context: JSONObject = JSONObject(),
    ): Result<JSONObject> =
        invokeFunction(manifest, source, "executeAction", listOf(actionId, params, context), storage)

    /** Invokes `healthCheck(ctx)` in the sandboxed JS plugin. */
    fun healthCheck(
        manifest: PluginManifest,
        source: String,
        storage: PluginScopedStorage,
        context: JSONObject = JSONObject(),
    ): Result<JSONObject> = invokeFunction(manifest, source, "healthCheck", listOf(context), storage)

    /**
     * Evaluates [source] and invokes [functionName] with [args] inside a fresh Rhino context.
     * Supports fallback hook aliases (e.g. `onHomeShelves` if `homeShelves` is absent).
     */
    fun invokeFunction(
        manifest: PluginManifest,
        source: String,
        functionName: String,
        args: List<Any?> = emptyList(),
        storage: PluginScopedStorage = InMemoryPluginScopedStorage(),
        fallbackNames: List<String> = emptyList(),
    ): Result<JSONObject> = runCatching {
        if (source.toByteArray(Charsets.UTF_8).size > limits.maxPayloadBytes) {
            throw PluginSecurityException("Plugin source exceeds max payload size (${limits.maxPayloadBytes} bytes)")
        }
        val factory = SandboxedContextFactory(limits)
        val rawResult = try {
            factory.call { cx ->
                val scope: ScriptableObject = cx.initSafeStandardObjects()
                installHostGlobals(cx, scope, manifest, storage)
                cx.evaluateString(scope, source, "${manifest.slug}.js", 1, null)

                val candidateNames = listOf(functionName) + fallbackNames
                val fn = candidateNames.firstNotNullOfOrNull { name ->
                    scope.get(name, scope) as? Function
                } ?: return@call null

                val jsArgs = args.map { arg -> toJsArg(cx, scope, arg) }.toTypedArray()
                fn.call(cx, scope, scope, jsArgs)
            }
        } catch (err: SandboxQuotaError) {
            throw PluginSecurityException(err.message ?: "Plugin execution quota exceeded")
        }
        wrapResult(rawResult)
    }

    private fun installHostGlobals(
        cx: Context,
        scope: ScriptableObject,
        manifest: PluginManifest,
        storage: PluginScopedStorage,
    ) {
        // Explicitly remove legacy Rhino Java-access globals if present
        listOf("Packages", "java", "javax", "org", "com", "edu", "net", "JavaImporter", "JavaAdapter", "getClass")
            .forEach { ScriptableObject.deleteProperty(scope, it) }

        val httpCount = intArrayOf(0)
        val httpObj = cx.newObject(scope) as ScriptableObject
        httpObj.put("fetch", httpObj, object : BaseFunction() {
            override fun call(
                callCx: Context,
                callScope: Scriptable,
                thisObj: Scriptable,
                fnArgs: Array<out Any?>,
            ): Any {
                if (fnArgs.isEmpty() || fnArgs[0] == null || fnArgs[0] === Undefined.instance) {
                    throw PluginSecurityException("http.fetch requires a URL argument")
                }
                val url = Context.toString(fnArgs[0])
                if (!SandboxedPluginRuntime.isDomainAllowed(url, manifest.allowedDomains)) {
                    throw PluginSecurityException("Domain not allowlisted for plugin '${manifest.slug}': $url")
                }
                httpCount[0]++
                if (httpCount[0] > limits.maxHttpRequests) {
                    throw PluginSecurityException("Exceeded max HTTP requests (${limits.maxHttpRequests})")
                }
                val opts = parseFetchOptions(callCx, callScope, fnArgs.getOrNull(1))
                val allowPrivate = manifest.allowsPrivateNetworkAccess(privateNetworkApprovedProvider(manifest.slug))
                val resp = runBlocking {
                    httpClient.fetch(
                        url = url,
                        method = opts.method,
                        headers = opts.headers,
                        body = opts.body,
                        timeoutMs = limits.timeoutMs,
                        allowPrivateNetwork = allowPrivate,
                    )
                }
                if (resp.body.toByteArray(Charsets.UTF_8).size > limits.maxPayloadBytes) {
                    throw PluginSecurityException("HTTP response exceeds max payload cap (${limits.maxPayloadBytes} bytes)")
                }
                val respObj = callCx.newObject(callScope) as ScriptableObject
                respObj.put("status", respObj, resp.statusCode)
                respObj.put("statusCode", respObj, resp.statusCode)
                respObj.put("ok", respObj, resp.statusCode in 200..299)
                respObj.put("body", respObj, resp.body)
                return respObj
            }
        })
        ScriptableObject.putConstProperty(scope, "http", httpObj)

        val storageObj = cx.newObject(scope) as ScriptableObject
        storageObj.put("get", storageObj, object : BaseFunction() {
            override fun call(
                callCx: Context,
                callScope: Scriptable,
                thisObj: Scriptable,
                fnArgs: Array<out Any?>,
            ): Any? {
                val key = fnArgs.getOrNull(0)?.let { Context.toString(it) } ?: return null
                return storage.get(key)
            }
        })
        storageObj.put("set", storageObj, object : BaseFunction() {
            override fun call(
                callCx: Context,
                callScope: Scriptable,
                thisObj: Scriptable,
                fnArgs: Array<out Any?>,
            ): Any {
                val key = fnArgs.getOrNull(0)?.let { Context.toString(it) }
                    ?: throw PluginSecurityException("storage.set requires a key")
                val value = fnArgs.getOrNull(1)?.let { Context.toString(it) } ?: ""
                storage.put(key, value)
                return Undefined.instance
            }
        })
        storageObj.put("remove", storageObj, object : BaseFunction() {
            override fun call(
                callCx: Context,
                callScope: Scriptable,
                thisObj: Scriptable,
                fnArgs: Array<out Any?>,
            ): Any {
                val key = fnArgs.getOrNull(0)?.let { Context.toString(it) } ?: return Undefined.instance
                storage.remove(key)
                return Undefined.instance
            }
        })
        ScriptableObject.putConstProperty(scope, "storage", storageObj)

        val optsHelper = cx.evaluateString(
            scope,
            """
            (function() {
              function hasValue(obj, key) {
                return obj !== undefined && obj !== null &&
                  obj[key] !== undefined && obj[key] !== null &&
                  String(obj[key]).trim() !== '';
              }
              return {
                all: function(ctx) {
                  return (ctx && ctx.options && typeof ctx.options === 'object') ? ctx.options : {};
                },
                get: function(ctx, key, fallback) {
                  var o = (ctx && ctx.options) ? ctx.options : {};
                  if (hasValue(o, key)) return o[key];
                  return fallback;
                },
                bool: function(ctx, key, fallback) {
                  var v = this.get(ctx, key, undefined);
                  if (typeof v === 'boolean') return v;
                  if (typeof v === 'number') return v !== 0;
                  if (typeof v === 'string') {
                    var s = v.trim().toLowerCase();
                    if (s === 'true' || s === '1' || s === 'yes' || s === 'on') return true;
                    if (s === 'false' || s === '0' || s === 'no' || s === 'off') return false;
                  }
                  return fallback === true;
                },
                num: function(ctx, key, fallback, min, max) {
                  var v = this.get(ctx, key, undefined);
                  var n = (typeof v === 'number') ? v : (v !== undefined ? Number(String(v).trim()) : NaN);
                  if (isNaN(n)) n = fallback;
                  if (typeof min === 'number' && n < min) n = min;
                  if (typeof max === 'number' && n > max) n = max;
                  return n;
                },
                str: function(ctx, key, fallback) {
                  var v = this.get(ctx, key, undefined);
                  if (v === undefined || v === null) return fallback || '';
                  var s = String(v).trim();
                  return s.length > 0 ? s : (fallback || '');
                },
                url: function(ctx, key, fallback) {
                  var s = this.str(ctx, key, fallback || '').replace(/\/+$/, '');
                  return /^https?:\/\//i.test(s) ? s : (fallback || '');
                },
                list: function(ctx, key, fallback) {
                  var v = this.get(ctx, key, undefined);
                  if (Array.isArray(v)) return v.map(function(x) { return String(x).trim(); }).filter(Boolean);
                  if (typeof v === 'string') return v.split(',').map(function(x) { return x.trim(); }).filter(Boolean);
                  return Array.isArray(fallback) ? fallback : [];
                }
              };
            })()
            """.trimIndent(),
            "plugin_options_runtime.js",
            1,
            null,
        )
        ScriptableObject.putConstProperty(scope, "options", optsHelper)
    }

    private data class FetchOptions(
        val method: String = "GET",
        val headers: Map<String, String> = emptyMap(),
        val body: String? = null,
    )

    private fun parseFetchOptions(cx: Context, scope: Scriptable, raw: Any?): FetchOptions {
        if (raw == null || raw === Undefined.instance) return FetchOptions()
        val jsonStr = when (raw) {
            is String -> raw
            is Scriptable -> NativeJSON.stringify(cx, scope, raw, null, null)?.toString().orEmpty()
            else -> return FetchOptions()
        }.trim()
        if (jsonStr.isEmpty() || !jsonStr.startsWith("{")) return FetchOptions()
        val obj = JSONObject(jsonStr)
        val headers = buildMap {
            obj.optJSONObject("headers")?.let { h ->
                for (k in h.keys()) put(k, h.optString(k))
            }
        }
        return FetchOptions(
            method = obj.optString("method", "GET").ifBlank { "GET" },
            headers = headers,
            body = if (obj.has("body") && !obj.isNull("body")) obj.optString("body") else null,
        )
    }

    private fun toJsArg(cx: Context, scope: Scriptable, value: Any?): Any? = when (value) {
        null -> null
        is JSONObject -> JsonParser(cx, scope).parseValue(value.toString())
        is JSONArray -> JsonParser(cx, scope).parseValue(value.toString())
        else -> value
    }

    private fun wrapResult(raw: Any?): JSONObject {
        if (raw == null || raw === Undefined.instance) return JSONObject()
        return when (raw) {
            is Scriptable -> {
                val factory = SandboxedContextFactory(limits)
                val jsonText = factory.call { cx ->
                    val scope = cx.initSafeStandardObjects()
                    NativeJSON.stringify(cx, scope, raw, null, null)?.toString()
                }
                when {
                    jsonText == null || jsonText == "undefined" -> JSONObject()
                    jsonText.trim().startsWith("{") -> JSONObject(jsonText)
                    jsonText.trim().startsWith("[") -> JSONObject().put("items", JSONArray(jsonText))
                    else -> JSONObject().put("value", raw.toString())
                }
            }
            is String -> {
                val trimmed = raw.trim()
                when {
                    trimmed.startsWith("{") -> JSONObject(trimmed)
                    trimmed.startsWith("[") -> JSONObject().put("items", JSONArray(trimmed))
                    else -> JSONObject().put("value", raw)
                }
            }
            else -> JSONObject().put("value", raw)
        }
    }
}
