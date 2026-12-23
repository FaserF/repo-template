// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.hermes

import org.json.JSONObject

/** Canonical REST endpoints for the 4-Tab Unified Automations Command Center. */
object HermesAutomationPaths {
    const val FLOWS = "/api/v1/automations/flows"
    const val RUNS = "/api/v1/automations/runs"
    const val IMPORT_TASKER = "/api/v1/automations/import-tasker"
    const val CRON_JOBS = "/api/v1/cron/jobs"
    const val HA_AUTOMATIONS = "/api/v1/ha/automations"
    const val WINDOWS_AUTOMATIONS = "/api/v1/windows/automations"
}

private suspend fun <T> HermesDomainClient.getCachedAuto(
    path: String,
    parser: (JSONObject) -> T,
    fallback: T,
): DomainResult<T> {
    val live = hub.getJson(path)
    if (live != null) {
        cache.put(path, live)
        return DomainResult(data = parser(live), fromCache = false)
    }
    val cached = cache.get(path)
    return if (cached != null) {
        DomainResult(data = parser(cached), fromCache = true, error = "offline_cache")
    } else {
        DomainResult(data = fallback, fromCache = true, error = "unreachable")
    }
}

suspend fun HermesDomainClient.getAutomationFlows(): DomainResult<List<AutomationFlow>> =
    getCachedAuto(HermesAutomationPaths.FLOWS, HermesAutomationParsers::parseFlows, emptyList())

suspend fun HermesDomainClient.getAutomationRuns(): DomainResult<List<AutomationRunItem>> =
    getCachedAuto(HermesAutomationPaths.RUNS, HermesAutomationParsers::parseRuns, emptyList())

suspend fun HermesDomainClient.runAutomationFlow(flowId: String): Boolean {
    val payload = JSONObject().put("flow_id", flowId).put("action", "run")
    if (hub.postJson("${HermesAutomationPaths.FLOWS}/$flowId/run", payload) != null) return true
    enqueueMutation(HermesMiniAppId.AUTOMATIONS, payload)
    return false
}

suspend fun HermesDomainClient.importTaskerXml(xml: String, fileName: String = "import.prf.xml"): Boolean {
    val payload = JSONObject().put("xml", xml).put("filename", fileName)
    if (hub.postJson(HermesAutomationPaths.IMPORT_TASKER, payload) != null) return true
    enqueueMutation(HermesMiniAppId.AUTOMATIONS, payload)
    return false
}

suspend fun HermesDomainClient.getCronJobs(): DomainResult<List<HermesCronJobItem>> =
    getCachedAuto(HermesAutomationPaths.CRON_JOBS, HermesAutomationParsers::parseCronJobs, emptyList())

suspend fun HermesDomainClient.cronJobAction(jobId: String, action: String): Boolean {
    val payload = JSONObject().put("job_id", jobId).put("action", action)
    if (hub.postJson("${HermesAutomationPaths.CRON_JOBS}/$jobId/$action", payload) != null) return true
    enqueueMutation(HermesMiniAppId.AUTOMATIONS, payload)
    return false
}

suspend fun HermesDomainClient.getHaAutomations(): DomainResult<List<HaAutomationEntity>> =
    getCachedAuto(HermesAutomationPaths.HA_AUTOMATIONS, HermesAutomationParsers::parseHaAutomations, emptyList())

suspend fun HermesDomainClient.haAutomationAction(entityId: String, action: String, enabled: Boolean? = null): Boolean {
    val payload = JSONObject().put("entity_id", entityId).put("action", action)
    if (enabled != null) payload.put("enabled", enabled)
    if (hub.postJson("${HermesAutomationPaths.HA_AUTOMATIONS}/$action", payload) != null) return true
    enqueueMutation(HermesMiniAppId.AUTOMATIONS, payload)
    return false
}

suspend fun HermesDomainClient.getWindowsAutomations(): DomainResult<WindowsAutomationsSnapshot> =
    getCachedAuto(HermesAutomationPaths.WINDOWS_AUTOMATIONS, HermesAutomationParsers::parseWindowsAutomations, WindowsAutomationsSnapshot())

suspend fun HermesDomainClient.windowsAutomationAction(ruleId: String, action: String, enabled: Boolean? = null): Boolean {
    val payload = JSONObject().put("rule_id", ruleId).put("action", action)
    if (enabled != null) payload.put("enabled", enabled)
    if (hub.postJson("${HermesAutomationPaths.WINDOWS_AUTOMATIONS}/$action", payload) != null) return true
    enqueueMutation(HermesMiniAppId.AUTOMATIONS, payload)
    return false
}
