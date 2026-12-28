// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.ha

import de.faserf.ecosystem.hermes.DomainLog as FaserfLogger
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Shared Home Assistant service dispatch & optimistic entity state helpers
 * for [HaLiveStateRepository] (lights, climate, covers, media players, locks, vacuums).
 */
object HaLiveServiceActions {
    private val jsonMedia = "application/json".toMediaType()

    /** Interactive physical device domains (explicitly excludes automations, scenes, scripts). */
    val INTERACTIVE_DEVICE_DOMAINS: Set<String> = setOf(
        "light", "switch", "fan", "cover", "climate", "media_player", "lock", "vacuum",
    )

    val SUPPORTED_DOMAINS: Set<String> = INTERACTIVE_DEVICE_DOMAINS + setOf("scene", "script")

    /** Returns lowercase entity IDs that are members of any HA light group (`attributes.entity_id`). */
    fun collectLightGroupMembers(entities: Collection<HaLiveEntity>): Set<String> = entities
        .asSequence()
        .filter { it.domain == "light" && it.groupMembers.isNotEmpty() }
        .flatMap { it.groupMembers.asSequence() }
        .map { it.lowercase() }
        .toSet()

    fun parseExclusionList(raw: String): Set<String> = raw
        .split(',', '\n', ';')
        .map { it.trim().lowercase() }
        .filter { it.isNotBlank() }
        .toSet()

    fun matchesExclusionPattern(entityId: String, patterns: Collection<String>): Boolean {
        if (patterns.isEmpty()) return false
        val target = entityId.trim().lowercase()
        return patterns.any { rawPat ->
            val pat = rawPat.trim().lowercase()
            when {
                pat.isEmpty() -> false
                '*' !in pat && '?' !in pat -> target == pat
                else -> globToRegex(pat).matches(target)
            }
        }
    }

