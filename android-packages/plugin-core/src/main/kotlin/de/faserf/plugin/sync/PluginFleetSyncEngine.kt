// SPDX-License-Identifier: MIT
package de.faserf.plugin.sync

import de.faserf.network.FaserfHttpPool

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Category of plugin synchronized across fleet devices. */
enum class PluginSyncKind(val wireName: String) {
    BUILTIN("builtin"),
    GITHUB("github"),
    AI_BUNDLE("ai_bundle"),
    AUDIO_EXTENSION("audio_extension"),
    ;

    companion object {
        fun fromWire(raw: String?): PluginSyncKind =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: GITHUB
    }
}

/** Deterministic reconciliation action emitted by [PluginFleetSyncEngine.reconcile]. */
enum class SyncActionType {
    NO_OP,
    INSTALL_FROM_REMOTE,
    UPGRADE_FROM_REMOTE,
    AWAIT_PERMISSION_APPROVAL,
    UNINSTALL_FROM_REMOTE,
    PUSH_LOCAL,
    PROPAGATE_APPROVAL,
    UPDATE_STATE_FROM_REMOTE,
}

/**
 * Minimal SemVer 2.0.0 comparator (handles optional leading `v`, numeric major/minor/patch,
 * and pre-release precedence where stable releases outrank pre-releases).
 */
object SemVer {
    private data class Parsed(val core: List<Int>, val preRelease: List<String>)

    fun compare(a: String, b: String): Int {
        val pa = parse(a)
        val pb = parse(b)
        val maxCore = maxOf(pa.core.size, pb.core.size)
        for (i in 0 until maxCore) {
            val av = pa.core.getOrElse(i) { 0 }
            val bv = pb.core.getOrElse(i) { 0 }
            if (av != bv) return av.compareTo(bv)
        }
        return when {
            pa.preRelease.isEmpty() && pb.preRelease.isEmpty() -> 0
            pa.preRelease.isEmpty() -> 1
            pb.preRelease.isEmpty() -> -1
            else -> comparePreRelease(pa.preRelease, pb.preRelease)
        }
    }

    private fun parse(raw: String): Parsed {
        val clean = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+')
        val mainAndPre = clean.split('-', limit = 2)
        val core = mainAndPre[0].split('.').map { it.toIntOrNull() ?: 0 }
        val pre = if (mainAndPre.size > 1 && mainAndPre[1].isNotBlank()) mainAndPre[1].split('.') else emptyList()
        return Parsed(core, pre)
    }

    private fun comparePreRelease(a: List<String>, b: List<String>): Int {
        val count = minOf(a.size, b.size)
        for (i in 0 until count) {
            val ai = a[i].toIntOrNull()
            val bi = b[i].toIntOrNull()
            val cmp = when {
                ai != null && bi != null -> ai.compareTo(bi)
                ai != null -> -1
                bi != null -> 1
                else -> a[i].compareTo(b[i])
            }
            if (cmp != 0) return cmp
        }
        return a.size.compareTo(b.size)
    }
}

