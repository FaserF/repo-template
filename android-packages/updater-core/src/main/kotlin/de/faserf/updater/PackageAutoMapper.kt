// SPDX-License-Identifier: MIT
package de.faserf.updater

data class InstalledAppSummary(
    val packageName: String,
    val label: String,
    val versionName: String = "",
    val versionCode: Long = 0L,
)

/**
 * Intelligently maps a user-supplied GitHub/Forgejo repository or store slug
 * to an installed Android package without requiring manual package ID entry.
 */
object PackageAutoMapper {
    private val NON_ALNUM = Regex("""[^a-z0-9]+""")

    fun autoMatch(
        repoOrSlug: String,
        installedApps: List<InstalledAppSummary>,
        explicitPackageName: String = "",
    ): InstalledAppSummary? {
        val explicit = explicitPackageName.trim()
        if (explicit.isNotBlank()) {
            return installedApps.firstOrNull { it.packageName.equals(explicit, ignoreCase = true) }
        }
        val repoName = repoOrSlug.trim()
            .removeSuffix("/")
            .removeSuffix(".git")
            .substringAfterLast('/')
            .lowercase()
        val normalizedRepo = normalize(repoName)
        if (normalizedRepo.length < 3) return null

        // 1. Exact label or package suffix match
        installedApps.firstOrNull { app ->
            normalize(app.label) == normalizedRepo ||
                normalize(app.packageName.substringAfterLast('.')) == normalizedRepo
        }?.let { return it }

        // 2. Strong substring match on label or package name
        val repoTokens = repoName.split(NON_ALNUM).filter { it.length >= 3 }.toSet()
        return installedApps
            .map { app ->
                val normLabel = normalize(app.label)
                val normPkg = normalize(app.packageName)
                val score = when {
                    normLabel.contains(normalizedRepo) -> 90
                    normalizedRepo.contains(normLabel) && normLabel.length >= 4 -> 80
                    normPkg.contains(normalizedRepo) -> 75
                    else -> {
                        val pkgTokens = app.packageName.lowercase().split(NON_ALNUM).toSet()
                        val labelTokens = app.label.lowercase().split(NON_ALNUM).toSet()
                        val overlap = (pkgTokens + labelTokens).intersect(repoTokens).size
                        overlap * 25
                    }
                }
                app to score
            }
            .filter { it.second >= 50 }
            .maxByOrNull { it.second }
            ?.first
    }

    private fun normalize(raw: String): String = raw.lowercase().replace(NON_ALNUM, "")
}
