package de.faserf.mediacore.extensions

import com.dokar.quickjs.QuickJs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.Closeable
import java.security.MessageDigest

interface JsSandboxEngine : Closeable {
    fun evaluateJson(script: String, fileName: String): String
}

private class DokarQuickJsAdapter(timeoutMs: Long) : JsSandboxEngine {
    private val quickJs: QuickJs = QuickJs.create(Dispatchers.IO).apply {
        evaluationTimeoutMillis = timeoutMs
    }
    override fun evaluateJson(script: String, fileName: String): String =
        runBlocking { quickJs.evaluate<Any?>(script, fileName) }?.toString().orEmpty()
    override fun close() {
        runCatching { quickJs.close() }
    }
}

data class ExtensionModuleSpec(
    val id: String,
    val version: String,
    val script: String,
    val expectedSha256: String? = null,
)

/**
 * Bounded LRU pool (`12 modules × 2 engines`), `15_000ms` execution timeout,
 * and `512KB` per-extension KV storage guard for autonomous on-device QuickJS extensions.
 * Backed by `io.github.dokar3:quickjs-kt-android` (16 KB ELF LOAD segment aligned).
 */
class QuickJsExtensionRuntime(
    private val engineFactory: () -> JsSandboxEngine = { DokarQuickJsAdapter(15_000L) },
    private val maxModules: Int = 12,
    private val maxEnginesPerModule: Int = 2,
    private val timeoutMs: Long = 15_000L,
    private val maxKvBytes: Int = 512 * 1024,
) : Closeable {
    private val pool = object : LinkedHashMap<String, ArrayDeque<JsSandboxEngine>>(maxModules, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ArrayDeque<JsSandboxEngine>>?): Boolean {
            if (size <= maxModules) return false
            eldest?.value?.forEach { it.close() }
            return true
        }
    }
    private val kvStore = mutableMapOf<String, MutableMap<String, String>>()

    fun verifySha256(script: String, expectedHex: String?): Boolean {
        if (expectedHex.isNullOrBlank()) return true
        val digest = MessageDigest.getInstance("SHA-256").digest(script.toByteArray(Charsets.UTF_8))
        val actual = digest.joinToString("") { "%02x".format(it) }
        return actual.equals(expectedHex.trim(), ignoreCase = true)
    }

    fun putKv(extensionId: String, key: String, value: String): Boolean {
        synchronized(kvStore) {
            val map = kvStore.getOrPut(extensionId) { mutableMapOf() }
            val currentBytes = map.entries.sumOf { (k, v) ->
                if (k == key) 0 else k.toByteArray().size + v.toByteArray().size
            }
            val nextBytes = currentBytes + key.toByteArray().size + value.toByteArray().size
            if (nextBytes > maxKvBytes) return false
            map[key] = value
            return true
        }
    }

    fun getKv(extensionId: String, key: String): String? = synchronized(kvStore) {
        kvStore[extensionId]?.get(key)
    }

    suspend fun execute(spec: ExtensionModuleSpec): Result<String> = withContext(Dispatchers.IO) {
        if (!verifySha256(spec.script, spec.expectedSha256)) {
            return@withContext Result.failure(SecurityException("SHA-256 mismatch for extension '${spec.id}'"))
        }
        runCatching {
            withTimeout(timeoutMs) {
                val engine = acquire(spec.id)
                try {
                    engine.evaluateJson(spec.script, "${spec.id}.js")
                } finally {
                    release(spec.id, engine)
                }
            }
        }
    }

    private fun acquire(moduleId: String): JsSandboxEngine = synchronized(pool) {
        val deque = pool.getOrPut(moduleId) { ArrayDeque() }
        if (deque.isNotEmpty()) deque.removeFirst() else engineFactory()
    }

    private fun release(moduleId: String, engine: JsSandboxEngine) = synchronized(pool) {
        val deque = pool.getOrPut(moduleId) { ArrayDeque() }
        if (deque.size < maxEnginesPerModule) deque.addLast(engine) else engine.close()
    }

    fun activeModuleCount(): Int = synchronized(pool) { pool.size }

    override fun close() = synchronized(pool) {
        pool.values.forEach { q -> while (q.isNotEmpty()) q.removeFirst().close() }
        pool.clear()
    }
}
