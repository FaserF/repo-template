package de.faserf.common

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.ArrayDeque
import java.util.concurrent.Executors

/**
 * Unified redacted logger implementing `repo-template` `shared/logging/log-spec.json`.
 * Maintains a 250-entry ring buffer, scrubs secrets/PII, and optionally forwards batched,
 * rate-limited ERROR/CRITICAL events to the central Hub `POST /api/logs/client` endpoint.
 */
object FaserfLogger {
    enum class Level(val rank: Int, val label: String) {
        DEBUG(10, "debug"),
        INFO(20, "info"),
        WARNING(30, "warning"),
        ERROR(40, "error"),
        CRITICAL(50, "critical"),
        SILENT(100, "silent"),
    }

    private const val MAX_RING_ENTRIES = 250
    private const val MAX_MESSAGE_CHARS = 4000
    private const val MAX_BATCH_SIZE = 20
    private const val RATE_LIMIT_EVENTS = 30
    private const val RATE_LIMIT_WINDOW_MS = 60_000L

    private val ring = ArrayDeque<JSONObject>(MAX_RING_ENTRIES)
    private val pendingForward = ArrayDeque<JSONObject>(MAX_BATCH_SIZE * 2)
    private val sentTimestamps = ArrayDeque<Long>(RATE_LIMIT_EVENTS + 4)
    private val forwardExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "faserf-log-sink").apply { isDaemon = true }
    }

    @Volatile
    var minLevel: Level = Level.INFO

    @Volatile
    private var sinkHubUrl: String = ""

    @Volatile
    private var sinkToken: String = ""

    @Volatile
    private var sinkVersion: String = ""

    @Volatile
    private var sinkForwardLevel: Level = Level.ERROR

    @Volatile
    private var errorListener: ((Level, String, String, Throwable?) -> Unit)? = null

    private val secretPatterns = listOf(
        Regex("""-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----"""),
        Regex("""(?i)(password|passwd|pwd|token|api[_-]?key|apikey|access_token|refresh_token|secret|authorization|x-auth-token)\s*[:=]\s*["']?([^\s"',;}]+)["']?"""),
        Regex("""(?i)Bearer\s+[A-Za-z0-9\-._~+/]+=*"""),
        Regex("""\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{20,255}\b|\bgithub_pat_[A-Za-z0-9_]{20,255}\b"""),
        Regex("""\beyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b"""),
        Regex("""\b100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.\d{1,3}\.\d{1,3}\b"""),
        Regex("""\b[a-zA-Z0-9.-]+\.(?:tailnet\.[a-zA-Z0-9.-]+|ts\.net|local|lan|home\.arpa|internal)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b"""),
    )

    fun configureCentralSink(
        hubBaseUrl: String,
        authToken: String,
        appVersion: String = "",
        forwardLevel: Level = Level.ERROR,
    ) {
        sinkHubUrl = hubBaseUrl.trim().trimEnd('/')
        sinkToken = authToken.trim()
        sinkVersion = appVersion.trim()
        sinkForwardLevel = forwardLevel
    }

    fun setErrorListener(listener: ((Level, String, String, Throwable?) -> Unit)?) {
        errorListener = listener
    }

    fun redact(raw: String): String {
        var clean = raw.take(MAX_MESSAGE_CHARS)
        secretPatterns.forEachIndexed { idx, regex ->
            clean = regex.replace(clean) { mr ->
                if (idx == 1 && mr.groupValues.size >= 3) "${mr.groupValues[1]}=[REDACTED]" else "[REDACTED]"
            }
        }
        return clean
    }

    fun formatError(error: Throwable): String {
        val msg = error.message?.trim().orEmpty()
        val type = error::class.java.simpleName.ifBlank { error.javaClass.name }
        return if (msg.isNotEmpty()) "$type: $msg" else type
    }

    fun log(
        level: Level,
        source: String,
        message: String,
        error: Throwable? = null,
        component: String = "launcher",
        context: Map<String, String> = emptyMap(),
    ) {
        if (level.rank < minLevel.rank || minLevel == Level.SILENT) return
        val enriched = if (error != null && message.trimEnd().endsWith(":")) {
            "${message.trimEnd()} ${formatError(error)}"
        } else {
            message
        }
        val safeMsg = redact(enriched)
        val record = JSONObject().apply {
            put("ts", Instant.now().toString())
            put("level", level.label)
            put("origin", "frontend")
            put("source", source)
            put("component", component)
            put("message", safeMsg)
            if (sinkVersion.isNotBlank()) put("version", sinkVersion)
            if (error != null) {
                put("error_type", error::class.java.simpleName)
                put("stack", redact(error.stackTraceToString()))
            }
            if (context.isNotEmpty()) {
                put("context", JSONObject().apply { context.forEach { (k, v) -> put(k, redact(v)) } })
            }
        }
        synchronized(ring) {
            if (ring.size >= MAX_RING_ENTRIES) ring.removeFirst()
            ring.addLast(record)
        }
        val tag = "Faserf[$source]"
        runCatching {
            when (level) {
                Level.DEBUG -> Log.d(tag, safeMsg)
                Level.INFO -> Log.i(tag, safeMsg)
                Level.WARNING -> if (error != null) Log.w(tag, safeMsg, error) else Log.w(tag, safeMsg)
                Level.ERROR, Level.CRITICAL -> Log.e(tag, safeMsg, error)
                Level.SILENT -> Unit
            }
        }
        if (level.rank >= sinkForwardLevel.rank && sinkHubUrl.isNotBlank()) {
            enqueueCentralForward(record)
        }
        if (level.rank >= Level.ERROR.rank) {
            runCatching { errorListener?.invoke(level, source, safeMsg, error) }
        }
    }

    private fun enqueueCentralForward(record: JSONObject) {
        val batch = synchronized(pendingForward) {
            val now = System.currentTimeMillis()
            while (sentTimestamps.isNotEmpty() && now - sentTimestamps.first() > RATE_LIMIT_WINDOW_MS) {
                sentTimestamps.removeFirst()
            }
            if (sentTimestamps.size >= RATE_LIMIT_EVENTS) return
            sentTimestamps.addLast(now)
            pendingForward.addLast(record)
            buildList {
                while (pendingForward.isNotEmpty() && size < MAX_BATCH_SIZE) {
                    add(pendingForward.removeFirst())
                }
            }
        }
        if (batch.isEmpty()) return
        val base = sinkHubUrl
        val tok = sinkToken
        runCatching {
            forwardExecutor.execute { postBatch(base, tok, batch) }
        }
    }

    private fun postBatch(baseUrl: String, token: String, events: List<JSONObject>) {
        runCatching {
            val arr = JSONArray().apply { events.forEach { put(it) } }
            val payload = JSONObject().put("events", arr).toString()
            val conn = (URL("$baseUrl/api/logs/client").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4_000
                readTimeout = 4_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                if (token.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("X-Auth-Token", token)
                }
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
            runCatching { conn.responseCode }
            conn.disconnect()
        }
    }

    fun d(source: String, message: String) = log(Level.DEBUG, source, message)
    fun i(source: String, message: String) = log(Level.INFO, source, message)
    fun w(source: String, message: String, error: Throwable? = null) = log(Level.WARNING, source, message, error)
    fun e(source: String, message: String, error: Throwable? = null) = log(Level.ERROR, source, message, error)
    fun anomaly(anomalyType: String, source: String, message: String, details: Map<String, String> = emptyMap()) =
        log(Level.ERROR, source, "[$anomalyType] $message", component = "integrity", context = mapOf("anomaly_type" to anomalyType) + details)

    fun snapshotJson(limit: Int = 50, minLevelFilter: Level? = null): String {
        val arr = JSONArray()
        synchronized(ring) {
            ring.toList()
                .filter { minLevelFilter == null || levelRank(it.optString("level")) >= minLevelFilter.rank }
                .takeLast(limit.coerceIn(1, MAX_RING_ENTRIES))
                .forEach { arr.put(it) }
        }
        return arr.toString()
    }

    fun countsJson(): JSONObject {
        val counts = linkedMapOf("debug" to 0, "info" to 0, "warning" to 0, "error" to 0, "critical" to 0)
        synchronized(ring) {
            ring.forEach { rec ->
                val lvl = rec.optString("level", "info")
                counts[lvl] = (counts[lvl] ?: 0) + 1
            }
        }
        return JSONObject().apply {
            counts.forEach { (k, v) -> put(k, v) }
            put("total", counts.values.sum())
        }
    }

    fun clear() {
        synchronized(ring) { ring.clear() }
    }

    private fun levelRank(label: String): Int =
        Level.entries.firstOrNull { it.label.equals(label, ignoreCase = true) }?.rank ?: Level.INFO.rank
}
