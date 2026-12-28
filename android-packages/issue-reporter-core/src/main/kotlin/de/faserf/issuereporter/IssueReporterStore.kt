// SPDX-License-Identifier: MIT
package de.faserf.issuereporter

import android.content.Context
import android.content.SharedPreferences
import de.faserf.ecosystem.config.EncryptedPrefsFactory
import org.json.JSONArray
import org.json.JSONObject

interface IssueReporterPrefs {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun putStringSync(key: String, value: String) {
        putString(key, value)
    }
    fun remove(key: String)
}

class EncryptedIssueReporterPrefs(context: Context) : IssueReporterPrefs {
    private val prefs: SharedPreferences = EncryptedPrefsFactory.create(context, PREFS_NAME)

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun putStringSync(key: String, value: String) {
        prefs.edit().putString(key, value).commit()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    companion object {
        const val PREFS_NAME = "faserf_issue_reporter_prefs"
    }
}

class InMemoryIssueReporterPrefs : IssueReporterPrefs {
    private val map = mutableMapOf<String, String>()
    override fun getString(key: String): String? = synchronized(map) { map[key] }
    override fun putString(key: String, value: String) = synchronized(map) { map[key] = value }
    override fun remove(key: String) = synchronized(map) {
        map.remove(key)
        Unit
    }
}

class IssueReporterStore(private val prefs: IssueReporterPrefs) {
    fun loadConfig(): IssueReporterConfig {
        val raw = prefs.getString(KEY_CONFIG) ?: return IssueReporterConfig()
        return runCatching {
            val j = JSONObject(raw)
            IssueReporterConfig(
                enabled = j.optBoolean("enabled", false),
                repo = j.optString("repo", "FaserF/Cevlon"),
                mode = IssueReportMode.entries.firstOrNull { it.name == j.optString("mode") } ?: IssueReportMode.PREVIEW,
                authMethod = IssueAuthMethod.entries.firstOrNull { it.name == j.optString("authMethod") } ?: IssueAuthMethod.HERMES_RELAY,
                relayUrl = j.optString("relayUrl", ""),
                relayToken = j.optString("relayToken", ""),
                githubAppId = j.optString("githubAppId", ""),
                githubInstallationId = j.optString("githubInstallationId", ""),
                githubPrivateKeyPem = j.optString("githubPrivateKeyPem", ""),
                githubToken = j.optString("githubToken", ""),
                appName = j.optString("appName", "smarthome-launcher"),
                appVersion = j.optString("appVersion", "unknown"),
                maxPerHour = j.optInt("maxPerHour", 5).coerceAtLeast(1),
                dedupWindowSeconds = j.optLong("dedupWindowSeconds", 3600L).coerceAtLeast(0L),
                labels = j.optJSONArray("labels")?.toStringList() ?: listOf("bug", "area:android"),
                target = IssueReportTarget.entries.firstOrNull { it.name == j.optString("target") } ?: IssueReportTarget.GITHUB,
                scrumUrl = j.optString("scrumUrl", ""),
                scrumToken = j.optString("scrumToken", ""),
            )
        }.getOrElse { IssueReporterConfig() }
    }

    fun saveConfig(config: IssueReporterConfig) {
        val j = JSONObject()
            .put("enabled", config.enabled)
            .put("repo", config.repo)
            .put("mode", config.mode.name)
            .put("authMethod", config.authMethod.name)
            .put("relayUrl", config.relayUrl)
            .put("relayToken", config.relayToken)
            .put("githubAppId", config.githubAppId)
            .put("githubInstallationId", config.githubInstallationId)
            .put("githubPrivateKeyPem", config.githubPrivateKeyPem)
            .put("githubToken", config.githubToken)
            .put("appName", config.appName)
            .put("appVersion", config.appVersion)
            .put("maxPerHour", config.maxPerHour)
            .put("dedupWindowSeconds", config.dedupWindowSeconds)
            .put("labels", JSONArray(config.labels))
            .put("target", config.target.name)
            .put("scrumUrl", config.scrumUrl)
            .put("scrumToken", config.scrumToken)
        prefs.putString(KEY_CONFIG, j.toString())
    }

    fun loadDrafts(): List<IssueDraft> = readDraftList(KEY_DRAFTS)

    fun saveDraft(draft: IssueDraft) {
        val next = (listOf(draft) + loadDrafts().filterNot { it.id == draft.id || it.fingerprint == draft.fingerprint }).take(MAX_ITEMS)
        writeDraftList(KEY_DRAFTS, next)
    }

    fun removeDraft(draftId: String): IssueDraft? {
        val all = loadDrafts()
        val found = all.firstOrNull { it.id == draftId } ?: return null
        writeDraftList(KEY_DRAFTS, all.filterNot { it.id == draftId })
        return found
    }

