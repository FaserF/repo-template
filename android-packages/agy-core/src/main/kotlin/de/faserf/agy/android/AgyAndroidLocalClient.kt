// SPDX-License-Identifier: MIT
package de.faserf.agy.android

import de.faserf.agy.model.AgyLocalAndroidStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Direct client for the native Android 17+ AVF Debian `:7681` HTTP API (`agy_android_api.py`).
 */
class AgyAndroidLocalClient(
    private val baseUrl: String = DEFAULT_LOCAL_URL,
    private val httpClient: OkHttpClient = defaultClient(),
) {
    suspend fun fetchStatus(bootstrapStaged: Boolean = false): AgyLocalAndroidStatus = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("${baseUrl.trimEnd('/')}/api/status").get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use AgyLocalAndroidStatus(bootstrapStaged = bootstrapStaged)
                val obj = JSONObject(resp.body?.string().orEmpty())
                AgyLocalAndroidStatus(
                    reachable = obj.optBoolean("reachable", true),
                    installed = true,
                    running = obj.optBoolean("running", false),
                    node = obj.optString("node", "pixel"),
                    remoteName = obj.optString("remote_name", "Pixel Android"),
                    version = obj.optString("version", ""),
                    cliVersion = obj.optString("cli_version", ""),
                    batteryPct = if (obj.has("battery_pct") && !obj.isNull("battery_pct")) obj.optInt("battery_pct") else null,
                    charging = if (obj.has("charging") && !obj.isNull("charging")) obj.optBoolean("charging") else null,
                    tempC = if (obj.has("temp_c") && !obj.isNull("temp_c")) obj.optDouble("temp_c") else null,
                    powerProfile = obj.optString("power_profile", ""),
                    clusterEnabled = obj.optBoolean("cluster_enabled", false),
                    reposCount = obj.optInt("repos_count", 0),
                    bootstrapStaged = bootstrapStaged,
                )
            }
        }.getOrDefault(AgyLocalAndroidStatus(bootstrapStaged = bootstrapStaged))
    }

    suspend fun triggerCliUpdate(): Result<Boolean> = postJson("/api/update-cli", JSONObject())
    suspend fun triggerHeadlessUpdate(): Result<Boolean> = postJson("/api/update-headless", JSONObject())

    suspend fun updateSettings(clusterEnabled: Boolean? = null, powerSaveOnBattery: Boolean? = null): Result<Boolean> {
        val opts = JSONObject()
        if (clusterEnabled != null) opts.put("cluster_enabled", clusterEnabled)
        if (powerSaveOnBattery != null) opts.put("power_save_on_battery", powerSaveOnBattery)
        return postJson("/api/settings", JSONObject().put("addon_options", opts))
    }

    private suspend fun postJson(path: String, body: JSONObject): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}$path")
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Local AVF API $path HTTP ${resp.code}")
                val obj = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
                obj.optBoolean("ok", true)
            }
        }
    }

    companion object {
        const val DEFAULT_LOCAL_URL = "http://127.0.0.1:7681"
        const val AVF_TERMINAL_PACKAGE = "com.android.virtualization.terminal"
        const val AVF_TERMINAL_ACTIVITY = "com.android.virtualization.terminal.new2.ui.MainActivity"
        const val ANTIGRAVITY_APP_PACKAGE = "com.google.android.apps.antigravity"
        const val RELEASE_INSTALLER_URL =
            "https://github.com/FaserF/ha-agy-headless/releases/latest/download/agy-headless-android.sh"
        const val RELEASE_SHA256_URL = "$RELEASE_INSTALLER_URL.sha256"
        const val GUEST_RUN_COMMAND = "bash /mnt/shared/Download/.agy-bootstrap/run-guest.sh"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * Generates SHA-256 verified bootstrap artifacts and Shizuku zero-tap onboarding commands
 * for Android 17+ AVF Debian devices without Docker.
 */
object AgyAndroidBootstrapPlanner {
    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun verifySha256(bytes: ByteArray, sha256FileText: String): Boolean {
        val expected = sha256FileText.trim().split(Regex("\\s+")).firstOrNull()?.lowercase().orEmpty()
        if (expected.length != 64 || !expected.all { it in '0'..'9' || it in 'a'..'f' }) return false
        return sha256Hex(bytes).equals(expected, ignoreCase = true)
    }

    fun buildBootstrapEnv(
        haUrl: String,
        clusterToken: String,
        nodeId: String = "pixel-node",
        remoteName: String = "Pixel Android",
        clusterEnabled: Boolean = false,
    ): String = buildString {
        appendLine("AGY_RUNTIME_TARGET=\"android17_debian\"")
        appendLine("AGY_HA_URL=\"${escapeEnv(haUrl.trim().trimEnd('/'))}\"")
        appendLine("AGY_CLUSTER_TOKEN=\"${escapeEnv(clusterToken.trim())}\"")
        appendLine("AGY_NODE_ID=\"${escapeEnv(nodeId.trim())}\"")
        appendLine("AGY_REMOTE_NAME=\"${escapeEnv(remoteName.trim())}\"")
        appendLine("AGY_CLUSTER_ENABLED=\"${if (clusterEnabled) "true" else "false"}\"")
    }

    fun buildRunGuestScript(): String = """
        #!/usr/bin/env bash
        set -euo pipefail
        DIR="/mnt/shared/Download/.agy-bootstrap"
        if [ -f "${'$'}DIR/bootstrap.env" ]; then
          set -a
          . "${'$'}DIR/bootstrap.env"
          set +a
        fi
        bash "${'$'}DIR/agy-headless-android.sh" \
          --ha-url "${'$'}{AGY_HA_URL:-}" \
          --cluster-token "${'$'}{AGY_CLUSTER_TOKEN:-}" \
          --node-id "${'$'}{AGY_NODE_ID:-pixel-node}" < /dev/null
    """.trimIndent() + "\n"

    fun buildShizukuHostCommands(
        stageDir: String = "/sdcard/Download/.agy-bootstrap",
        haUrl: String,
        clusterToken: String,
        nodeId: String = "pixel-node",
    ): List<String> = listOf(
        "device_config set_sync_disabled_for_tests persistent",
        "device_config put activity_manager max_phantom_processes 2147483647",
        "dumpsys deviceidle whitelist +${AgyAndroidLocalClient.AVF_TERMINAL_PACKAGE}",
        "sh $stageDir/agy-headless-android.sh --json-logs --adb-bootstrap " +
            "--ha-url '${escapeSh(haUrl)}' --cluster-token '${escapeSh(clusterToken)}' --node-id '${escapeSh(nodeId)}' < /dev/null",
        "am start -n ${AgyAndroidLocalClient.AVF_TERMINAL_PACKAGE}/${AgyAndroidLocalClient.AVF_TERMINAL_ACTIVITY}",
    )

    private fun escapeEnv(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "")

    private fun escapeSh(value: String): String = value.replace("'", "'\"'\"'")
}
