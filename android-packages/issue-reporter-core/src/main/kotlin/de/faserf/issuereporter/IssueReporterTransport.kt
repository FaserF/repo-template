// SPDX-License-Identifier: MIT
package de.faserf.issuereporter

import de.faserf.ecosystem.http.FaserfHttpPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class HttpResponse(val code: Int, val body: String)

data class DeviceFlowStart(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val intervalSeconds: Int,
    val expiresInSeconds: Int,
)

data class DeviceFlowPollResult(
    val accessToken: String? = null,
    val error: String? = null,
    val intervalSeconds: Int? = null,
)

interface IssueReporterTransport {
    fun submit(config: IssueReporterConfig, draft: IssueDraft): IssueSubmitResult
    fun fetchOpenIssues(config: IssueReporterConfig, limit: Int = 25): OpenIssuesResult =
        OpenIssuesResult(ok = false, issues = emptyList(), error = "Unsupported")
}

/**
 * Shared `FaserfHttpPool`-backed OkHttp transport supporting Hermes Relay, GitHub App, and GitHub PAT/Device Flow.
 */
class HttpIssueReporterTransport(
    private val githubApiBase: String = "https://api.github.com",
    private val githubBase: String = "https://github.com",
    private val timeoutMs: Int = 15_000,
) : IssueReporterTransport {
    private val httpClient = FaserfHttpPool.client(
        connectTimeoutMs = timeoutMs.toLong(),
        readTimeoutMs = timeoutMs.toLong(),
        writeTimeoutMs = timeoutMs.toLong(),
    )

    override fun submit(config: IssueReporterConfig, draft: IssueDraft): IssueSubmitResult {
        return try {
            if (config.target == IssueReportTarget.SCRUM) {
                return submitToScrum(config, draft)
            }
            val scrumRes = if (config.target == IssueReportTarget.BOTH) submitToScrum(config, draft) else null
            val ghRes = when (config.authMethod) {
                IssueAuthMethod.HERMES_RELAY -> submitViaRelay(config, draft)
                IssueAuthMethod.GITHUB_APP -> {
                    val jwt = GitHubAppJwtSigner.createAppJwt(config.githubAppId, config.githubPrivateKeyPem)
                    val token = exchangeInstallationToken(jwt, config.githubInstallationId)
                    submitViaGitHub(config, draft, token)
                }
                IssueAuthMethod.GITHUB_TOKEN -> {
                    require(config.githubToken.isNotBlank()) { "GitHub token is required" }
                    submitViaGitHub(config, draft, config.githubToken.trim())
                }
            }
            if (scrumRes != null) {
                ghRes.copy(issueKey = scrumRes.issueKey, target = IssueReportTarget.BOTH)
            } else {
                ghRes
            }
        } catch (ex: Exception) {
            IssueSubmitResult(
                status = IssueSubmitStatus.ERROR,
                message = ex.message ?: ex::class.java.simpleName,
                fingerprint = draft.fingerprint,
                draft = draft,
                target = config.target,
            )
        }
    }

    private fun submitToScrum(config: IssueReporterConfig, draft: IssueDraft): IssueSubmitResult {
        val base = config.scrumUrl.trim().trimEnd('/')
        if (base.isBlank()) {
            return submitViaRelay(config, draft)
        }
        val payload = JSONObject()
            .put("repo", config.repo)
            .put("title", draft.title)
            .put("body", draft.body)
            .put("labels", JSONArray(draft.labels))
            .put("fingerprint", draft.fingerprint)
            .put("severity", draft.severity.name.lowercase())
            .put("source_app", config.appName)
            .put("app_version", config.appVersion)
        val headers = mutableMapOf("Content-Type" to "application/json", "Accept" to "application/json")
        if (config.scrumToken.isNotBlank()) {
            val tok = config.scrumToken.trim()
            headers["Authorization"] = "Bearer $tok"
            headers["X-Auth-Token"] = tok
        }
        val url = if (base.endsWith("/api/scrum/issues/report")) base else "$base/api/scrum/issues/report"
        val res = request("POST", url, headers, payload.toString())
        val json = runCatching { JSONObject(res.body) }.getOrNull()
        if (res.code !in 200..299 || json?.optBoolean("ok", true) == false) {
            val detail = json?.optString("error")?.takeIf { it.isNotBlank() } ?: "Scrum HTTP ${res.code}"
            return IssueSubmitResult(IssueSubmitStatus.ERROR, detail, fingerprint = draft.fingerprint, draft = draft, target = IssueReportTarget.SCRUM)
        }
        val key = json?.optString("issue_key")?.takeIf { it.isNotBlank() }
        val issueUrl = json?.optString("scrum_url")?.takeIf { it.isNotBlank() } ?: json?.optString("issue_url")?.takeIf { it.isNotBlank() }
        val st = if (json?.optBoolean("commented", false) == true) IssueSubmitStatus.COMMENTED else IssueSubmitStatus.SUBMITTED
        return IssueSubmitResult(st, if (key != null) "Reported to Scrum as $key" else "Submitted to Scrum", issueUrl, null, draft.fingerprint, issueKey = key, target = IssueReportTarget.SCRUM)
    }

    override fun fetchOpenIssues(config: IssueReporterConfig, limit: Int): OpenIssuesResult {
        val safeLimit = limit.coerceIn(1, 50)
        if (config.authMethod == IssueAuthMethod.HERMES_RELAY && config.relayUrl.isNotBlank()) {
            val base = normalizeRelayBase(config.relayUrl)
            val headers = mutableMapOf("Accept" to "application/json")
            if (config.relayToken.isNotBlank()) {
                val tok = config.relayToken.trim()
                headers["Authorization"] = "Bearer $tok"
                headers["X-Auth-Token"] = tok
            }
            val relayRes = runCatching {
                val url = "$base/open-issues?repo=${enc(config.repo)}&limit=$safeLimit"
                request("GET", url, headers, null)
            }.getOrNull()
            if (relayRes != null && relayRes.code in 200..299) {
                return parseOpenIssuesJson(relayRes.body)
            }
        }
        return runCatching {
            val headers = mutableMapOf(
                "Accept" to "application/vnd.github+json",
                "X-GitHub-Api-Version" to "2022-11-28",
                "User-Agent" to "faserf-issue-reporter/${config.appName}",
            )
            if (config.githubToken.isNotBlank()) {
                headers["Authorization"] = "Bearer ${config.githubToken.trim()}"
            }
            val res = request("GET", "$githubApiBase/repos/${config.repo}/issues?state=open&per_page=$safeLimit", headers, null)
            if (res.code !in 200..299) {
                OpenIssuesResult(ok = false, error = "GitHub HTTP ${res.code}")
            } else {
                parseOpenIssuesArray(JSONArray(res.body))
            }
        }.getOrElse { err ->
            OpenIssuesResult(ok = false, error = err.message ?: err::class.java.simpleName)
        }
    }

    private fun parseOpenIssuesJson(raw: String): OpenIssuesResult {
        val root = JSONObject(raw)
        val arr = root.optJSONArray("issues") ?: return OpenIssuesResult(ok = false, error = root.optString("error", "No issues payload"))
        return parseOpenIssuesArray(arr, cached = root.optBoolean("cached", false))
    }

    private fun parseOpenIssuesArray(arr: JSONArray, cached: Boolean = false): OpenIssuesResult {
        val out = mutableListOf<OpenGitHubIssue>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.has("pull_request")) continue
            val labelsArr = obj.optJSONArray("labels")
            val labels = buildList {
                if (labelsArr != null) {
                    for (j in 0 until labelsArr.length()) {
                        val el = labelsArr.opt(j)
                        val name = if (el is JSONObject) el.optString("name") else el?.toString().orEmpty()
                        if (name.isNotBlank()) add(name)
                    }
                }
            }
            val targetVal = IssueReportTarget.entries.firstOrNull { it.name.equals(obj.optString("target"), ignoreCase = true) } ?: IssueReportTarget.GITHUB
            out.add(
                OpenGitHubIssue(
                    number = obj.optInt("number"),
                    title = obj.optString("title"),
                    htmlUrl = obj.optString("html_url"),
                    state = obj.optString("state", "open"),
                    labels = labels,
                    updatedAt = obj.optString("updated_at"),
                    comments = obj.optInt("comments"),
                    issueKey = obj.optString("issue_key").takeIf { it.isNotBlank() },
                    target = targetVal,
                    status = obj.optString("status"),
                    fixedInVersion = obj.optString("fixed_in_version"),
                    fixedChannel = obj.optString("fixed_channel"),
                ),
            )
        }
        return OpenIssuesResult(ok = true, issues = out, cached = cached)
    }

    private fun normalizeRelayBase(rawUrl: String): String {
        val clean = rawUrl.trim().trimEnd('/')
        return when {
            clean.endsWith("/api/issue-reporter/relay") -> clean.removeSuffix("/relay")
            clean.endsWith("/relay") -> clean.removeSuffix("/relay")
            clean.endsWith("/api/issue-reporter") -> clean
            else -> "$clean/api/issue-reporter"
        }
    }

    private fun resolveRelaySubmitUrl(rawUrl: String): String {
        val clean = rawUrl.trim().trimEnd('/')
        return when {
            clean.endsWith("/relay") || clean.endsWith("/issues") -> clean
            clean.endsWith("/api/issue-reporter") -> "$clean/relay"
            else -> "$clean/api/issue-reporter/relay"
        }
    }

    private fun submitViaRelay(config: IssueReporterConfig, draft: IssueDraft): IssueSubmitResult {
        require(config.relayUrl.isNotBlank()) { "Relay URL is required" }
        val payload = JSONObject()
            .put("repo", config.repo)
            .put("title", draft.title)
            .put("body", draft.body)
            .put("labels", JSONArray(draft.labels))
            .put("fingerprint", draft.fingerprint)
            .put("severity", draft.severity.name)
            .put("source", draft.source)
            .put("mode", config.mode.name)
            .put("target", config.target.name.lowercase())
        val headers = mutableMapOf("Content-Type" to "application/json")
        if (config.relayToken.isNotBlank()) {
            val tok = config.relayToken.trim()
            headers["Authorization"] = "Bearer $tok"
            headers["X-Auth-Token"] = tok
        }
        val res = request("POST", resolveRelaySubmitUrl(config.relayUrl), headers, payload.toString())
        val json = runCatching { JSONObject(res.body) }.getOrNull()
        if (res.code !in 200..299) {
            val detail = json?.optString("error")?.takeIf { it.isNotBlank() } ?: json?.optString("detail")?.takeIf { it.isNotBlank() } ?: "Relay HTTP ${res.code}"
            return IssueSubmitResult(IssueSubmitStatus.ERROR, detail, fingerprint = draft.fingerprint, draft = draft)
        }
        val url = json?.optString("issue_url")?.takeIf { it.isNotBlank() } ?: json?.optString("html_url")?.takeIf { it.isNotBlank() }
        val num = json?.optInt("issue_number", 0)?.takeIf { it > 0 } ?: json?.optInt("number", 0)?.takeIf { it > 0 }
        val key = json?.optString("issue_key")?.takeIf { it.isNotBlank() }
        val status = if (json?.optBoolean("commented", false) == true) IssueSubmitStatus.COMMENTED else IssueSubmitStatus.SUBMITTED
        return IssueSubmitResult(status, if (key != null) "Submitted via relay ($key)" else "Submitted via Hermes Relay", url, num, draft.fingerprint, issueKey = key, target = config.target)
    }

    private fun exchangeInstallationToken(jwt: String, installationId: String): String {
        val cleanId = installationId.trim()
        require(cleanId.isNotEmpty()) { "GitHub installation ID is required" }
        val res = request(
            "POST",
            "$githubApiBase/app/installations/$cleanId/access_tokens",
            githubHeaders(jwt),
            "{}",
        )
        if (res.code !in 200..299) throw IllegalStateException("Installation token exchange failed: HTTP ${res.code}")
        val token = JSONObject(res.body).optString("token")
        if (token.isBlank()) throw IllegalStateException("Installation token missing in response")
        return token
    }

    private fun submitViaGitHub(config: IssueReporterConfig, draft: IssueDraft, token: String): IssueSubmitResult {
        val headers = githubHeaders(token)
        val existingNumber = findDuplicateIssue(config.repo, draft.fingerprint, headers)
        if (existingNumber != null) {
            val commentBody = JSONObject().put(
                "body",
                "Occurrence reported again from `${config.appName}` (`${config.appVersion}`):\n\n${draft.body}",
            )
            val cRes = request("POST", "$githubApiBase/repos/${config.repo}/issues/$existingNumber/comments", headers, commentBody.toString())
            if (cRes.code !in 200..299) {
                return IssueSubmitResult(IssueSubmitStatus.ERROR, "GitHub comment HTTP ${cRes.code}", fingerprint = draft.fingerprint, draft = draft)
            }
            val url = runCatching { JSONObject(cRes.body).optString("html_url") }.getOrNull()?.takeIf { it.isNotBlank() }
            return IssueSubmitResult(IssueSubmitStatus.COMMENTED, "Commented on #$existingNumber", url, existingNumber, draft.fingerprint)
        }
        val payload = JSONObject()
            .put("title", draft.title)
            .put("body", draft.body)
            .put("labels", JSONArray(draft.labels))
        val res = request("POST", "$githubApiBase/repos/${config.repo}/issues", headers, payload.toString())
        if (res.code !in 200..299) {
            return IssueSubmitResult(IssueSubmitStatus.ERROR, "GitHub create issue HTTP ${res.code}", fingerprint = draft.fingerprint, draft = draft)
        }
        val json = JSONObject(res.body)
        return IssueSubmitResult(
            status = IssueSubmitStatus.SUBMITTED,
            message = "Created issue #${json.optInt("number")}",
            issueUrl = json.optString("html_url").takeIf { it.isNotBlank() },
            issueNumber = json.optInt("number").takeIf { it > 0 },
            fingerprint = draft.fingerprint,
        )
    }

    private fun findDuplicateIssue(repo: String, fingerprint: String, headers: Map<String, String>): Int? {
        val q = URLEncoder.encode("repo:$repo is:issue is:open \"fingerprint: $fingerprint\"", Charsets.UTF_8.name())
        val res = request("GET", "$githubApiBase/search/issues?q=$q&per_page=1", headers, null)
        if (res.code !in 200..299) return null
        val items = runCatching { JSONObject(res.body).optJSONArray("items") }.getOrNull() ?: return null
        return if (items.length() > 0) items.getJSONObject(0).optInt("number").takeIf { it > 0 } else null
    }

    fun startDeviceFlow(clientId: String = DEFAULT_GITHUB_OAUTH_CLIENT_ID, scope: String = "public_repo"): DeviceFlowStart {
        val form = "client_id=${enc(clientId)}&scope=${enc(scope)}"
        val headers = mapOf("Accept" to "application/json", "Content-Type" to "application/x-www-form-urlencoded")
        val res = request("POST", "$githubBase/login/device/code", headers, form)
        if (res.code !in 200..299) throw IllegalStateException("Device flow start failed: HTTP ${res.code}")
        val json = JSONObject(res.body)
        return DeviceFlowStart(
            deviceCode = json.getString("device_code"),
            userCode = json.getString("user_code"),
            verificationUri = json.getString("verification_uri"),
            intervalSeconds = json.optInt("interval", 5),
            expiresInSeconds = json.optInt("expires_in", 900),
        )
    }

    fun pollDeviceFlow(clientId: String, deviceCode: String): DeviceFlowPollResult {
        val form = "client_id=${enc(clientId)}&device_code=${enc(deviceCode)}&grant_type=${enc("urn:ietf:params:oauth:grant-type:device_code")}"
        val headers = mapOf("Accept" to "application/json", "Content-Type" to "application/x-www-form-urlencoded")
        val res = request("POST", "$githubBase/login/oauth/access_token", headers, form)
        val json = runCatching { JSONObject(res.body) }.getOrNull() ?: return DeviceFlowPollResult(error = "HTTP ${res.code}")
        val token = json.optString("access_token").takeIf { it.isNotBlank() }
        val error = json.optString("error").takeIf { it.isNotBlank() }
        val interval = json.optInt("interval", 0).takeIf { it > 0 }
        return DeviceFlowPollResult(token, error, interval)
    }

    private fun githubHeaders(bearer: String): Map<String, String> = mapOf(
        "Accept" to "application/vnd.github+json",
        "Authorization" to "Bearer $bearer",
        "X-GitHub-Api-Version" to "2022-11-28",
        "Content-Type" to "application/json",
    )

    private fun request(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse {
        val contentType = headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
            ?: "application/json; charset=utf-8"
        val reqBody = body?.toRequestBody(contentType.toMediaType())
        val req = Request.Builder().url(url).apply {
            headers.forEach { (k, v) -> header(k, v) }
            when (method.uppercase()) {
                "GET" -> get()
                "HEAD" -> head()
                else -> method(method.uppercase(), reqBody ?: ByteArray(0).toRequestBody(null))
            }
        }.build()
        return httpClient.newCall(req).execute().use { resp ->
            HttpResponse(resp.code, resp.body?.string().orEmpty())
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())
}
