// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.platform

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import de.faserf.network.FaserfHttpPool
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer

/** Eviction severity passed to registered cache evictors. */
enum class MemoryTrimSeverity {
    SOFT_BACKGROUND,
    MODERATE,
    CRITICAL,
}

/** Registered memory-evictor callback sorted by descending [priority]. */
data class MemoryEvictorEntry(
    val name: String,
    val priority: Int,
    val onTrim: (MemoryTrimSeverity) -> Unit,
)

/**
 * Brings Android 18 Beta's strict cgroup-v2 `memory.high` background RAM discipline
 * actively onto Android 17 QPR3 (and API 26+).
 *
 * Implements [ComponentCallbacks2] to immediately trim [FaserfHttpPool.evictAll] and all
 * registered caches on `TRIM_MEMORY_UI_HIDDEN`, `TRIM_MEMORY_BACKGROUND`, and
 * `TRIM_MEMORY_RUNNING_LOW`, and binds a reflective API 37+ `ProfilingManager`
 * (`TRIGGER_TYPE_ANOMALY`) observer hook safely when supported.
 */
object FaserfMemoryPressureGovernor : ComponentCallbacks2 {
    const val DEFAULT_HTTP_EVICTOR_NAME = "faserf_http_pool"
    const val PROFILING_MANAGER_CLASS = "android.os.ProfilingManager"
    const val TRIGGER_TYPE_ANOMALY_FIELD = "TRIGGER_TYPE_ANOMALY"

    private val evictors = CopyOnWriteArrayList<MemoryEvictorEntry>()
    private val installed = AtomicBoolean(false)
    private val anomalyHookBound = AtomicBoolean(false)

    init {
        evictors.add(
            MemoryEvictorEntry(
                name = DEFAULT_HTTP_EVICTOR_NAME,
                priority = 100,
                onTrim = { FaserfHttpPool.evictAll() },
            ),
        )
    }

    /** Registers this governor with [application] and optionally binds the API 37+ anomaly hook. */
    fun install(application: Application, enableAnomalyProfilerHook: Boolean = true) {
        if (installed.compareAndSet(false, true)) {
            application.registerComponentCallbacks(this)
        }
        if (enableAnomalyProfilerHook) {
            attachAnomalyProfilerHook(application)
        }
    }

    /** Registers (or replaces by [name]) a cache evictor executed in descending [priority] order. */
    fun registerEvictor(
        name: String,
        priority: Int = 50,
        onTrim: (MemoryTrimSeverity) -> Unit,
    ) {
        evictors.removeAll { it.name == name }
        evictors.add(MemoryEvictorEntry(name = name, priority = priority, onTrim = onTrim))
    }

    fun unregisterEvictor(name: String) {
        evictors.removeAll { it.name == name }
    }

    fun registeredEvictorNames(): List<String> =
        evictors.sortedByDescending { it.priority }.map { it.name }

    /** Pure-JVM testable severity mapper matching Android `ComponentCallbacks2` trim constants. */
    @Suppress("DEPRECATION")
    fun classifyTrimLevel(level: Int): MemoryTrimSeverity? = when {
        level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> MemoryTrimSeverity.CRITICAL
        level == ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_MODERATE ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> MemoryTrimSeverity.MODERATE
        level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> MemoryTrimSeverity.SOFT_BACKGROUND
        else -> null
    }

    fun shouldTrim(level: Int): Boolean = classifyTrimLevel(level) != null

    /** Executes eviction immediately for [level]; returns count of evictors invoked. */
    fun dispatchTrim(level: Int): Int {
        val severity = classifyTrimLevel(level) ?: return 0
        val ordered = evictors.sortedByDescending { it.priority }
        var count = 0
        for (entry in ordered) {
            runCatching {
                entry.onTrim(severity)
                count++
            }
        }
        return count
    }

    override fun onTrimMemory(level: Int) {
        dispatchTrim(level)
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    @Deprecated("Deprecated in Android API 34; routed to TRIM_MEMORY_COMPLETE")
    override fun onLowMemory() {
        dispatchTrim(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
    }

    /**
     * Reflectively binds `android.os.ProfilingManager` anomaly trigger observation on API 37+
     * (`TRIGGER_TYPE_ANOMALY`), returning `true` if successfully attached.
     */
    fun attachAnomalyProfilerHook(
        context: Context,
        onAnomaly: (String) -> Unit = { dispatchTrim(ComponentCallbacks2.TRIM_MEMORY_COMPLETE) },
    ): Boolean {
        if (Build.VERSION.SDK_INT < 37) return false
        if (anomalyHookBound.get()) return true
        return runCatching {
            val pmClass = Class.forName(PROFILING_MANAGER_CLASS)
            val service = context.applicationContext.getSystemService(pmClass) ?: return false
            val triggerField = pmClass.getField(TRIGGER_TYPE_ANOMALY_FIELD)
            val anomalyType = triggerField.getInt(null)
            val executor = Executors.newSingleThreadExecutor { r ->
                Thread(r, "faserf-mem-anomaly").apply { isDaemon = true }
            }
            val consumer = Consumer<Any?> { result ->
                onAnomaly(result?.toString() ?: "anomaly_$anomalyType")
            }
            val registerMethod = pmClass.methods.firstOrNull { m ->
                m.name == "registerForAllProfilingResults" && m.parameterTypes.size == 2
            } ?: return false
            registerMethod.invoke(service, executor, consumer)
            anomalyHookBound.set(true)
            true
        }.getOrDefault(false)
    }

    /** Clears non-default evictors (useful for isolated unit tests). */
    fun resetForTest() {
        evictors.removeAll { it.name != DEFAULT_HTTP_EVICTOR_NAME }
        anomalyHookBound.set(false)
    }
}