/** Single plugin state entry inside a fleet sync ledger. */
data class PluginSyncRecord(
    val slug: String,
    val kind: PluginSyncKind,
    val version: String,
    val installed: Boolean = true,
    val enabled: Boolean = true,
    val platformOverrides: Map<String, Boolean> = emptyMap(),
    val sourceUrl: String = "",
    val approvedDomains: Set<String> = emptySet(),
    val requestedDomains: Set<String> = approvedDomains,
    val permissionApprovalToken: String? = null,
    val encryptedSecrets: String? = null,
    val updatedAtEpochMs: Long = 0L,
    val deletedAtEpochMs: Long? = null,
    val deviceId: String = "",
    val checksumSha256: String? = null,
) {
    /** Effective timestamp used for LWW Tombstone-vs-Install ordering. */
    val effectiveEventTimeMs: Long
        get() = if (!installed) deletedAtEpochMs ?: updatedAtEpochMs else updatedAtEpochMs

    fun toJson(): JSONObject = JSONObject().apply {
        put("slug", slug)
        put("kind", kind.wireName)
        put("version", version)
        put("installed", installed)
        put("enabled", enabled)
        put("platform_overrides", JSONObject().apply {
            platformOverrides.forEach { (k, v) -> put(k, v) }
        })
        put("source_url", sourceUrl)
        put("approved_domains", JSONArray(approvedDomains.sorted()))
        put("requested_domains", JSONArray(requestedDomains.sorted()))
        permissionApprovalToken?.let { put("permission_approval_token", it) }
        encryptedSecrets?.let { put("encrypted_secrets", it) }
        put("updated_at_epoch_ms", updatedAtEpochMs)
        deletedAtEpochMs?.let { put("deleted_at_epoch_ms", it) }
        put("device_id", deviceId)
        checksumSha256?.let { put("checksum_sha256", it) }
    }

    companion object {
        fun fromJson(obj: JSONObject): PluginSyncRecord = PluginSyncRecord(
            slug = obj.getString("slug"),
            kind = PluginSyncKind.fromWire(obj.optString("kind")),
            version = obj.optString("version", "0.0.0"),
            installed = obj.optBoolean("installed", true),
            enabled = obj.optBoolean("enabled", true),
            platformOverrides = obj.optJSONObject("platform_overrides").toBoolMap(),
            sourceUrl = obj.optString("source_url", ""),
            approvedDomains = obj.optJSONArray("approved_domains").toDomainSet(),
            requestedDomains = obj.optJSONArray("requested_domains").toDomainSet(),
            permissionApprovalToken = obj.optString("permission_approval_token").ifBlank { null },
            encryptedSecrets = obj.optString("encrypted_secrets").ifBlank { null },
            updatedAtEpochMs = obj.optLong("updated_at_epoch_ms", 0L),
            deletedAtEpochMs = if (obj.has("deleted_at_epoch_ms") && !obj.isNull("deleted_at_epoch_ms")) {
                obj.optLong("deleted_at_epoch_ms")
            } else null,
            deviceId = obj.optString("device_id", ""),
            checksumSha256 = obj.optString("checksum_sha256").ifBlank { null },
        )

        private fun JSONArray?.toDomainSet(): Set<String> {
            if (this == null) return emptySet()
            return buildSet {
                for (i in 0 until length()) {
                    optString(i).trim().lowercase().takeIf { it.isNotEmpty() }?.let(::add)
                }
            }
        }

        private fun JSONObject?.toBoolMap(): Map<String, Boolean> {
            if (this == null) return emptyMap()
            val out = LinkedHashMap<String, Boolean>()
            for (k in keys()) {
                val key = k.trim().lowercase()
                if (key.isNotEmpty()) out[key] = optBoolean(k)
            }
            return out
        }
    }
}

/** Fleet-wide plugin sync ledger exchanged via `/api/v1/launcher/plugins/sync`. */
data class PluginSyncLedger(
    val schemaVersion: Int = 1,
    val updatedAtEpochMs: Long = 0L,
    val records: Map<String, PluginSyncRecord> = emptyMap(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("schema_version", schemaVersion)
        put("updated_at_epoch_ms", updatedAtEpochMs)
        put("records", JSONArray(records.values.sortedBy { it.slug }.map { it.toJson() }))
    }

    companion object {
        fun fromJson(obj: JSONObject): PluginSyncLedger {
            val arr = obj.optJSONArray("records") ?: JSONArray()
            val map = LinkedHashMap<String, PluginSyncRecord>()
            for (i in 0 until arr.length()) {
                val rec = arr.optJSONObject(i)?.let(PluginSyncRecord::fromJson) ?: continue
                map[rec.slug] = rec
            }
            return PluginSyncLedger(
                schemaVersion = obj.optInt("schema_version", 1),
                updatedAtEpochMs = obj.optLong("updated_at_epoch_ms", 0L),
                records = map,
            )
        }
    }
}

/** Outcome of reconciling one plugin slug between local and remote ledgers. */
data class SyncDecision(
    val slug: String,
    val action: SyncActionType,
    val targetRecord: PluginSyncRecord? = null,
    val addedDomains: Set<String> = emptySet(),
    val reason: String = "",
)

/**
 * Deterministic bidirectional plugin sync engine + OkHttp client for
 * `GET/POST /api/v1/launcher/plugins/sync`.
 */
