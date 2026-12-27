// SPDX-License-Identifier: MIT
package de.faserf.tvshell

/** Canonical Google-TV-style Smart First-Run Setup (OOBE) steps. */
enum class TvOobeStep(val index: Int, val titleEn: String, val titleDe: String) {
    PAIRING_REMOTE(0, "Pair Remote or Phone", "Fernbedienung oder Smartphone koppeln"),
    LANGUAGE(1, "Language & Region", "Sprache & Region"),
    NETWORK(2, "Network Connection", "Netzwerkverbindung"),
    HUB_AND_HA(3, "Connect Hub & Home Assistant", "Hub & Home Assistant verbinden"),
    DISPLAY_AUDIO(4, "Display & Audio Check", "Bild- & Ton-Check"),
    DONE(5, "Ready", "Bereit"),
    ;

    fun localizedTitle(language: String): String =
        if (language.lowercase().startsWith("de")) titleDe else titleEn
}

/** Live readiness signals tracked during OOBE to support zero-input Bluetooth/HA/Phone setup. */
data class TvOobeReadiness(
    val bluetoothPairedCount: Int = 0,
    val bluetoothBeaconActive: Boolean = false,
    val phoneRemoteConnected: Boolean = false,
    val companionServerPort: Int = 8765,
    val homeAssistantConnected: Boolean = false,
    val hubConnected: Boolean = false,
    val ethernetConnected: Boolean = false,
    val wifiConnected: Boolean = false,
    val bootstrapProvisioned: Boolean = false,
    val hdmiConnected: Boolean = false,
) {
    val hasAnyRemoteInput: Boolean
        get() = bluetoothPairedCount > 0 || phoneRemoteConnected || homeAssistantConnected

    val isOnline: Boolean
        get() = ethernetConnected || wifiConnected
}

/** Pure state machine driving OOBE step progression with safe auto-skip for pre-provisioned setups. */
data class TvOobeState(
    val currentStep: TvOobeStep = TvOobeStep.PAIRING_REMOTE,
    val selectedLanguage: String = "en",
    val selectedPreset: String = "default",
    val readiness: TvOobeReadiness = TvOobeReadiness(),
    val completed: Boolean = false,
) {
    fun next(): TvOobeState {
        var nextIdx = (currentStep.index + 1).coerceAtMost(TvOobeStep.DONE.index)
        var candidate = TvOobeStep.entries[nextIdx]
        if (candidate == TvOobeStep.NETWORK && readiness.ethernetConnected) {
            nextIdx = (nextIdx + 1).coerceAtMost(TvOobeStep.DONE.index)
            candidate = TvOobeStep.entries[nextIdx]
        }
        if (candidate == TvOobeStep.HUB_AND_HA && readiness.bootstrapProvisioned && readiness.hubConnected) {
            nextIdx = (nextIdx + 1).coerceAtMost(TvOobeStep.DONE.index)
            candidate = TvOobeStep.entries[nextIdx]
        }
        return copy(
            currentStep = candidate,
            completed = candidate == TvOobeStep.DONE,
        )
    }

    fun previous(): TvOobeState {
        var prevIdx = (currentStep.index - 1).coerceAtLeast(0)
        var candidate = TvOobeStep.entries[prevIdx]
        if (candidate == TvOobeStep.NETWORK && readiness.ethernetConnected && prevIdx > 0) {
            prevIdx -= 1
            candidate = TvOobeStep.entries[prevIdx]
        }
        return copy(currentStep = candidate, completed = false)
    }

    fun skipToDone(): TvOobeState = copy(currentStep = TvOobeStep.DONE, completed = true)

    fun withReadiness(next: TvOobeReadiness): TvOobeState = copy(readiness = next)

    companion object {
        /** Returns true when OOBE should be skipped automatically because bootstrap already configured the host. */
        fun shouldAutoBypass(forceOobe: Boolean, alreadyCompleted: Boolean, bootstrapSkipOobe: Boolean): Boolean {
            if (forceOobe) return false
            return alreadyCompleted || bootstrapSkipOobe
        }
    }
}
