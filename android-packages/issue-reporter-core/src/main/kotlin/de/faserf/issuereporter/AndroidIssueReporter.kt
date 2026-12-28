// SPDX-License-Identifier: MIT
package de.faserf.issuereporter

import android.content.Context
import java.io.PrintWriter
import java.io.StringWriter
import java.util.UUID

/**
 * Thread-safe Android issue reporter orchestrator.
 * Strictly opt-in (`config.enabled == false` by default).
 */
class AndroidIssueReporter(
    private val store: IssueReporterStore,
    private val transport: IssueReporterTransport = HttpIssueReporterTransport(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    fun getConfig(): IssueReporterConfig = synchronized(lock) { store.loadConfig() }

    fun updateConfig(config: IssueReporterConfig) = synchronized(lock) { store.saveConfig(config) }

    fun listDrafts(): List<IssueDraft> = synchronized(lock) { store.loadDrafts() }

    fun installCrashHandler(@Suppress("UNUSED_PARAMETER") context: Context) {
        synchronized(lock) {
            if (previousHandler != null) return
            previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    val stack = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()
                    store.savePendingCrashSync(
                        IssueEvent(
                            severity = IssueSeverity.CRASH,
                            source = "uncaught:${thread.name}",
                            message = "${throwable::class.java.simpleName}: ${throwable.message.orEmpty()}",
                            stacktrace = stack,
                            timestampMs = clockMs(),
                        ),
                    )
                }
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    fun processPendingCrashes(): IssueSubmitResult? {
        val pending = synchronized(lock) { store.takePendingCrash() } ?: return null
        return submitEvent(pending)
    }

    fun reportUiError(source: String, message: String, throwable: Throwable? = null): IssueSubmitResult =
        submitEvent(IssueEvent(IssueSeverity.UI_BUG, source, message, formatThrowable(throwable), timestampMs = clockMs()))

    fun reportAnrStall(source: String, durationMs: Long, stacktrace: String = ""): IssueSubmitResult =
        submitEvent(
            IssueEvent(
                IssueSeverity.ANR,
                source,
                "UI thread stalled for ${durationMs}ms",
                stacktrace,
                context = mapOf("duration_ms" to durationMs.toString()),
                timestampMs = clockMs(),
            ),
        )

    fun reportLogError(source: String, message: String, throwable: Throwable? = null): IssueSubmitResult =
        submitEvent(IssueEvent(IssueSeverity.ERROR, source, message, formatThrowable(throwable), timestampMs = clockMs()))

    fun reportAnomaly(
        anomalyType: String,
        source: String,
        message: String,
        details: Map<String, String> = emptyMap(),
    ): IssueSubmitResult = submitEvent(
        IssueEvent(
            severity = IssueSeverity.ANOMALY,
            source = source,
            message = "[$anomalyType] $message",
            context = mapOf("anomaly_type" to anomalyType) + details,
            timestampMs = clockMs(),
        ),
    )

    fun fetchOpenIssues(limit: Int = 25): OpenIssuesResult = transport.fetchOpenIssues(getConfig(), limit)

    fun startDeviceLogin(clientId: String = DEFAULT_GITHUB_OAUTH_CLIENT_ID, scope: String = "public_repo"): DeviceFlowStart {
        val http = (transport as? HttpIssueReporterTransport) ?: HttpIssueReporterTransport()
        return http.startDeviceFlow(clientId, scope)
    }

    fun pollDeviceLogin(deviceCode: String, clientId: String = DEFAULT_GITHUB_OAUTH_CLIENT_ID): DeviceFlowPollResult {
        val http = (transport as? HttpIssueReporterTransport) ?: HttpIssueReporterTransport()
        return http.pollDeviceFlow(clientId, deviceCode)
    }

    fun previewEvent(event: IssueEvent): IssueDraft {
        val config = getConfig()
        return buildDraft(event, config)
    }

    fun submitEvent(event: IssueEvent): IssueSubmitResult = synchronized(lock) {
        val config = store.loadConfig()
        if (!config.enabled) {
            return@synchronized IssueSubmitResult(IssueSubmitStatus.DISABLED, "Issue reporting is disabled")
        }
        if (IssueRedactorAndDedup.isNoise(event)) {
            return@synchronized IssueSubmitResult(IssueSubmitStatus.FILTERED, "Ignored benign transient error")
        }
        val draft = buildDraft(event, config)
        val (clean, leaks) = IssueRedactorAndDedup.verifyNoLeaks(draft.title, draft.body)
        if (!clean) {
            return@synchronized IssueSubmitResult(
                IssueSubmitStatus.ERROR,
                "Blocked by leak guard: ${leaks.joinToString()}",
                fingerprint = draft.fingerprint,
            )
        }
        val now = clockMs()
        val seen = store.loadSeenMap()
        val lastSeen = seen[draft.fingerprint]
        if (lastSeen != null && (now - lastSeen) < config.dedupWindowSeconds * 1000L) {
            return@synchronized IssueSubmitResult(IssueSubmitStatus.DEDUPLICATED, "Duplicate within window", fingerprint = draft.fingerprint)
        }
        if (config.mode == IssueReportMode.PREVIEW) {
            store.saveDraft(draft)
            seen[draft.fingerprint] = now
            store.saveSeenMap(seen)
            return@synchronized IssueSubmitResult(IssueSubmitStatus.PREVIEW, "Saved draft for review", fingerprint = draft.fingerprint, draft = draft)
        }
        val rateLimited = checkAndRecordRateLimit(config.maxPerHour, now)
        if (rateLimited) {
            store.enqueueOutbox(draft)
            return@synchronized IssueSubmitResult(IssueSubmitStatus.RATE_LIMITED, "Rate limit reached; queued", fingerprint = draft.fingerprint, draft = draft)
        }
        val result = transport.submit(config, draft)
        if (result.status == IssueSubmitStatus.ERROR) {
            store.enqueueOutbox(draft)
            return@synchronized IssueSubmitResult(IssueSubmitStatus.QUEUED, result.message, fingerprint = draft.fingerprint, draft = draft)
        }
        seen[draft.fingerprint] = now
        store.saveSeenMap(seen)
        return@synchronized result
    }

    fun submitDraft(draftId: String): IssueSubmitResult = synchronized(lock) {
        val config = store.loadConfig()
        val draft = store.loadDrafts().firstOrNull { it.id == draftId }
            ?: return@synchronized IssueSubmitResult(IssueSubmitStatus.ERROR, "Draft not found")
        val (clean, leaks) = IssueRedactorAndDedup.verifyNoLeaks(draft.title, draft.body)
        if (!clean) {
            return@synchronized IssueSubmitResult(IssueSubmitStatus.ERROR, "Blocked by leak guard: ${leaks.joinToString()}")
        }
        val result = transport.submit(config, draft)
        if (result.status == IssueSubmitStatus.SUBMITTED || result.status == IssueSubmitStatus.COMMENTED) {
            store.removeDraft(draftId)
        }
        result
    }

    fun dismissDraft(draftId: String): Boolean = synchronized(lock) { store.removeDraft(draftId) != null }

    fun flushOutbox(): List<IssueSubmitResult> = synchronized(lock) {
        val config = store.loadConfig()
        if (!config.enabled) return@synchronized emptyList()
        val pending = store.loadOutbox()
        val remaining = mutableListOf<IssueDraft>()
        val results = mutableListOf<IssueSubmitResult>()
        for (draft in pending) {
            val res = transport.submit(config, draft)
            results.add(res)
            if (res.status == IssueSubmitStatus.ERROR) remaining.add(draft)
        }
        store.replaceOutbox(remaining)
        results
    }

    fun runSelfTest(): IssueSubmitResult {
        val config = getConfig()
        val event = IssueEvent(
            severity = IssueSeverity.UI_BUG,
            source = "self-test",
            message = "Synthetic verification event from ${config.appName}",
            timestampMs = clockMs(),
        )
        val draft = buildDraft(event, config)
        val (clean, leaks) = IssueRedactorAndDedup.verifyNoLeaks(draft.title, draft.body)
        return if (!clean) {
            IssueSubmitResult(IssueSubmitStatus.ERROR, "Self-test leak guard failed: ${leaks.joinToString()}")
        } else {
            IssueSubmitResult(IssueSubmitStatus.PREVIEW, "Self-test redaction passed", fingerprint = draft.fingerprint, draft = draft)
        }
    }

    private fun checkAndRecordRateLimit(maxPerHour: Int, now: Long): Boolean {
        val cutoff = now - 3_600_000L
        val recent = store.loadSubmitTimestamps().filter { it >= cutoff }.toMutableList()
        if (recent.size >= maxPerHour) {
            store.saveSubmitTimestamps(recent)
            return true
        }
        recent.add(now)
        store.saveSubmitTimestamps(recent)
        return false
    }

    private fun buildDraft(event: IssueEvent, config: IssueReporterConfig): IssueDraft {
        val fp = IssueRedactorAndDedup.fingerprint(event.source, event.message, event.stacktrace)
        val title = IssueRedactorAndDedup.buildHeadline(event)
        val body = IssueRedactorAndDedup.buildBody(event, fp, config.appName, config.appVersion)
        return IssueDraft(
            id = UUID.randomUUID().toString(),
            fingerprint = fp,
            title = title,
            body = body,
            severity = event.severity,
            labels = config.labels,
            source = IssueRedactorAndDedup.redact(event.source),
            createdAtMs = event.timestampMs,
        )
    }

    private fun formatThrowable(throwable: Throwable?): String =
        throwable?.let { t -> StringWriter().also { t.printStackTrace(PrintWriter(it)) }.toString() }.orEmpty()
}
