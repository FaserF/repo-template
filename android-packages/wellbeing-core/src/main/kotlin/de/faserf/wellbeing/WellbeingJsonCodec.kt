// SPDX-License-Identifier: MIT
package de.faserf.wellbeing

import org.json.JSONArray
import org.json.JSONObject

/** UTF-8 safe `org.json` codec for [WellbeingPolicy] and [WellbeingUsageSnapshot]. */
object WellbeingJsonCodec {
    fun encodePolicy(policy: WellbeingPolicy): String = policyToJson(policy).toString()

    fun decodePolicy(raw: String): WellbeingPolicy {
        if (raw.isBlank()) return WellbeingPolicy()
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return WellbeingPolicy()
        return policyFromJson(obj)
    }

    fun encodeUsage(usage: WellbeingUsageSnapshot): String = JSONObject().apply {
        put("dayKey", usage.dayKey)
        put("watchedSecToday", usage.watchedSecToday)
        put("itemsWatchedToday", usage.itemsWatchedToday)
        put("sessionWatchedSec", usage.sessionWatchedSec)
        put("sessionItemsWatched", usage.sessionItemsWatched)
        put("batchItemsWatched", usage.batchItemsWatched)
        put("cooldownUntilMs", usage.cooldownUntilMs)
        put("bypassCountToday", usage.bypassCountToday)
        put("bonusSecToday", usage.bonusSecToday)
        put("bonusItemsToday", usage.bonusItemsToday)
        usage.pendingPolicyChange?.let { pending ->
            put(
                "pendingPolicyChange",
                JSONObject().apply {
                    put("proposedPolicy", policyToJson(pending.proposedPolicy))
                    put("requestedAtMs", pending.requestedAtMs)
                    put("effectiveAtMs", pending.effectiveAtMs)
                },
            )
        }
    }.toString()

    fun decodeUsage(raw: String): WellbeingUsageSnapshot {
        if (raw.isBlank()) return WellbeingUsageSnapshot()
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return WellbeingUsageSnapshot()
        val pending = obj.optJSONObject("pendingPolicyChange")?.let { p ->
            val pObj = p.optJSONObject("proposedPolicy") ?: return@let null
            PendingPolicyChange(
                proposedPolicy = policyFromJson(pObj),
                requestedAtMs = p.optLong("requestedAtMs", 0L),
                effectiveAtMs = p.optLong("effectiveAtMs", 0L),
            )
        }
        return WellbeingUsageSnapshot(
            dayKey = obj.optString("dayKey", ""),
            watchedSecToday = obj.optLong("watchedSecToday", 0L),
            itemsWatchedToday = obj.optInt("itemsWatchedToday", 0),
            sessionWatchedSec = obj.optLong("sessionWatchedSec", 0L),
            sessionItemsWatched = obj.optInt("sessionItemsWatched", 0),
            batchItemsWatched = obj.optInt("batchItemsWatched", 0),
            cooldownUntilMs = obj.optLong("cooldownUntilMs", 0L),
            bypassCountToday = obj.optInt("bypassCountToday", 0),
            bonusSecToday = obj.optLong("bonusSecToday", 0L),
            bonusItemsToday = obj.optInt("bonusItemsToday", 0),
            pendingPolicyChange = pending,
        )
    }

    internal fun policyToJson(p: WellbeingPolicy): JSONObject = JSONObject().apply {
        put("dailyLimitEnabled", p.dailyLimitEnabled)
        put("dailyMaxMinutes", p.dailyMaxMinutes)
        put("dailyMaxItems", p.dailyMaxItems)
        put("sessionLimitEnabled", p.sessionLimitEnabled)
        put("sessionMaxMinutes", p.sessionMaxMinutes)
        put("sessionMaxItems", p.sessionMaxItems)
        put("sessionCooldownSec", p.sessionCooldownSec)
        put("startDelayEnabled", p.startDelayEnabled)
        put("startDelaySec", p.startDelaySec)
        put("microBreakEnabled", p.microBreakEnabled)
        put("microBreakEveryItems", p.microBreakEveryItems)
        put("microBreakDurationSec", p.microBreakDurationSec)
        put("quietWindowsEnabled", p.quietWindowsEnabled)
        put("quietWindows", JSONArray().apply {
            p.quietWindows.forEach { w ->
                put(JSONObject().apply {
                    put("id", w.id)
                    put("label", w.label)
                    put("startMinuteOfDay", w.startMinuteOfDay)
                    put("endMinuteOfDay", w.endMinuteOfDay)
                    put("daysOfWeek", JSONArray(w.daysOfWeek.toList().sorted()))
                    put("enabled", w.enabled)
                })
            }
        })
        put("batchBreakerEnabled", p.batchBreakerEnabled)
        put("batchSize", p.batchSize)
        put("disableAutoLoop", p.disableAutoLoop)
        put("disableAutoAdvance", p.disableAutoAdvance)
        put("dopamineDimmingEnabled", p.dopamineDimmingEnabled)
        put("grayscaleAfterMinutes", p.grayscaleAfterMinutes)
        put("grayscaleRampMinutes", p.grayscaleRampMinutes)
        put("hideLikeAndViewCounts", p.hideLikeAndViewCounts)
        put("hideComments", p.hideComments)
        put("friction", JSONObject().apply {
            put("mathChainEnabled", p.friction.mathChainEnabled)
            put("mathSteps", p.friction.mathSteps)
            put("mathDifficulty", p.friction.mathDifficulty.name)
            put("resetOnWrongAnswer", p.friction.resetOnWrongAnswer)
            put("patienceHoldEnabled", p.friction.patienceHoldEnabled)
            put("patienceDurationSec", p.friction.patienceDurationSec)
            put("antiIdleCheckpoints", p.friction.antiIdleCheckpoints)
            put("escalateOnRepeatedBypass", p.friction.escalateOnRepeatedBypass)
            put("extensionGrantMinutes", p.friction.extensionGrantMinutes)
            put("extensionGrantItems", p.friction.extensionGrantItems)
            put("commitmentLockEnabled", p.friction.commitmentLockEnabled)
            put("commitmentCooldownMinutes", p.friction.commitmentCooldownMinutes)
        })
    }