    private fun globToRegex(glob: String): Regex {
        val sb = StringBuilder("^")
        for (ch in glob) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                else -> if (ch in "\\.^$|+()[]{}") sb.append('\\').append(ch) else sb.append(ch)
            }
        }
        sb.append('$')
        return Regex(sb.toString())
    }

    fun resolveToggleService(entity: HaLiveEntity): Pair<String, Boolean> = when (entity.domain) {
        "scene", "script" -> "turn_on" to false
        "lock" -> (if (entity.state == "locked") "unlock" else "lock") to true
        "cover" -> (if (entity.state == "open" || entity.state == "opening") "close_cover" else "open_cover") to true
        "media_player" -> "media_play_pause" to true
        "vacuum" -> (if (entity.state == "cleaning") "return_to_base" else "start") to true
        else -> "toggle" to true
    }

    fun optimisticToggle(entity: HaLiveEntity): HaLiveEntity = when (entity.domain) {
        "lock" -> {
            val next = if (entity.state == "locked") "unlocked" else "locked"
            entity.copy(state = next, detail = next.uppercase())
        }
        "cover" -> {
            val next = if (entity.state == "open" || entity.state == "opening") "closed" else "open"
            entity.copy(state = next, detail = next.uppercase())
        }
        "media_player" -> {
            val next = if (entity.state == "playing") "paused" else "playing"
            entity.copy(state = next, detail = next.uppercase())
        }
        "vacuum" -> {
            val next = if (entity.state == "cleaning") "returning" else "cleaning"
            entity.copy(state = next, detail = next.uppercase())
        }
        else -> {
            val next = if (entity.state == "on") "off" else "on"
            val detail = if (entity.domain == "light" && next == "on" && entity.brightness >= 0) {
                "${(entity.brightness * 100 / 255).coerceIn(1, 100)}%"
            } else {
                next.uppercase()
            }
            entity.copy(state = next, detail = detail)
        }
    }

    fun formatDetail(
        domain: String,
        state: String,
        brightness: Int,
        currentTemp: String,
        coverPosition: Int,
        mediaTitle: String,
    ): String = when (domain) {
        "light" -> if (state == "on" && brightness >= 0) "${(brightness * 100 / 255).coerceIn(0, 100)}%" else state.uppercase()
        "climate" -> if (currentTemp.isNotBlank()) "${currentTemp}°C · ${state.uppercase()}" else state.uppercase()
        "cover" -> if (coverPosition >= 0) "${coverPosition.coerceIn(0, 100)}% · ${state.uppercase()}" else state.uppercase()
        "media_player" -> mediaTitle.ifBlank { state.uppercase() }
        else -> state.uppercase()
    }

    fun parseEntity(
        obj: JSONObject,
        hiddenBy: String = "",
        disabledBy: String = "",
        areaOverride: String = "",
        entityCategory: String = "",
    ): HaLiveEntity? {
        val eid = obj.optString("entity_id")
        val domain = eid.substringBefore('.')
        if (domain !in SUPPORTED_DOMAINS) return null
        if (disabledBy.isNotBlank()) return null
        val state = obj.optString("state")
        if (state == "unavailable" || state == "unknown" || state.isBlank()) return null
        val attrs = obj.optJSONObject("attributes") ?: JSONObject()
        val restored = attrs.optBoolean("restored", false)
        if (restored) return null
        val name = attrs.optString("friendly_name", eid).ifBlank { eid }
        val brightness = if (domain == "light") attrs.optInt("brightness", -1) else -1
        val currentTemp = if (domain == "climate") attrs.optString("current_temperature") else ""
        val targetTemp = if (domain == "climate" && attrs.has("temperature")) {
            attrs.optDouble("temperature").takeIf { !it.isNaN() }
        } else null
        val coverPos = if (domain == "cover") attrs.optInt("current_position", -1) else -1
        val mediaTitle = if (domain == "media_player") attrs.optString("media_title") else ""
        val isMuted = if (domain == "media_player") attrs.optBoolean("is_volume_muted", false) else false
        val areaName = areaOverride.ifBlank { attrs.optString("area_name").ifBlank { attrs.optString("room") } }
        val groupMembers = if (domain == "light") {
            attrs.optJSONArray("entity_id")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optString(i).trim().lowercase().takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }.orEmpty()
        } else emptyList()
        val isOnOffOnly = if (domain == "light") {
            attrs.optJSONArray("supported_color_modes")?.let { arr ->
                arr.length() == 1 && arr.optString(0).equals("onoff", ignoreCase = true)
            } ?: false
        } else false
        val detail = formatDetail(domain, state, brightness, currentTemp, coverPos, mediaTitle)
        return HaLiveEntity(
            entityId = eid,
            domain = domain,
            name = name,
            state = state,
            detail = detail,
            brightness = brightness,
            currentTemp = currentTemp,
            areaName = areaName,
            targetTemp = targetTemp,
            coverPosition = coverPos,
            mediaTitle = mediaTitle,
            isMuted = isMuted,
            hiddenBy = hiddenBy,
            disabledBy = disabledBy,
            entityCategory = entityCategory,
            restored = restored,
            groupMembers = groupMembers,
            isOnOffOnly = isOnOffOnly,
        )
    }

    fun postService(
        http: OkHttpClient,
        baseUrl: String,
        token: String,
        domain: String,
        service: String,
        entityId: String,
        extra: Map<String, Any> = emptyMap(),
    ): Boolean {
        val body = JSONObject().put("entity_id", entityId)
        for ((k, v) in extra) {
            body.put(k, v)
        }
        val req = Request.Builder()
            .url("$baseUrl/api/services/$domain/$service")
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        return runCatching {
            http.newCall(req).execute().use { it.isSuccessful }
        }.onFailure { err ->
            FaserfLogger.w("HaLiveRepo", "Service $domain.$service failed for $entityId: ${err.message}", err)
        }.getOrDefault(false)
    }
}
