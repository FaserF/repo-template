package de.faserf.ecosystem.logging

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.ArrayDeque

/**
 * Unified 4-layer redacted JSON logger (250-entry ring buffer).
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
    private val ring = ArrayDeque<JSONObject>(MAX_RING_ENTRIES)
    @Volatile var minLevel: Level = Level.INFO

    private val secretPatterns = listOf(
        Regex("""Bearer\s+[A-Za-z0-9\-._~+/]+=*"""),
        Regex("""(?i)(password|passwd|token|api[_-]?key|secret|authorization|cookie)\s*[:=]\s*["']?([^\s"',}]+)["']?"""),
    )

    fun redact(raw: String): String {
        var clean = raw.take(MAX_MESSAGE_CHARS)
        secretPatterns.forEach { regex ->
            clean = regex.replace(clean) { mr ->
                if (mr.groupValues.size >= 3) "${mr.groupValues[1]}=[REDACTED]" else "[REDACTED]"
            }
        }
        return clean
    }

    fun formatError(error: Throwable): String {
        val msg = error.message?.trim().orEmpty()
        val type = error::class.java.simpleName.ifBlank { error.javaClass.name }
        return if (msg.isNotEmpty()) "$type: $msg" else type
    }

    fun log(level: Level, source: String, message: String, error: Throwable? = null, component: String = "launcher") {
        if (level.rank < minLevel.rank || minLevel == Level.SILENT) return
        val enriched = if (error != null && message.trimEnd().endsWith(":")) {
            "${message.trimEnd()} ${formatError(error)}"
        } else {
            message
        }
        val safeMsg = redact(enriched)
        val record = JSONObject()
            .put("ts", Instant.now().toString())
            .put("level", level.label)
            .put("source", source)
            .put("component", component)
            .put("message", safeMsg)
        if (error != null) record.put("error_type", error::class.java.simpleName)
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
    }

    fun d(source: String, message: String) = log(Level.DEBUG, source, message)
    fun i(source: String, message: String) = log(Level.INFO, source, message)
    fun w(source: String, message: String, error: Throwable? = null) = log(Level.WARNING, source, message, error)
    fun e(source: String, message: String, error: Throwable? = null) = log(Level.ERROR, source, message, error)

    fun snapshotJson(limit: Int = 50): String {
        val arr = JSONArray()
        synchronized(ring) { ring.toList().takeLast(limit.coerceIn(1, MAX_RING_ENTRIES)).forEach(arr::put) }
        return arr.toString()
    }

    fun clear() { synchronized(ring) { ring.clear() } }
}
