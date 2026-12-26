// SPDX-License-Identifier: MIT
package de.faserf.switchcraft

import org.json.JSONArray
import org.json.JSONObject

/**
 * Canonical JSON codec for SwitchCraft Web <-> Hub <-> Desktop <-> Android relay envelopes.
 * Tolerates legacy key aliases on parse and always emits canonical fields on serialize.
 */
object SwitchCraftRelayCodec {
    fun parseDetection(payload: JSONObject): RelayDetectionSpec? {
        val explicitType = payload.optString("type").trim().lowercase()
        val inferredTarget = payload.optString("target").trim()
        val type = explicitType.ifBlank {
            when {
                payload.optString("script").isNotBlank() -> "powershell"
                payload.optString("product_code").isNotBlank() || inferredTarget.startsWith("{") -> "msi"
                payload.optString("key_path").isNotBlank() ||
                    inferredTarget.startsWith("HKLM", true) ||
                    inferredTarget.startsWith("HKCU", true) -> "registry"
                else -> "file"
            }
        }
        return when (type) {
            "file" -> {
                val path = payload.optString("path").ifBlank { inferredTarget }.trim()
                if (path.isBlank()) null
                else RelayDetectionSpec.File(
                    path = path,
                    exactVersion = payload.optNullableString("exact_version"),
                    minVersion = payload.optNullableString("min_version"),
                )
            }
            "registry" -> {
                val rawKey = payload.optString("key_path").ifBlank { inferredTarget }.trim()
                if (rawKey.isBlank()) return null
                val (hive, keyPath) = splitHive(payload.optString("hive"), rawKey)
                val valueName = payload.optString("value_name").trim()
                RelayDetectionSpec.Registry(
                    hive = hive,
                    keyPath = keyPath,
                    valueName = valueName,
                    expectedValue = payload.optNullableString("expected_value"),
                    checkExistsOnly = payload.optBoolean("check_exists_only", valueName.isBlank()),
                )
            }
            "msi" -> {
                val code = payload.optString("product_code").ifBlank { inferredTarget }.trim()
                if (code.isBlank()) null else RelayDetectionSpec.Msi(code)
            }
            "powershell", "script" -> {
                val script = payload.optString("script").ifBlank { payload.optString("content") }.trim()
                if (script.isBlank()) null
                else RelayDetectionSpec.PowerShell(
                    script = script,
                    timeoutMillis = payload.optLong("timeout_ms", 15_000L).coerceIn(1_000L, 120_000L),
                )
            }
            else -> null
        }
    }

    fun toJson(spec: RelayDetectionSpec): JSONObject = when (spec) {
        is RelayDetectionSpec.File -> JSONObject()
            .put("type", "file")
            .put("path", spec.path)
            .apply {
                spec.exactVersion?.let { put("exact_version", it) }
                spec.minVersion?.let { put("min_version", it) }
            }
        is RelayDetectionSpec.Registry -> JSONObject()
            .put("type", "registry")
            .put("hive", spec.hive)
            .put("key_path", spec.keyPath)
            .put("value_name", spec.valueName)
            .put("check_exists_only", spec.checkExistsOnly)
            .apply { spec.expectedValue?.let { put("expected_value", it) } }
        is RelayDetectionSpec.Msi -> JSONObject()
            .put("type", "msi")
            .put("product_code", spec.productCode)
        is RelayDetectionSpec.PowerShell -> JSONObject()
            .put("type", "powershell")
            .put("script", spec.script)
            .put("timeout_ms", spec.timeoutMillis)
    }

    fun parseSign(payload: JSONObject): RelaySignSpec? {
        val scriptPath = payload.optString("script_path")
            .ifBlank { payload.optString("path") }
            .ifBlank { payload.optString("file_path") }
            .trim()
        if (scriptPath.isBlank()) return null
        return RelaySignSpec(
            scriptPath = scriptPath,
            certThumbprint = payload.optNullableString("cert_thumbprint"),
            certStore = payload.optString("cert_store", "CURRENT_USER").trim().uppercase(),
            pfxPath = payload.optNullableString("pfx_path"),
            pfxPassword = payload.optNullableString("pfx_password"),
            timestampUrl = payload.optNullableString("timestamp_url"),
        )
    }

    fun toJson(spec: RelaySignSpec): JSONObject = JSONObject()
        .put("script_path", spec.scriptPath)
        .put("cert_store", spec.certStore)
        .apply {
            spec.certThumbprint?.let { put("cert_thumbprint", it) }
            spec.pfxPath?.let { put("pfx_path", it) }
            spec.pfxPassword?.let { put("pfx_password", it) }
            spec.timestampUrl?.let { put("timestamp_url", it) }
        }

