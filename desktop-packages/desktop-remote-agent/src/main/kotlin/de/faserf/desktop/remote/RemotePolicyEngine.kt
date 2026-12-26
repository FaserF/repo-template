// SPDX-License-Identifier: MIT
package de.faserf.desktop.remote

import org.json.JSONArray
import org.json.JSONObject
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.ArrayDeque

/**
 * Risk tier governing desktop remote actions exposed via MCP and Companion v2.
 */
enum class RemoteTier {
    TIER_0_READ,
    TIER_1_INTERACTIVE,
    TIER_2_PRIVILEGED,
}

/**
 * Approval policy enforced per [RemoteTier] before any remote action executes.
 */
enum class ApprovalMode {
    DISABLED,
    LOCAL_PROMPT,
    PAIRED_TOKEN,
    TELEGRAM_APPROVAL,
}

data class TierPolicy(
    val enabled: Boolean,
    val approvalMode: ApprovalMode,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("enabled", enabled)
        .put("approvalMode", approvalMode.name)

    companion object {
        fun fromJson(obj: JSONObject, default: TierPolicy): TierPolicy {
            val enabled = if (obj.has("enabled")) obj.optBoolean("enabled", default.enabled) else default.enabled
            val modeRaw = obj.optString("approvalMode", default.approvalMode.name)
            val mode = ApprovalMode.entries.firstOrNull { it.name == modeRaw } ?: default.approvalMode
            return TierPolicy(enabled = enabled, approvalMode = mode)
        }
    }
}

data class RemotePolicyConfig(
    val enabled: Boolean = true,
    val tier0: TierPolicy = TierPolicy(enabled = true, approvalMode = ApprovalMode.PAIRED_TOKEN),
    val tier1: TierPolicy = TierPolicy(enabled = true, approvalMode = ApprovalMode.PAIRED_TOKEN),
    val tier2: TierPolicy = TierPolicy(enabled = true, approvalMode = ApprovalMode.TELEGRAM_APPROVAL),
    val allowedPaths: List<String> = emptyList(),
    val maxShellTimeoutSeconds: Int = DEFAULT_MAX_SHELL_TIMEOUT_SECONDS,
    val defaultMcpPort: Int = DEFAULT_MCP_PORT,
) {
    fun policyFor(tier: RemoteTier): TierPolicy = when (tier) {
        RemoteTier.TIER_0_READ -> tier0
        RemoteTier.TIER_1_INTERACTIVE -> tier1
        RemoteTier.TIER_2_PRIVILEGED -> tier2
    }

    fun toJson(): JSONObject = JSONObject()
        .put("enabled", enabled)
        .put("tier0", tier0.toJson())
        .put("tier1", tier1.toJson())
        .put("tier2", tier2.toJson())
        .put("allowedPaths", JSONArray(allowedPaths))
        .put("maxShellTimeoutSeconds", maxShellTimeoutSeconds)
        .put("defaultMcpPort", defaultMcpPort)

    companion object {
        const val DEFAULT_MAX_SHELL_TIMEOUT_SECONDS = 60
        const val DEFAULT_MCP_PORT = 8000

        fun fromJson(obj: JSONObject, base: RemotePolicyConfig = RemotePolicyConfig()): RemotePolicyConfig {
            val paths = if (obj.has("allowedPaths")) {
                val arr = obj.optJSONArray("allowedPaths") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val value = arr.optString(i, "").trim()
                        if (value.isNotEmpty()) add(value)
                    }
                }
            } else {
                base.allowedPaths
            }
            val timeout = obj.optInt("maxShellTimeoutSeconds", base.maxShellTimeoutSeconds).coerceIn(1, 600)
            val port = obj.optInt("defaultMcpPort", base.defaultMcpPort).coerceIn(1, 65535)
            return RemotePolicyConfig(
                enabled = if (obj.has("enabled")) obj.optBoolean("enabled", base.enabled) else base.enabled,
                tier0 = obj.optJSONObject("tier0")?.let { TierPolicy.fromJson(it, base.tier0) } ?: base.tier0,
                tier1 = obj.optJSONObject("tier1")?.let { TierPolicy.fromJson(it, base.tier1) } ?: base.tier1,
                tier2 = obj.optJSONObject("tier2")?.let { TierPolicy.fromJson(it, base.tier2) } ?: base.tier2,
                allowedPaths = paths,
                maxShellTimeoutSeconds = timeout,
                defaultMcpPort = port,
            )
        }
    }
}

data class RemoteAuditEntry(
    val timestampIso: String,
    val caller: String,
    val tier: RemoteTier,
    val action: String,
    val allowed: Boolean,
    val reason: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("timestampIso", timestampIso)
        .put("caller", caller)
        .put("tier", tier.name)
        .put("action", action)
        .put("allowed", allowed)
        .put("reason", reason)
}

data class PolicyDecision(
    val allowed: Boolean,
    val reason: String,
    val entry: RemoteAuditEntry,
)

