// SPDX-License-Identifier: MIT
package de.faserf.aitransport

/**
 * Activity decay tier defined by `shared/ai-spec/omniroute-spec.json` (`adaptiveRefreshPolicy`).
 */
enum class AdaptiveActivityTier(
    val wireValue: String,
    val maxInactiveDays: Double?,
    val minRefreshHours: Double?,
    val unchangedDeltaMaxHours: Double?,
    val backgroundAllowed: Boolean,
) {
    ACTIVE(
        wireValue = "active",
        maxInactiveDays = 3.0,
        minRefreshHours = 24.0,
        unchangedDeltaMaxHours = 72.0,
        backgroundAllowed = true,
    ),
    MODERATE(
        wireValue = "moderate",
        maxInactiveDays = 14.0,
        minRefreshHours = 72.0,
        unchangedDeltaMaxHours = 168.0,
        backgroundAllowed = true,
    ),
    LOW(
        wireValue = "low",
        maxInactiveDays = 30.0,
        minRefreshHours = 168.0,
        unchangedDeltaMaxHours = 336.0,
        backgroundAllowed = true,
    ),
    DORMANT(
        wireValue = "dormant",
        maxInactiveDays = null,
        minRefreshHours = null,
        unchangedDeltaMaxHours = null,
        backgroundAllowed = false,
    ),
    EXCLUDED(
        wireValue = "excluded",
        maxInactiveDays = null,
        minRefreshHours = null,
        unchangedDeltaMaxHours = null,
        backgroundAllowed = false,
    ),
}

/**
 * Decision outcome returned by [ActivityAdaptiveRefreshGate.evaluate].
 */
enum class AdaptiveRefreshDecisionKind(val wireValue: String) {
    REFRESH("refresh"),
    SKIP_EXCLUDED_ACCOUNT("skip_excluded_account"),
    SKIP_UNUSED_FEATURE("skip_unused_feature"),
    SKIP_DORMANT_PAUSED("skip_dormant_paused"),
    SKIP_DECAY_COOLDOWN("skip_decay_cooldown"),
    SKIP_UNCHANGED_DELTA("skip_unchanged_delta"),
}

/**
 * Input snapshot evaluated against the canonical activity-adaptive AI refresh policy.
 */
data class AdaptiveRefreshInput(
    val username: String,
    val isHidden: Boolean = false,
    val isDisabled: Boolean = false,
    val lastActivityDaysAgo: Double? = null,
    val lastFeatureAccessDaysAgo: Double? = null,
    val hasCache: Boolean = false,
    val cacheAgeHours: Double? = null,
    val watchedItemsDelta: Int = 0,
    val dismissalsDelta: Int = 0,
    val profileHashChanged: Boolean = false,
)

/**
 * Result of [ActivityAdaptiveRefreshGate.evaluate].
 */
data class AdaptiveRefreshDecision(
    val kind: AdaptiveRefreshDecisionKind,
    val tier: AdaptiveActivityTier,
    val shouldRefresh: Boolean,
    val reason: String,
)

/**
 * Evaluates whether a background AI refresh should execute based on account eligibility,
 * feature consumption window, user activity decay tier, cache freshness, and data deltas.
 */
object ActivityAdaptiveRefreshGate {
    const val ACTIVE_CONSUMER_WINDOW_DAYS: Double = 45.0

    val CONSUMER_SURFACES: Set<String> = setOf(
        "launcher_home",
        "launcher_quick_picker",
        "streamhub_ui",
        "newsletter",
        "aisearch",
    )

    val EXCLUDED_ACCOUNT_NAME_SUBSTRINGS: List<String> = listOf(
        "e2e-test",
        "smoke-test",
        "bot-test",
    )

    fun resolveTier(lastActivityDaysAgo: Double?): AdaptiveActivityTier {
        if (lastActivityDaysAgo == null || lastActivityDaysAgo < 0.0) {
            return AdaptiveActivityTier.DORMANT
        }
        return when {
            lastActivityDaysAgo <= 3.0 -> AdaptiveActivityTier.ACTIVE
            lastActivityDaysAgo <= 14.0 -> AdaptiveActivityTier.MODERATE
            lastActivityDaysAgo <= 30.0 -> AdaptiveActivityTier.LOW
            else -> AdaptiveActivityTier.DORMANT
        }
    }

