// SPDX-License-Identifier: MIT
package de.faserf.search

import java.util.Locale

/** Passive zero-battery user context driving adaptive search & app suggestions. */
enum class UserContextMode(val id: String, val labelEn: String, val labelDe: String) {
    HOME("home", "Home", "Zuhause"),
    TRANSIT("transit", "Transit", "Unterwegs / ÖPNV"),
    CAR("car", "Car", "Auto"),
    WORK("work", "Work", "Arbeit"),
    AWAY("away", "Away", "Unterwegs"),
    VACATION("vacation", "Vacation", "Urlaub");

    fun label(german: Boolean): String = if (german) labelDe else labelEn

    companion object {
        fun fromId(raw: String?): UserContextMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: HOME
    }
}

/** Input signals gathered passively (zero GPS polling) across Android & Desktop. */
data class UserContextSignals(
    val wifiSsid: String = "",
    val homeWifiSsids: Set<String> = emptySet(),
    val haPersonZone: String = "",
    val connectedBtNames: Set<String> = emptySet(),
    val isCarConnected: Boolean = false,
    val isHeadphonesConnected: Boolean = false,
    val isTransitActive: Boolean = false,
    val isRoaming: Boolean = false,
    val timezoneOffsetMismatch: Boolean = false,
    val hourOfDay: Int = 12,
)

/** Deterministic zero-battery passive fusion classifier for context-aware personalization. */
object UserContextClassifier {
    private val CAR_KEYWORDS = listOf(
        "car", "auto", "bmw", "audi", "vw", "volkswagen", "mercedes", "skoda", "seat", "cupra",
        "ford", "toyota", "hyundai", "kia", "tesla", "mazda", "opel", "carplay", "android auto",
        "handsfree", "hands-free", "mycar", "uconnect", "sync",
    )
    private val HEADPHONE_KEYWORDS = listOf(
        "buds", "airpods", "pixel buds", "wh-1000", "wf-1000", "bose", "sennheiser", "headphone",
        "headset", "jabra", "soundcore", "beats", "jbl",
    )

    fun classify(signals: UserContextSignals): UserContextMode {
        val zone = signals.haPersonZone.trim().lowercase(Locale.ROOT)
        if (zone == "vacation" || zone == "urlaub" || zone == "holiday" || signals.isRoaming || signals.timezoneOffsetMismatch) {
            return UserContextMode.VACATION
        }
        val btLower = signals.connectedBtNames.map { it.trim().lowercase(Locale.ROOT) }
        val btCar = signals.isCarConnected || btLower.any { name -> CAR_KEYWORDS.any { kw -> name.contains(kw) } }
        if (btCar) return UserContextMode.CAR

        val isHomeZone = zone == "home" || zone == "zuhause"
        val isWorkZone = zone == "work" || zone == "arbeit" || zone == "office"
        val cleanSsid = signals.wifiSsid.trim().trim('"').lowercase(Locale.ROOT)
        val homeWifiMatch = cleanSsid.isNotBlank() &&
            signals.homeWifiSsids.any { it.trim().trim('"').equals(cleanSsid, ignoreCase = true) }

        val headphones = signals.isHeadphonesConnected ||
            btLower.any { name -> HEADPHONE_KEYWORDS.any { kw -> name.contains(kw) } }

        if (signals.isTransitActive) return UserContextMode.TRANSIT
        if (headphones && !isHomeZone && !homeWifiMatch && !isWorkZone) return UserContextMode.TRANSIT
        if (isHomeZone || homeWifiMatch) return UserContextMode.HOME
        if (isWorkZone) return UserContextMode.WORK
        return UserContextMode.AWAY
    }

    /** Context-driven scope priors boosting relevant categories automatically. */
    fun scopePrior(scope: SearchScope, mode: UserContextMode): Double = when (mode) {
        UserContextMode.HOME -> when (scope) {
            SearchScope.SMART_HOME -> 7.0
            SearchScope.MEDIA -> 5.0
            SearchScope.MUSIC -> 3.0
            else -> 0.0
        }
        UserContextMode.TRANSIT -> when (scope) {
            SearchScope.MUSIC -> 7.0
            SearchScope.INTEGRATIONS -> 4.0
            SearchScope.MEDIA -> 3.0
            else -> 0.0
        }
        UserContextMode.CAR -> when (scope) {
            SearchScope.MUSIC -> 8.0
            SearchScope.PEOPLE -> 5.0
            SearchScope.SMART_HOME -> 3.0
            else -> 0.0
        }
        UserContextMode.WORK -> when (scope) {
            SearchScope.SCRUM -> 8.0
            SearchScope.HERMES -> 7.0
            SearchScope.PAPERLESS -> 5.0
            SearchScope.FINANCE -> 4.0
            else -> 0.0
        }
        UserContextMode.AWAY -> when (scope) {
            SearchScope.INTEGRATIONS -> 4.0
            SearchScope.MUSIC -> 4.0
            SearchScope.SMART_HOME -> 3.0
            else -> 0.0
        }
        UserContextMode.VACATION -> when (scope) {
            SearchScope.GOOGLE -> 6.0
            SearchScope.MEDIA -> 4.0
            SearchScope.MUSIC -> 4.0
            SearchScope.SYSTEM -> 3.0
            else -> 0.0
        }
    }
}