/**
 * Thread-safe 3-tier remote control policy engine with a bounded ring-buffer audit log.
 */
class RemotePolicyEngine(
    initialConfig: RemotePolicyConfig = RemotePolicyConfig(),
    private val clock: () -> Instant = Instant::now,
    private val maxAuditEntries: Int = MAX_AUDIT_ENTRIES,
) {
    @Volatile
    var config: RemotePolicyConfig = initialConfig
        private set

    private val auditBuffer = ArrayDeque<RemoteAuditEntry>(maxAuditEntries.coerceAtLeast(1))
    private val auditLock = Any()

    fun updateConfig(newConfig: RemotePolicyConfig) {
        config = newConfig
    }

    fun evaluate(
        caller: String,
        tier: RemoteTier,
        action: String,
        telegramApproved: Boolean = false,
        localApprovalHook: ((caller: String, tier: RemoteTier, action: String) -> Boolean)? = null,
    ): PolicyDecision {
        val cfg = config
        val tierPolicy = cfg.policyFor(tier)
        val (allowed, reason) = when {
            !cfg.enabled -> false to "kill_switch_disabled"
            !tierPolicy.enabled -> false to "tier_disabled"
            else -> when (tierPolicy.approvalMode) {
                ApprovalMode.DISABLED -> false to "approval_mode_disabled"
                ApprovalMode.PAIRED_TOKEN -> true to "paired_token_allowed"
                ApprovalMode.LOCAL_PROMPT -> {
                    when {
                        localApprovalHook == null -> false to "local_prompt_unavailable"
                        runCatching { localApprovalHook(caller, tier, action) }.getOrDefault(false) ->
                            true to "local_prompt_approved"
                        else -> false to "local_prompt_denied"
                    }
                }
                ApprovalMode.TELEGRAM_APPROVAL -> {
                    if (telegramApproved) true to "telegram_approved" else false to "telegram_approval_required"
                }
            }
        }
        val entry = RemoteAuditEntry(
            timestampIso = clock().toString(),
            caller = caller.ifBlank { "unknown" },
            tier = tier,
            action = action,
            allowed = allowed,
            reason = reason,
        )
        recordAudit(entry)
        return PolicyDecision(allowed = allowed, reason = reason, entry = entry)
    }

    fun auditLog(limit: Int = maxAuditEntries): List<RemoteAuditEntry> = synchronized(auditLock) {
        val capped = limit.coerceIn(0, auditBuffer.size)
        if (capped == 0) emptyList() else auditBuffer.toList().takeLast(capped)
    }

    fun clearAuditLog() {
        synchronized(auditLock) { auditBuffer.clear() }
    }

    fun resolveAllowedPath(rawPath: String): Path = resolveAllowedPath(rawPath, config.allowedPaths)

    private fun recordAudit(entry: RemoteAuditEntry) {
        val cap = maxAuditEntries.coerceAtLeast(1)
        synchronized(auditLock) {
            while (auditBuffer.size >= cap) {
                auditBuffer.removeFirst()
            }
            auditBuffer.addLast(entry)
        }
    }

    companion object {
        const val MAX_AUDIT_ENTRIES = 200

        /**
         * Normalizes [rawPath] and enforces [allowedPaths] confinement when non-empty.
         * Guards against null bytes, `..` traversal, and symlink escapes outside allowed roots.
         */
        fun resolveAllowedPath(rawPath: String, allowedPaths: List<String>): Path {
            if (rawPath.isBlank()) throw IllegalArgumentException("Path must not be blank")
            if ('\u0000' in rawPath) throw SecurityException("Null byte rejected in path")
            val normalized = Path.of(rawPath).toAbsolutePath().normalize()
            if (allowedPaths.isEmpty()) return normalized

            val candidateReal = resolveNearestRealPath(normalized)
            val permitted = allowedPaths.any { rootRaw ->
                if (rootRaw.isBlank() || '\u0000' in rootRaw) return@any false
                val root = Path.of(rootRaw).toAbsolutePath().normalize()
                val rootReal = resolveNearestRealPath(root)
                normalized.startsWith(root) && candidateReal.startsWith(rootReal)
            }
            if (!permitted) {
                throw SecurityException("Path outside allowed roots: $normalized")
            }
            return normalized
        }

        private fun resolveNearestRealPath(path: Path): Path {
            var cursor: Path? = path
            val missingSegments = ArrayDeque<Path>()
            while (cursor != null && !Files.exists(cursor)) {
                cursor.fileName?.let { missingSegments.addFirst(it) }
                cursor = cursor.parent
            }
            var resolved = if (cursor != null) {
                runCatching { cursor.toRealPath() }.getOrElse { cursor }
            } else {
                path
            }
            while (missingSegments.isNotEmpty()) {
                resolved = resolved.resolve(missingSegments.removeFirst())
            }
            return resolved.normalize()
        }
    }
}