class PluginFleetSyncEngine(
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {
    /**
     * Reconciles [local] and [remote] ledgers deterministically:
     * - Tombstone vs Install uses Last-Write-Wins on `effectiveEventTimeMs`.
     * - When both sides are installed, the highest SemVer always wins.
     * - Upgrades auto-apply when `newDomains - approvedDomains` is empty, or when a
     *   permission approval token covering the new domains is already present.
     * - Otherwise the upgrade escalates once (`AWAIT_PERMISSION_APPROVAL`) until approved.
     */
    fun reconcile(local: PluginSyncLedger, remote: PluginSyncLedger): List<SyncDecision> {
        val allSlugs = (local.records.keys + remote.records.keys).sorted()
        return allSlugs.map { slug -> reconcileSlug(slug, local.records[slug], remote.records[slug]) }
    }

    private fun reconcileSlug(
        slug: String,
        local: PluginSyncRecord?,
        remote: PluginSyncRecord?,
    ): SyncDecision {
        if (local != null && remote == null) {
            return SyncDecision(slug, SyncActionType.PUSH_LOCAL, local, reason = "Only present locally")
        }
        if (local == null && remote != null) {
            return if (remote.installed) {
                SyncDecision(slug, SyncActionType.INSTALL_FROM_REMOTE, remote, reason = "Installed on remote fleet")
            } else {
                SyncDecision(slug, SyncActionType.NO_OP, remote, reason = "Remote tombstone for absent plugin")
            }
        }
        val loc = local!!
        val rem = remote!!

        // Tombstone vs Install LWW
        if (loc.installed != rem.installed) {
            return if (rem.effectiveEventTimeMs >= loc.effectiveEventTimeMs) {
                if (!rem.installed) {
                    SyncDecision(slug, SyncActionType.UNINSTALL_FROM_REMOTE, rem, reason = "Remote tombstone is newer")
                } else {
                    SyncDecision(slug, SyncActionType.INSTALL_FROM_REMOTE, rem, reason = "Remote reinstall is newer")
                }
            } else {
                SyncDecision(slug, SyncActionType.PUSH_LOCAL, loc, reason = "Local state transition is newer")
            }
        }

        // Both tombstones
        if (!loc.installed && !rem.installed) {
            return if (loc.effectiveEventTimeMs > rem.effectiveEventTimeMs) {
                SyncDecision(slug, SyncActionType.PUSH_LOCAL, loc, reason = "Local tombstone is newer")
            } else {
                SyncDecision(slug, SyncActionType.NO_OP, rem, reason = "Tombstone already synced")
            }
        }

        // Both installed: highest SemVer ALWAYS wins
        val verCmp = SemVer.compare(rem.version, loc.version)
        if (verCmp > 0) {
            return evaluateUpgrade(slug, loc, rem)
        }
        if (verCmp < 0) {
            return SyncDecision(slug, SyncActionType.PUSH_LOCAL, loc, reason = "Local SemVer ${loc.version} > ${rem.version}")
        }

        // Same SemVer: check permission approval propagation first, then LWW metadata
        val localApproved = loc.approvedDomains.normalizeDomains()
        val remoteApproved = rem.approvedDomains.normalizeDomains()
        val localHasApproval = !loc.permissionApprovalToken.isNullOrBlank() && !remoteApproved.containsAll(localApproved)
        val remoteHasApproval = !rem.permissionApprovalToken.isNullOrBlank() && !localApproved.containsAll(remoteApproved)
        return when {
            remoteHasApproval || (!rem.permissionApprovalToken.isNullOrBlank() && loc.permissionApprovalToken.isNullOrBlank()) ->
                SyncDecision(slug, SyncActionType.PROPAGATE_APPROVAL, rem, reason = "Apply remote permission approval")
            localHasApproval || (!loc.permissionApprovalToken.isNullOrBlank() && rem.permissionApprovalToken.isNullOrBlank()) ->
                SyncDecision(slug, SyncActionType.PUSH_LOCAL, loc, reason = "Propagate local permission approval")
            loc.updatedAtEpochMs > rem.updatedAtEpochMs ->
                SyncDecision(slug, SyncActionType.PUSH_LOCAL, loc, reason = "Local metadata is newer")
            rem.updatedAtEpochMs > loc.updatedAtEpochMs &&
                (rem.enabled != loc.enabled || rem.platformOverrides != loc.platformOverrides) ->
                SyncDecision(
                    slug,
                    SyncActionType.UPDATE_STATE_FROM_REMOTE,
                    rem,
                    reason = "Remote enabled/platformOverrides state is newer",
                )
            else -> SyncDecision(slug, SyncActionType.NO_OP, rem, reason = "Already in sync")
        }
    }

    private fun evaluateUpgrade(slug: String, loc: PluginSyncRecord, rem: PluginSyncRecord): SyncDecision {
        val localApproved = loc.approvedDomains.normalizeDomains()
        val remoteApproved = rem.approvedDomains.normalizeDomains()
        val incomingDomains = (rem.requestedDomains.normalizeDomains() + remoteApproved)
        val newDomains = incomingDomains - localApproved
        val mergedEnabled = if (rem.updatedAtEpochMs >= loc.updatedAtEpochMs) rem.enabled else loc.enabled
        val mergedOverrides = if (rem.updatedAtEpochMs >= loc.updatedAtEpochMs) {
            rem.platformOverrides
        } else {
            loc.platformOverrides
        }

        if (newDomains.isEmpty()) {
            return SyncDecision(
                slug,
                SyncActionType.UPGRADE_FROM_REMOTE,
                rem.copy(
                    approvedDomains = localApproved,
                    enabled = mergedEnabled,
                    platformOverrides = mergedOverrides,
                ),
                reason = "Auto-upgrade ${loc.version} -> ${rem.version} (no new domains)",
            )
        }
        val approvedByToken = !rem.permissionApprovalToken.isNullOrBlank() && remoteApproved.containsAll(newDomains)
        return if (approvedByToken) {
            SyncDecision(
                slug,
                SyncActionType.UPGRADE_FROM_REMOTE,
                rem.copy(
                    approvedDomains = localApproved + remoteApproved,
                    enabled = mergedEnabled,
                    platformOverrides = mergedOverrides,
                ),
                addedDomains = newDomains,
                reason = "Auto-upgrade ${loc.version} -> ${rem.version} with fleet approval token",
            )
        } else {
            SyncDecision(
                slug,
                SyncActionType.AWAIT_PERMISSION_APPROVAL,
                rem,
                addedDomains = newDomains,
                reason = "Upgrade ${loc.version} -> ${rem.version} requests new domains",
            )
        }
    }

    /**
     * Fetches the remote fleet ledger from `GET {baseUrl}/api/v1/launcher/plugins/sync`.
     */
    suspend fun fetchRemoteLedger(baseUrl: String, bearerToken: String): Result<PluginSyncLedger> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(bearerToken.isNotBlank()) { "Bearer token must not be blank" }
                val url = "${baseUrl.trimEnd('/')}$SYNC_PATH"
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer ${bearerToken.trim()}")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("Sync GET HTTP ${resp.code}")
                    PluginSyncLedger.fromJson(JSONObject(resp.body?.string().orEmpty()))
                }
            }
        }

    /**
     * Pushes a merged ledger to `POST {baseUrl}/api/v1/launcher/plugins/sync`.
     */
    suspend fun pushLedger(
        baseUrl: String,
        bearerToken: String,
        ledger: PluginSyncLedger,
    ): Result<PluginSyncLedger> = withContext(Dispatchers.IO) {
        runCatching {
            require(bearerToken.isNotBlank()) { "Bearer token must not be blank" }
            val url = "${baseUrl.trimEnd('/')}$SYNC_PATH"
            val body = ledger.toJson().toString().toRequestBody(JSON_MEDIA_TYPE)
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("Authorization", "Bearer ${bearerToken.trim()}")
                .post(body)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Sync POST HTTP ${resp.code}")
                val text = resp.body?.string().orEmpty()
                if (text.isBlank()) ledger else PluginSyncLedger.fromJson(JSONObject(text))
            }
        }
    }

    private fun Set<String>.normalizeDomains(): Set<String> =
        map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

    companion object {
        const val SYNC_PATH = "/api/v1/launcher/plugins/sync"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private fun defaultHttpClient(): OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 10_000L, readTimeoutMs = 15_000L)
    }
}
