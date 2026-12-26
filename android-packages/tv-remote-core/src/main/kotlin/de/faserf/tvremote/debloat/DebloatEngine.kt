// SPDX-License-Identifier: MIT
package de.faserf.tvremote.debloat

import de.faserf.tvremote.devices.TvKeyValueStore
import de.faserf.tvremote.transport.TvTransport

data class DebloatActionResult(
    val packageName: String,
    val commandExecuted: String,
    val succeeded: Boolean,
    val blockedReason: String? = null,
    val message: String = "",
)

data class ModelMatchResult(
    val exact: CatalogDeviceEntry?,
    val suggestions: List<CatalogDeviceEntry>,
)

/**
 * Safety Rule 1 Debloat Engine:
 * - Built-in/system apps are ONLY disabled via `pm disable-user --user 0 <pkg>` (NEVER uninstalled!).
 * - `pm uninstall --user 0 <pkg>` is ONLY allowed for confirmed user-installed (`-3`) apps.
 * - Protected packages from [ProtectedPackagesGuard] are unconditionally blocked.
 */
class DebloatEngine(
    private val guard: ProtectedPackagesGuard,
    private val history: TvHistoryAndRestore,
    private val store: TvKeyValueStore,
) {
    fun matchModel(
        catalog: List<CatalogDeviceEntry>,
        manufacturer: String,
        model: String,
        deviceCode: String,
    ): ModelMatchResult {
        val mfr = manufacturer.trim().lowercase()
        val mdl = model.trim().lowercase()
        val code = deviceCode.trim().lowercase()

        val exact = catalog.firstOrNull { entry ->
            entry.matchDevices.any { it.equals(code, ignoreCase = true) } ||
                entry.matchModels.any { it.equals(mdl, ignoreCase = true) }
        }
        val scored = catalog.map { entry ->
            var score = 0
            if (code.isNotEmpty() && entry.matchDevices.any { it.lowercase().contains(code) }) score += 5
            if (mdl.isNotEmpty() && entry.matchModels.any { it.lowercase().contains(mdl) }) score += 4
            if (mfr.isNotEmpty() && entry.matchManufacturers.any { it.lowercase() == mfr }) score += 3
            if (mfr.isNotEmpty() && entry.name.lowercase().contains(mfr)) score += 1
            entry to score
        }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }

        return ModelMatchResult(exact = exact, suggestions = scored.take(12))
    }

    suspend fun listUserInstalledPackages(transport: TvTransport): Result<Set<String>> =
        transport.shell("pm list packages -3").map { res -> parsePackageLines(res.stdout) }

    suspend fun listDisabledPackages(transport: TvTransport): Result<Set<String>> =
        transport.shell("pm list packages -d").map { res -> parsePackageLines(res.stdout) }

    /**
     * Disables a single package using `pm disable-user --user 0`.
     * Always snapshots pre-existing disabled packages before the very first mutation on [tvId].
     */
    suspend fun disablePackage(
        tvId: String,
        transport: TvTransport,
        packageName: String,
        label: String = packageName,
        isSystemPackage: Boolean = true,
    ): DebloatActionResult {
        val pkg = packageName.trim()
        if (guard.isProtected(pkg)) {
            val reason = guard.protectionReason(pkg) ?: "protected"
            return DebloatActionResult(pkg, "", false, blockedReason = reason, message = "Protected package ($reason).")
        }
        history.ensureShippedSnapshot(tvId, transport)
        val cmd = buildDisableCommand(pkg)
        val res = transport.shell(cmd)
        val ok = res.isSuccess && res.getOrNull()?.combined?.contains("disabled", ignoreCase = true) == true
        if (ok) {
            history.recordAction(tvId, HistoryActionType.DISABLE, pkg, label)
        }
        return DebloatActionResult(
            packageName = pkg,
            commandExecuted = cmd,
            succeeded = ok,
            message = res.getOrNull()?.combined ?: res.exceptionOrNull()?.message.orEmpty(),
        )
    }

    /**
     * Uninstalls ONLY confirmed user-installed (`-3`) packages. Built-in apps are strictly rejected
     * and redirected toward [disablePackage] to uphold Safety Rule 1.
     */
    suspend fun uninstallUserPackage(
        tvId: String,
        transport: TvTransport,
        packageName: String,
        userPackages: Set<String>,
        confirmedByUser: Boolean,
        label: String = packageName,
    ): DebloatActionResult {
        val pkg = packageName.trim()
        if (guard.isProtected(pkg)) {
            val reason = guard.protectionReason(pkg) ?: "protected"
            return DebloatActionResult(pkg, "", false, blockedReason = reason, message = "Protected package ($reason).")
        }
        if (!userPackages.contains(pkg)) {
            return DebloatActionResult(
                packageName = pkg,
                commandExecuted = "",
                succeeded = false,
                blockedReason = "system_app_uninstall_forbidden",
                message = "Built-in apps can only be disabled with 'pm disable-user --user 0', never uninstalled.",
            )
        }
        if (!confirmedByUser) {
            return DebloatActionResult(
                packageName = pkg,
                commandExecuted = "",
                succeeded = false,
                blockedReason = "confirmation_required",
                message = "Explicit user confirmation required to uninstall user app $pkg.",
            )
        }
        val cmd = "pm uninstall $pkg"
        val res = transport.shell(cmd)
        val ok = res.isSuccess && res.getOrNull()?.combined?.contains("Success", ignoreCase = true) == true
        if (ok) {
            history.recordAction(tvId, HistoryActionType.UNINSTALL_USER_APP, pkg, label)
        }
        return DebloatActionResult(pkg, cmd, ok, message = res.getOrNull()?.combined ?: res.exceptionOrNull()?.message.orEmpty())
    }

    /** Batch disables non-hidden, unprotected packages with progress reporting and cancellation. */
    suspend fun disableBatch(
        tvId: String,
        transport: TvTransport,
        entries: List<DebloatAppEntry>,
        isCancelled: () -> Boolean = { false },
        onProgress: (completed: Int, total: Int, current: String) -> Unit = { _, _, _ -> },
    ): List<DebloatActionResult> {
        val hidden = getSeenGroupHidden(tvId)
        val queue = entries.filterNot { it.group in hidden }
        val results = mutableListOf<DebloatActionResult>()
        queue.forEachIndexed { idx, app ->
            if (isCancelled()) return results
            onProgress(idx, queue.size, app.packageName)
            results.add(disablePackage(tvId, transport, app.packageName, app.label))
        }
        onProgress(queue.size, queue.size, "")
        return results
    }

    suspend fun enablePackage(
        tvId: String,
        transport: TvTransport,
        packageName: String,
        label: String = packageName,
    ): DebloatActionResult {
        val pkg = packageName.trim()
        val cmd = "pm enable --user 0 $pkg"
        val res = transport.shell(cmd)
        val ok = res.isSuccess && res.getOrNull()?.combined?.contains("enabled", ignoreCase = true) == true
        if (ok) {
            history.recordAction(tvId, HistoryActionType.ENABLE, pkg, label)
        }
        return DebloatActionResult(pkg, cmd, ok, message = res.getOrNull()?.combined ?: res.exceptionOrNull()?.message.orEmpty())
    }

    fun getSeenGroupHidden(tvId: String): Set<String> =
        store.getString("$SEEN_BOOK_PREFIX$tvId", "")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun setGroupHidden(tvId: String, groupName: String, hidden: Boolean) {
        val set = getSeenGroupHidden(tvId).toMutableSet()
        if (hidden) set.add(groupName.trim()) else set.remove(groupName.trim())
        store.putString("$SEEN_BOOK_PREFIX$tvId", set.joinToString(","))
    }

    companion object {
        private const val SEEN_BOOK_PREFIX = "debloat_seen_groups_v1_"

        fun buildDisableCommand(packageName: String): String =
            "pm disable-user --user 0 ${packageName.trim()}"

        fun parsePackageLines(output: String): Set<String> =
            output.lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("package:") }
                .map { it.removePrefix("package:").trim() }
                .filter { it.isNotEmpty() }
                .toSet()
    }
}
