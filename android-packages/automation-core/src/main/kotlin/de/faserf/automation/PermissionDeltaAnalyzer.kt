// SPDX-License-Identifier: MIT
package de.faserf.automation

/** Single runtime permission health entry shared between `automation-core` and `ecosystem-core`. */
data class PermissionHealthItem(
    val id: AutomationPermissionId,
    val granted: Boolean,
    val detail: String = "",
    val supportsTvAutoGrant: Boolean = false,
)

/** Aggregate snapshot of all inspected Phone/TV permissions. */
data class PermissionsHealthSnapshot(
    val items: List<PermissionHealthItem>,
    val isFullFleet: Boolean = false,
) {
    val grantedCount: Int get() = items.count { it.granted }
    val totalCount: Int get() = items.size
    val allHealthy: Boolean get() = items.all { it.granted }
    val requiredItems: List<PermissionHealthItem> get() = items.filterNot { it.id.isOptional }
    val requiredMissingCount: Int get() = requiredItems.count { !it.granted }
    val optionalMissingCount: Int get() = items.count { it.id.isOptional && !it.granted }
    val requiredHealthy: Boolean get() = requiredMissingCount == 0
}

/**
 * Result of comparing a live [PermissionsHealthSnapshot] against an app version transition
 * (`previousVersion -> currentVersion`) for the "App Updated" screen.
 */
data class PermissionDeltaReport(
    val newlyRequiredMissing: List<PermissionHealthItem>,
    val newlyRequiredGranted: List<PermissionHealthItem>,
    val otherMissingEssential: List<PermissionHealthItem>,
    val otherMissingOptional: List<PermissionHealthItem>,
) {
    val allMissing: List<PermissionHealthItem>
        get() = newlyRequiredMissing + otherMissingEssential + otherMissingOptional

    val newlyRequiredIds: Set<AutomationPermissionId>
        get() = (newlyRequiredMissing + newlyRequiredGranted).mapTo(linkedSetOf()) { it.id }

    val allHealthy: Boolean
        get() = allMissing.isEmpty()
}

/** Pure JVM-testable permission delta analyzer comparing `introducedInVersion` with upgrade range. */
object PermissionDeltaAnalyzer {
    private val VERSION_NUM_RE = Regex("""\d+""")

    fun analyzeUpdateDelta(
        snapshot: PermissionsHealthSnapshot,
        previousVersion: String?,
        currentVersion: String,
    ): PermissionDeltaReport {
        val prev = previousVersion?.trim()?.removePrefix("v")?.takeIf { it.isNotEmpty() }
        val cur = currentVersion.trim().removePrefix("v")

        val newlyMissing = mutableListOf<PermissionHealthItem>()
        val newlyGranted = mutableListOf<PermissionHealthItem>()
        val missingEssential = mutableListOf<PermissionHealthItem>()
        val missingOptional = mutableListOf<PermissionHealthItem>()

        for (item in snapshot.items) {
            val isNew = prev != null &&
                compareSemver(item.id.introducedInVersion, prev) > 0 &&
                compareSemver(item.id.introducedInVersion, cur) <= 0
            when {
                isNew && !item.granted -> newlyMissing.add(item)
                isNew && item.granted -> newlyGranted.add(item)
                !item.granted && item.id.isEssential -> missingEssential.add(item)
                !item.granted -> missingOptional.add(item)
            }
        }
        return PermissionDeltaReport(
            newlyRequiredMissing = newlyMissing,
            newlyRequiredGranted = newlyGranted,
            otherMissingEssential = missingEssential,
            otherMissingOptional = missingOptional,
        )
    }

    /** Compares dot-separated numeric semver prefixes (strips leading `v` and prerelease suffix). */
    fun compareSemver(a: String, b: String): Int {
        val pa = parseParts(a)
        val pb = parseParts(b)
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    private fun parseParts(raw: String): List<Int> {
        val core = raw.trim().removePrefix("v").substringBefore('-').substringBefore('+')
        return VERSION_NUM_RE.findAll(core).map { it.value.toIntOrNull() ?: 0 }.toList()
    }
}
