// SPDX-License-Identifier: MIT
package de.faserf.common.startup

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Explicit startup phases replacing stacked ad-hoc `delay()` + idle-gate chains:
 * - [DISK_SNAPSHOT]: Stage 0 — immediate local disk cache hydration (0ms, no idle gate).
 * - [LIVE_REFRESH]: Stage 1 — lightweight post-first-frame live sync (WS / SWR / weather).
 * - [BACKGROUND_HEAVY]: Stage 2 — heavy background work (full PM scan, OTA, backup, plugins).
 */
enum class StartupStage {
    DISK_SNAPSHOT,
    LIVE_REFRESH,
    BACKGROUND_HEAVY,
}

/**
 * Timing profile for [StagedStartupScheduler].
 */
data class StartupStageProfile(
    val liveRefreshDelayMs: Long,
    val backgroundHeavyDelayMs: Long,
) {
    companion object {
        val TV = StartupStageProfile(liveRefreshDelayMs = 150L, backgroundHeavyDelayMs = 2_500L)
        val PHONE = StartupStageProfile(liveRefreshDelayMs = 250L, backgroundHeavyDelayMs = 1_200L)
    }
}

/**
 * Deduplicated 3-stage startup orchestrator with injectable dispatcher, frame-awaiter,
 * and idle-gate hooks for deterministic unit testing.
 */
class StagedStartupScheduler(
    private val profile: StartupStageProfile = StartupStageProfile.TV,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val awaitFirstFrame: (suspend () -> Unit)? = null,
    private val idleGate: (suspend () -> Unit)? = null,
) {
    private val activeJobs = ConcurrentHashMap<String, Job>()

    fun scheduleStage(
        scope: CoroutineScope,
        stage: StartupStage,
        key: String,
        delayOverrideMs: Long? = null,
        block: suspend () -> Unit,
    ): Job {
        val fullKey = "${stage.name}:$key"
        activeJobs.remove(fullKey)?.cancel()
        val job = scope.launch(ioDispatcher) {
            when (stage) {
                StartupStage.DISK_SNAPSHOT -> {
                    if (delayOverrideMs != null && delayOverrideMs > 0L) delay(delayOverrideMs)
                }
                StartupStage.LIVE_REFRESH -> {
                    awaitFirstFrame?.invoke()
                    val waitMs = (delayOverrideMs ?: profile.liveRefreshDelayMs).coerceAtLeast(0L)
                    if (waitMs > 0L) delay(waitMs)
                }
                StartupStage.BACKGROUND_HEAVY -> {
                    awaitFirstFrame?.invoke()
                    val waitMs = (delayOverrideMs ?: profile.backgroundHeavyDelayMs).coerceAtLeast(0L)
                    if (waitMs > 0L) delay(waitMs)
                    idleGate?.invoke()
                }
            }
            block()
        }
        activeJobs[fullKey] = job
        job.invokeOnCompletion {
            activeJobs.remove(fullKey, job)
        }
        return job
    }

    fun cancel(stage: StartupStage, key: String) {
        activeJobs.remove("${stage.name}:$key")?.cancel()
    }

    fun cancelAll() {
        val snapshot = activeJobs.values.toList()
        activeJobs.clear()
        snapshot.forEach { it.cancel() }
    }

    fun isScheduled(stage: StartupStage, key: String): Boolean =
        activeJobs["${stage.name}:$key"]?.isActive == true
}
