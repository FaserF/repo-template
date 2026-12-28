// SPDX-License-Identifier: MIT
package de.faserf.profiles

/**
 * Shared profile model and session state contract for Android TV, Phone,
 * Desktop, and Hub surfaces.
 */
data class Profile(
    val id: String,
    val name: String,
    val child: Boolean = false,
    val avatar: String? = null,
    val allowedApps: List<String> = emptyList(),
    val pinSalt: String? = null,
    val pinHash: String? = null,
    val wallpaperUri: String? = null,
    val appOrder: List<String> = emptyList(),
) {
    override fun toString(): String = "Profile(child=$child, protected=${pinHash != null})"
}

enum class ProfileStartup {
    Ask,
    ResumeLast,
}

data class ProfileSessionState(
    val authorizedProfileId: String? = null,
    val generation: Long = 0,
)