    internal fun policyFromJson(o: JSONObject): WellbeingPolicy {
        val d = WellbeingPolicy()
        val f = o.optJSONObject("friction") ?: JSONObject()
        val windowsArr = o.optJSONArray("quietWindows") ?: JSONArray()
        val windows = buildList {
            for (i in 0 until windowsArr.length()) {
                val w = windowsArr.optJSONObject(i) ?: continue
                val dArr = w.optJSONArray("daysOfWeek")
                val days = if (dArr != null) {
                    (0 until dArr.length()).mapNotNull { idx -> dArr.optInt(idx, -1).takeIf { it in 1..7 } }.toSet()
                } else {
                    setOf(1, 2, 3, 4, 5, 6, 7)
                }
                add(
                    QuietTimeWindow(
                        id = w.optString("id", "window_$i"),
                        label = w.optString("label", "Quiet time"),
                        startMinuteOfDay = w.optInt("startMinuteOfDay", 22 * 60),
                        endMinuteOfDay = w.optInt("endMinuteOfDay", 8 * 60),
                        daysOfWeek = days.ifEmpty { setOf(1, 2, 3, 4, 5, 6, 7) },
                        enabled = w.optBoolean("enabled", true),
                    ),
                )
            }
        }
        val diff = runCatching { MathDifficulty.valueOf(f.optString("mathDifficulty", d.friction.mathDifficulty.name)) }
            .getOrDefault(d.friction.mathDifficulty)
        return WellbeingPolicy(
            dailyLimitEnabled = o.optBoolean("dailyLimitEnabled", d.dailyLimitEnabled),
            dailyMaxMinutes = o.optInt("dailyMaxMinutes", d.dailyMaxMinutes),
            dailyMaxItems = o.optInt("dailyMaxItems", d.dailyMaxItems),
            sessionLimitEnabled = o.optBoolean("sessionLimitEnabled", d.sessionLimitEnabled),
            sessionMaxMinutes = o.optInt("sessionMaxMinutes", d.sessionMaxMinutes),
            sessionMaxItems = o.optInt("sessionMaxItems", d.sessionMaxItems),
            sessionCooldownSec = o.optInt("sessionCooldownSec", d.sessionCooldownSec),
            startDelayEnabled = o.optBoolean("startDelayEnabled", d.startDelayEnabled),
            startDelaySec = o.optInt("startDelaySec", d.startDelaySec),
            microBreakEnabled = o.optBoolean("microBreakEnabled", d.microBreakEnabled),
            microBreakEveryItems = o.optInt("microBreakEveryItems", d.microBreakEveryItems),
            microBreakDurationSec = o.optInt("microBreakDurationSec", d.microBreakDurationSec),
            quietWindowsEnabled = o.optBoolean("quietWindowsEnabled", d.quietWindowsEnabled),
            quietWindows = windows,
            batchBreakerEnabled = o.optBoolean("batchBreakerEnabled", d.batchBreakerEnabled),
            batchSize = o.optInt("batchSize", d.batchSize),
            disableAutoLoop = o.optBoolean("disableAutoLoop", d.disableAutoLoop),
            disableAutoAdvance = o.optBoolean("disableAutoAdvance", d.disableAutoAdvance),
            dopamineDimmingEnabled = o.optBoolean("dopamineDimmingEnabled", d.dopamineDimmingEnabled),
            grayscaleAfterMinutes = o.optInt("grayscaleAfterMinutes", d.grayscaleAfterMinutes),
            grayscaleRampMinutes = o.optInt("grayscaleRampMinutes", d.grayscaleRampMinutes),
            hideLikeAndViewCounts = o.optBoolean("hideLikeAndViewCounts", d.hideLikeAndViewCounts),
            hideComments = o.optBoolean("hideComments", d.hideComments),
            friction = FrictionConfig(
                mathChainEnabled = f.optBoolean("mathChainEnabled", d.friction.mathChainEnabled),
                mathSteps = f.optInt("mathSteps", d.friction.mathSteps),
                mathDifficulty = diff,
                resetOnWrongAnswer = f.optBoolean("resetOnWrongAnswer", d.friction.resetOnWrongAnswer),
                patienceHoldEnabled = f.optBoolean("patienceHoldEnabled", d.friction.patienceHoldEnabled),
                patienceDurationSec = f.optInt("patienceDurationSec", d.friction.patienceDurationSec),
                antiIdleCheckpoints = f.optInt("antiIdleCheckpoints", d.friction.antiIdleCheckpoints),
                escalateOnRepeatedBypass = f.optBoolean("escalateOnRepeatedBypass", d.friction.escalateOnRepeatedBypass),
                extensionGrantMinutes = f.optInt("extensionGrantMinutes", d.friction.extensionGrantMinutes),
                extensionGrantItems = f.optInt("extensionGrantItems", d.friction.extensionGrantItems),
                commitmentLockEnabled = f.optBoolean("commitmentLockEnabled", d.friction.commitmentLockEnabled),
                commitmentCooldownMinutes = f.optInt("commitmentCooldownMinutes", d.friction.commitmentCooldownMinutes),
            ),
        )
    }
}
