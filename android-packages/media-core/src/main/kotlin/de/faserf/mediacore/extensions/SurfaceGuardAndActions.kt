package de.faserf.mediacore.extensions

enum class ExtensionActionTier { NORMAL, CRITICAL }

enum class ProtectedSurface {
    HOME_CHROME,
    AUTH_VAULT,
    PAYMENT_SYSTEM,
    LAUNCHER_DOCK,
}

data class ExtensionUiPatch(
    val extensionId: String,
    val targetSurface: String,
    val tier: ExtensionActionTier = ExtensionActionTier.NORMAL,
    val userApprovedCritical: Boolean = false,
)

sealed interface SurfaceGuardVerdict {
    data object Allowed : SurfaceGuardVerdict
    data class Denied(val reason: String) : SurfaceGuardVerdict
}

/**
 * Prevents third-party/community QuickJS extensions from mutating protected launcher chrome,
 * auth vaults, or executing unapproved `CRITICAL` actions.
 */
object SurfaceGuard {
    private val protectedNames = ProtectedSurface.entries.map { it.name.lowercase() }.toSet()

    fun validate(patch: ExtensionUiPatch): SurfaceGuardVerdict {
        val norm = patch.targetSurface.trim().lowercase()
        if (norm in protectedNames) {
            return SurfaceGuardVerdict.Denied("Surface '${patch.targetSurface}' is protected from extension writes")
        }
        if (patch.tier == ExtensionActionTier.CRITICAL && !patch.userApprovedCritical) {
            return SurfaceGuardVerdict.Denied("CRITICAL action requires explicit user approval")
        }
        return SurfaceGuardVerdict.Allowed
    }
}