    fun loadOutbox(): List<IssueDraft> = readDraftList(KEY_OUTBOX)

    fun enqueueOutbox(draft: IssueDraft) {
        val next = (loadOutbox().filterNot { it.fingerprint == draft.fingerprint } + draft).takeLast(MAX_ITEMS)
        writeDraftList(KEY_OUTBOX, next)
    }

    fun replaceOutbox(items: List<IssueDraft>) = writeDraftList(KEY_OUTBOX, items.takeLast(MAX_ITEMS))

    fun savePendingCrashSync(event: IssueEvent) {
        val j = JSONObject()
            .put("severity", event.severity.name)
            .put("source", event.source)
            .put("message", event.message.take(4000))
            .put("stacktrace", event.stacktrace.take(12000))
            .put("timestampMs", event.timestampMs)
        prefs.putStringSync(KEY_PENDING_CRASH, j.toString())
    }

    fun takePendingCrash(): IssueEvent? {
        val raw = prefs.getString(KEY_PENDING_CRASH) ?: return null
        prefs.remove(KEY_PENDING_CRASH)
        return runCatching {
            val j = JSONObject(raw)
            IssueEvent(
                severity = IssueSeverity.entries.firstOrNull { it.name == j.optString("severity") } ?: IssueSeverity.CRASH,
                source = j.optString("source", "uncaught"),
                message = j.optString("message", "Uncaught exception"),
                stacktrace = j.optString("stacktrace", ""),
                timestampMs = j.optLong("timestampMs", System.currentTimeMillis()),
            )
        }.getOrNull()
    }

    fun loadSeenMap(): MutableMap<String, Long> {
        val raw = prefs.getString(KEY_SEEN) ?: return mutableMapOf()
        return runCatching {
            val j = JSONObject(raw)
            mutableMapOf<String, Long>().apply {
                j.keys().forEach { k -> put(k, j.optLong(k, 0L)) }
            }
        }.getOrElse { mutableMapOf() }
    }

    fun saveSeenMap(map: Map<String, Long>) {
        val trimmed = map.entries.sortedByDescending { it.value }.take(MAX_SEEN)
        val j = JSONObject()
        trimmed.forEach { (k, v) -> j.put(k, v) }
        prefs.putString(KEY_SEEN, j.toString())
    }

    fun loadSubmitTimestamps(): MutableList<Long> {
        val raw = prefs.getString(KEY_SUBMIT_TS) ?: return mutableListOf()
        return runCatching {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { arr.optLong(it) }
        }.getOrElse { mutableListOf() }
    }

    fun saveSubmitTimestamps(timestamps: List<Long>) {
        prefs.putString(KEY_SUBMIT_TS, JSONArray(timestamps).toString())
    }

    private fun readDraftList(key: String): List<IssueDraft> {
        val raw = prefs.getString(key) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val j = arr.optJSONObject(i) ?: return@mapNotNull null
                IssueDraft(
                    id = j.optString("id"),
                    fingerprint = j.optString("fingerprint"),
                    title = j.optString("title"),
                    body = j.optString("body"),
                    severity = IssueSeverity.entries.firstOrNull { it.name == j.optString("severity") } ?: IssueSeverity.ERROR,
                    labels = j.optJSONArray("labels")?.toStringList() ?: emptyList(),
                    source = j.optString("source"),
                    createdAtMs = j.optLong("createdAtMs", 0L),
                )
            }
        }.getOrElse { emptyList() }
    }

    private fun writeDraftList(key: String, list: List<IssueDraft>) {
        val arr = JSONArray()
        list.forEach { d ->
            arr.put(
                JSONObject()
                    .put("id", d.id)
                    .put("fingerprint", d.fingerprint)
                    .put("title", d.title)
                    .put("body", d.body)
                    .put("severity", d.severity.name)
                    .put("labels", JSONArray(d.labels))
                    .put("source", d.source)
                    .put("createdAtMs", d.createdAtMs),
            )
        }
        prefs.putString(key, arr.toString())
    }

    private fun JSONArray.toStringList(): List<String> = (0 until length()).map { optString(it) }

    companion object {
        const val MAX_ITEMS = 50
        private const val MAX_SEEN = 200
        private const val KEY_CONFIG = "config"
        private const val KEY_DRAFTS = "drafts"
        private const val KEY_OUTBOX = "outbox"
        private const val KEY_SEEN = "seen_fingerprints"
        private const val KEY_SUBMIT_TS = "submit_timestamps"
        private const val KEY_PENDING_CRASH = "pending_crash"
    }
}
