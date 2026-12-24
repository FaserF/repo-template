// SPDX-License-Identifier: MIT
package de.faserf.agy.mascot

import org.json.JSONArray
import org.json.JSONObject

/**
 * Progressive, non-intrusive first-time onboarding tips shown inside the AGY Agents view.
 * Auto-retires after the user views or dismisses them.
 */
data class AgyOnboardingTip(
    val id: String,
    val titleEn: String,
    val bodyEn: String,
    val titleDe: String,
    val bodyDe: String,
) {
    fun title(lang: String): String = if (ZeroGGreetings.normalizeLang(lang) == "de") titleDe else titleEn
    fun body(lang: String): String = if (ZeroGGreetings.normalizeLang(lang) == "de") bodyDe else bodyEn
}

data class AgyOnboardingState(
    val visits: Int = 0,
    val dismissedIds: Set<String> = emptySet(),
    val retired: Boolean = false,
) {
    fun toJson(): String = JSONObject()
        .put("visits", visits)
        .put("dismissed_ids", JSONArray(dismissedIds.toList()))
        .put("retired", retired)
        .toString()

    companion object {
        fun fromJson(raw: String?): AgyOnboardingState {
            if (raw.isNullOrBlank()) return AgyOnboardingState()
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return AgyOnboardingState()
            val arr = obj.optJSONArray("dismissed_ids") ?: JSONArray()
            val dismissed = buildSet {
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
            return AgyOnboardingState(
                visits = obj.optInt("visits", 0),
                dismissedIds = dismissed,
                retired = obj.optBoolean("retired", false),
            )
        }
    }
}

object AgyOnboardingTips {
    const val MAX_AUTO_VISITS = 5

    val ALL_TIPS: List<AgyOnboardingTip> = listOf(
        AgyOnboardingTip(
            id = "fleet_quota",
            titleEn = "Fleet & Smart Quota Switch",
            bodyEn = "All nodes come straight from Home Assistant. Tap Switch to Best when quota dips.",
            titleDe = "Fleet & smarter Quota-Wechsel",
            bodyDe = "Alle Nodes kommen direkt aus Home Assistant. Mit 1 Klick wechselst du zum besten Account.",
        ),
        AgyOnboardingTip(
            id = "chat_handoff",
            titleEn = "Native Chat & Web UI Jump",
            bodyEn = "Reply directly here, use quick chips on TV, or jump into the HA Web UI anytime.",
            titleDe = "Nativer Chat & HA Web-UI",
            bodyDe = "Antworte direkt hier, nutze Quick-Chips am TV oder springe jederzeit in die HA Web-UI.",
        ),
        AgyOnboardingTip(
            id = "pixel_companion",
            titleEn = "Android 17 Node & Companion",
            bodyEn = "Control your Pixel AVF node locally & optionally enable the global Tamagotchi buddy.",
            titleDe = "Android-17-Node & Begleiter",
            bodyDe = "Steuere deinen Pixel-AVF-Node lokal & aktiviere optional das globale Tamagotchi-Maskottchen.",
        ),
    )

    fun nextTip(state: AgyOnboardingState): AgyOnboardingTip? {
        if (state.retired || state.visits > MAX_AUTO_VISITS) return null
        return ALL_TIPS.firstOrNull { it.id !in state.dismissedIds }
    }

    fun recordVisit(state: AgyOnboardingState): AgyOnboardingState {
        val nextVisits = state.visits + 1
        return state.copy(
            visits = nextVisits,
            retired = state.retired || nextVisits > MAX_AUTO_VISITS || state.dismissedIds.size >= ALL_TIPS.size,
        )
    }

    fun dismissTip(state: AgyOnboardingState, tipId: String): AgyOnboardingState {
        val updated = state.dismissedIds + tipId
        return state.copy(
            dismissedIds = updated,
            retired = updated.size >= ALL_TIPS.size,
        )
    }

    fun retireAll(state: AgyOnboardingState): AgyOnboardingState =
        state.copy(dismissedIds = ALL_TIPS.map { it.id }.toSet(), retired = true)
}