    fun parseWingetInstall(payload: JSONObject): RelayWingetInstallSpec? {
        val id = payload.optString("id")
            .ifBlank { payload.optString("package_id") }
            .trim()
        if (id.isBlank()) return null
        return RelayWingetInstallSpec(
            id = id,
            silent = payload.optBoolean("silent", true),
            scope = payload.optNullableString("scope"),
        )
    }

    fun parseWingetValidate(payload: JSONObject): RelayWingetValidateSpec? {
        val dir = payload.optString("manifest_dir")
            .ifBlank { payload.optString("manifest_path") }
            .ifBlank { payload.optString("path") }
            .trim()
        return if (dir.isBlank()) null else RelayWingetValidateSpec(dir)
    }

    fun parseBruteForce(payload: JSONObject): RelayBruteForceSpec? {
        val path = payload.optString("executable_path")
            .ifBlank { payload.optString("file_path") }
            .ifBlank { payload.optString("path") }
            .trim()
        if (path.isBlank()) return null
        return RelayBruteForceSpec(
            executablePath = path,
            perFlagTimeoutMillis = payload.optLong("per_flag_timeout_ms", 5_000L).coerceIn(500L, 30_000L),
        )
    }

    fun parseSandbox(payload: JSONObject): RelaySandboxSpec {
        val folders = buildList {
            val arr = payload.optJSONArray("mapped_folders") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val host = obj.optString("host_folder").trim()
                if (host.isNotBlank()) {
                    add(
                        RelaySandboxMappedFolder(
                            hostFolder = host,
                            sandboxFolder = obj.optNullableString("sandbox_folder"),
                            readOnly = obj.optBoolean("read_only", true),
                        ),
                    )
                }
            }
        }
        return RelaySandboxSpec(
            mappedFolders = folders,
            networking = payload.optBoolean("networking", false),
            vGpu = payload.optBoolean("vgpu", true),
            memoryInMb = if (payload.has("memory_in_mb") && !payload.isNull("memory_in_mb")) {
                payload.optInt("memory_in_mb").takeIf { it > 0 }
            } else {
                null
            },
            logonCommand = payload.optNullableString("logon_command"),
            outputPath = payload.optNullableString("output_path"),
        )
    }

    fun parseSap(payload: JSONObject): RelaySapSpec? {
        val exe = payload.optNullableString("executable_path")
        val cmd = payload.optString("command").trim().lowercase()
        val legacyPkg = payload.optNullableString("package_name")
        return when (cmd) {
            "create", "single_file", "sfu" -> {
                val src = payload.optString("source_server_dir").trim()
                val out = payload.optString("output_path").trim()
                if (src.isBlank() || out.isBlank()) return null
                val pkgs = parseStringArray(payload.optJSONArray("packages"))
                    .ifEmpty { legacyPkg?.let(::listOf).orEmpty() }
                RelaySapSpec.CreateSfu(src, out, pkgs, payload.optBoolean("silent", true), exe)
            }
            "merge", "update_server" -> {
                val src = payload.optString("source_update_dir").trim()
                val dst = payload.optString("target_server_dir").trim()
                if (src.isBlank() || dst.isBlank()) return null
                RelaySapSpec.MergeUpdates(src, dst, exe)
            }
            "list", "list_packages" -> {
                val dir = payload.optString("server_dir")
                    .ifBlank { payload.optString("source_server_dir") }
                    .trim()
                if (dir.isBlank()) null else RelaySapSpec.ListPackages(dir, exe)
            }
            else -> null
        }
    }

    /** Returns true ONLY when outer envelope and nested `result` object both report success. */
    fun unwrapRelaySuccess(envelope: JSONObject): Boolean {
        if (!envelope.optBoolean("ok", false)) return false
        val inner = envelope.optJSONObject("result") ?: return true
        return if (inner.has("ok")) inner.optBoolean("ok", false) else true
    }

    private fun splitHive(explicitHive: String, rawKey: String): Pair<String, String> {
        if (explicitHive.isNotBlank()) return normalizeHive(explicitHive) to rawKey
        val idx = rawKey.indexOf('\\')
        if (idx > 0) {
            val prefix = rawKey.substring(0, idx)
            if (prefix.startsWith("HK", true) || prefix.startsWith("HKEY_", true)) {
                return normalizeHive(prefix) to rawKey.substring(idx + 1)
            }
        }
        return "HKLM" to rawKey
    }

    private fun normalizeHive(raw: String): String = when (raw.trim().uppercase()) {
        "HKCU", "HKEY_CURRENT_USER", "CURRENT_USER" -> "HKCU"
        else -> "HKLM"
    }

    private fun parseStringArray(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotBlank()) add(item)
            }
        }
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (has(key) && !isNull(key)) optString(key).trim().takeIf { it.isNotBlank() } else null
}