    fun evaluate(
        input: AdaptiveRefreshInput,
        activeConsumerWindowDays: Double = ACTIVE_CONSUMER_WINDOW_DAYS,
        excludedSubstrings: List<String> = EXCLUDED_ACCOUNT_NAME_SUBSTRINGS,
        skipHiddenAccounts: Boolean = true,
        skipDisabledAccounts: Boolean = true,
    ): AdaptiveRefreshDecision {
        val normalizedUser = input.username.trim().lowercase()
        val isExcludedName = excludedSubstrings.any { sub ->
            sub.isNotBlank() && normalizedUser.contains(sub.lowercase())
        }
        if ((skipHiddenAccounts && input.isHidden) ||
            (skipDisabledAccounts && input.isDisabled) ||
            isExcludedName
        ) {
            return AdaptiveRefreshDecision(
                kind = AdaptiveRefreshDecisionKind.SKIP_EXCLUDED_ACCOUNT,
                tier = AdaptiveActivityTier.EXCLUDED,
                shouldRefresh = false,
                reason = "Account is hidden, disabled, or matches excluded test pattern.",
            )
        }

        val tier = resolveTier(input.lastActivityDaysAgo)
        val featureDays = input.lastFeatureAccessDaysAgo
        if (featureDays == null || featureDays > activeConsumerWindowDays) {
            return AdaptiveRefreshDecision(
                kind = AdaptiveRefreshDecisionKind.SKIP_UNUSED_FEATURE,
                tier = tier,
                shouldRefresh = false,
                reason = "Feature has not been accessed within ${activeConsumerWindowDays.toInt()}d window.",
            )
        }

        if (!tier.backgroundAllowed) {
            return AdaptiveRefreshDecision(
                kind = AdaptiveRefreshDecisionKind.SKIP_DORMANT_PAUSED,
                tier = tier,
                shouldRefresh = false,
                reason = "Background AI refresh paused for dormant account.",
            )
        }

        val cacheAge = input.cacheAgeHours
        if (!input.hasCache || cacheAge == null) {
            return AdaptiveRefreshDecision(
                kind = AdaptiveRefreshDecisionKind.REFRESH,
                tier = tier,
                shouldRefresh = true,
                reason = "No valid cached payload present.",
            )
        }

        val hasDelta = input.watchedItemsDelta > 0 || input.dismissalsDelta > 0 || input.profileHashChanged
        val minRefreshHours = tier.minRefreshHours ?: Double.MAX_VALUE
        val unchangedMaxHours = tier.unchangedDeltaMaxHours ?: Double.MAX_VALUE

        return if (hasDelta) {
            if (cacheAge < minRefreshHours) {
                AdaptiveRefreshDecision(
                    kind = AdaptiveRefreshDecisionKind.SKIP_DECAY_COOLDOWN,
                    tier = tier,
                    shouldRefresh = false,
                    reason = "Cache age ${cacheAge}h is below ${tier.wireValue} cooldown ${minRefreshHours}h.",
                )
            } else {
                AdaptiveRefreshDecision(
                    kind = AdaptiveRefreshDecisionKind.REFRESH,
                    tier = tier,
                    shouldRefresh = true,
                    reason = "Data delta detected and ${tier.wireValue} cooldown elapsed.",
                )
            }
        } else {
            if (cacheAge < unchangedMaxHours) {
                AdaptiveRefreshDecision(
                    kind = AdaptiveRefreshDecisionKind.SKIP_UNCHANGED_DELTA,
                    tier = tier,
                    shouldRefresh = false,
                    reason = "No data delta and cache age ${cacheAge}h is within ${unchangedMaxHours}h max.",
                )
            } else {
                AdaptiveRefreshDecision(
                    kind = AdaptiveRefreshDecisionKind.REFRESH,
                    tier = tier,
                    shouldRefresh = true,
                    reason = "Cache exceeded unchanged-delta max age ${unchangedMaxHours}h.",
                )
            }
        }
    }
}
