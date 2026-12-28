package de.faserf.common

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class DreamInsightItem(
    val badge: String,
    val title: String,
    val detail: String,
    val accentHex: String = "#38BDF8",
)

/**
 * Shared intelligent parser turning raw Home Assistant `/api/states` into rich,
 * human-readable cards and screensaver insights across Launcher, Hermes AI, and DreamService:
 *  - Extracts MyDealz deal title, temperature (°), price/Gratis, merchant, product image & deal URL
 *  - Lists active real light names (skipping router/system/unavailable LEDs)
 *  - Surfaces genuine home security/sensor alerts (never MyDealz/router noise)
 *  - Enriches weather with humidity/wind when present
 */
object SmartContextParser {
    private val noisyKeywords = listOf("xiaomi", "ax3600", "router", "connectivity", "update", "ssid", "adaptive_lighting", "logitech", "shielddns", "adguard", "pihole")
    private val hiddenGroupMembers = setOf("light.stehlampe_oben", "light.stehlampe_unten")
    private val rawSlugRe = Regex("""\b(?:sensor|binary_sensor|automation|script|input_\w+|switch|light)\.[a-z0-9_]+\b""")
    private val isoTsRe = Regex("""\b\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}(?::\d{2})?(?:[+-]\d{2}:?\d{2}|Z)?\b""")

    private fun cleanText(raw: String): String =
        isoTsRe.replace(rawSlugRe.replace(raw, ""), "").replace(Regex("""\s{2,}"""), " ").trim(' ', '·', '-', ':')

    fun parseHaStatesToCards(
        arr: JSONArray,
        haBaseUrl: String,
        haDashboardPath: String,
        isPhone: Boolean = false,
        hiddenEntityIds: Set<String> = emptySet(),
    ): List<SmartFeedCard> {
        val base = haBaseUrl.trimEnd('/')
        val dummyCfg = FaserfRuntimeConfig(haUrl = base, haDashboardPath = haDashboardPath)
        val hiddenLower = if (hiddenEntityIds.isEmpty()) emptySet() else hiddenEntityIds.mapTo(HashSet(hiddenEntityIds.size)) { it.lowercase(Locale.ROOT) }
        val activeLightNames = mutableListOf<String>()
        val activeLightIds = mutableListOf<String>()
        val activeLightBrightnessPct = mutableListOf<Int>()
        var weatherCard: SmartFeedCard? = null
        var alertCard: SmartFeedCard? = null
        var pvWatts: Int? = null
        var powerWatts: Int? = null
        val calendarEvents = mutableListOf<CalendarEventItem>()
        val dealCards = mutableListOf<Pair<Double, SmartFeedCard>>()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val eid = obj.optString("entity_id")
            val state = obj.optString("state")
            val attrs = obj.optJSONObject("attributes") ?: JSONObject()
            val friendly = attrs.optString("friendly_name", eid).trim()
            val lowerEid = eid.lowercase(Locale.ROOT)
            if (lowerEid in hiddenLower || attrs.optBoolean("restored", false)) continue

            when {
                // 1. MyDealz intelligent deal extraction (title, temperature°, price/Gratis, merchant, image, QR URL)
                lowerEid.contains("mydealz") && state == "on" -> {
                    val deals = attrs.optJSONArray("deals") ?: continue
                    val best = pickHottestActiveDeal(deals) ?: continue
                    val card = formatMyDealzCard(best.second, best.first)
                    if (dealCards.none { it.second.title == card.title }) {
                        dealCards.add(best.first to card)
                    }
                }

                // 2. Active real lights (ignore router LEDs / unavailable / segments / _all / group members)
                lowerEid.startsWith("light.") && state == "on" &&
                    lowerEid !in hiddenGroupMembers &&
                    !lowerEid.contains("_segment_") &&
                    !lowerEid.endsWith("_all") &&
                    noisyKeywords.none { it in lowerEid } -> {
                    activeLightNames.add(cleanText(friendly).ifBlank { eid.substringAfter('.') })
                    activeLightIds.add(eid)
                    val bri = attrs.optInt("brightness", -1)
                    if (bri in 1..255) activeLightBrightnessPct.add((bri * 100) / 255)
                }

                // 2b. Energy / PV telemetry for rich summary card
                lowerEid.startsWith("sensor.") && state !in setOf("unavailable", "unknown", "") -> {
                    val unit = attrs.optString("unit_of_measurement").trim()
                    val num = state.replace(',', '.').toDoubleOrNull()
                    if (num != null && (unit.equals("W", true) || unit.equals("kW", true))) {
                        val watts = (if (unit.equals("kW", true)) num * 1000.0 else num).toInt()
                        if (pvWatts == null && (lowerEid.contains("solar") || lowerEid.contains("pv") || lowerEid.contains("erzeugung"))) {
                            pvWatts = watts.coerceAtLeast(0)
                        } else if (powerWatts == null && (lowerEid.contains("grid_power") || lowerEid.contains("house_power") || lowerEid.contains("verbrauch") || lowerEid.contains("strom"))) {
                            powerWatts = watts
                        }
                    }
                }

                // 3. Weather with extra details
                weatherCard == null && lowerEid.startsWith("weather.") && state.isNotBlank() && state != "unavailable" -> {
                    val temp = attrs.optString("temperature").takeIf { it.isNotBlank() && it != "null" }
                    val unit = attrs.optString("temperature_unit", "°C")
                    val feelsLike = attrs.optString("apparent_temperature").takeIf { it.isNotBlank() && it != "null" }
                    val humidity = attrs.optString("humidity").takeIf { it.isNotBlank() && it != "null" }
                    val wind = attrs.optString("wind_speed").takeIf { it.isNotBlank() && it != "null" }
                    val windUnit = attrs.optString("wind_speed_unit", "km/h")
                    val details = listOfNotNull(
                        feelsLike?.let { "Feels $it$unit" },
                        humidity?.let { "$it% RH" },
                        wind?.let { "$it $windUnit" },
                    ).joinToString(" · ")
                    weatherCard = SmartFeedCard(
                        id = "ha_weather",
                        badge = "WEATHER",
                        title = if (temp != null) "$temp$unit · ${state.replaceFirstChar { it.uppercase() }}" else state.replaceFirstChar { it.uppercase() },
                        subtitle = cleanText(details).ifBlank { cleanText(friendly).ifBlank { "Weather" } },
                        actionType = "tab_ha",
                        accentHex = "#38BDF8",
                        qrUrl = SmartFeedQrLinkBuilder.haEntityDirectUrl(dummyCfg, eid),
                        qrCaption = DeviceCopy.openTarget(isPhone, "weather & forecast"),
                        iconKey = "weather:$state",
                    )
                }

                // 4. Genuine home alerts interpreted into What happened / Meaning / Action
                alertCard == null && lowerEid.startsWith("binary_sensor.") && state == "on" &&
                    !lowerEid.contains("mydealz") &&
                    !HaAlertInterpreter.isSnoozed(eid) &&
                    noisyKeywords.none { it in lowerEid || it in friendly.lowercase(Locale.ROOT) } &&
                    (lowerEid.contains("door") || lowerEid.contains("window") || lowerEid.contains("fenster") ||
                        lowerEid.contains("tur") || lowerEid.contains("smoke") || lowerEid.contains("leak") ||
                        lowerEid.contains("water") || lowerEid.contains("rauch") ||
                        lowerEid.contains("tank") || lowerEid.contains("attachment")) -> {
                    val interpreted = HaAlertInterpreter.interpret(eid, friendly, state)
                    alertCard = SmartFeedCard(
                        id = "ha_alert",
                        badge = "HOME ALERT · ${interpreted.severity.uppercase(Locale.ROOT)}",
                        title = interpreted.whatHappened,
                        subtitle = "${interpreted.whatItMeans} → ${interpreted.whatToDo}",
                        actionType = interpreted.quickActionType,
                        target = eid,
                        accentHex = interpreted.accentHex,
                        qrUrl = SmartFeedQrLinkBuilder.haEntityDirectUrl(dummyCfg, eid),
                        qrCaption = DeviceCopy.inspectTarget(isPhone, "alert in Home Assistant"),
                        iconKey = interpreted.iconKey,
                        quickActions = listOf(
                            SmartFeedAction("ha_open_alert", "In HA", "tab_ha", eid),
                            SmartFeedAction("ha_snooze_alert", "2h Snooze", "snooze_alert", eid),
                        ),
                    )
                }

                // 5. HA Calendar entities fed through SmartCalendarEngine (filter utility sensors like Workday Sensor)
                lowerEid.startsWith("calendar.") && (state == "on" || attrs.optString("message").isNotBlank()) -> {
                    val msg = attrs.optString("message").trim()
                    val msgLower = msg.lowercase(Locale.ROOT)
                    if (lowerEid.contains("workday") || lowerEid.contains("feiertag") ||
                        msgLower.contains("workday") || msgLower.contains("sensor")
                    ) {
                        continue
                    }
                    val startRaw = attrs.optString("start_time").trim()
                    val startMs = parseHaDateTime(startRaw) ?: System.currentTimeMillis()
                    val endRaw = attrs.optString("end_time").trim()
                    val endMs = parseHaDateTime(endRaw) ?: startMs
                    val allDay = attrs.optBoolean("all_day", startRaw.length <= 10)
                    if (msg.isNotBlank()) {
                        calendarEvents.add(
                            CalendarEventItem(
                                title = msg,
                                description = attrs.optString("description").trim(),
                                location = attrs.optString("location").trim(),
                                startEpochMs = startMs,
                                endEpochMs = endMs,
                                isAllDay = allDay,
                            ),
                        )
                    }
                }
            }
        }

        val calSummary = SmartCalendarEngine.summarize(calendarEvents)
        return buildList {
            alertCard?.let(::add)
            if (calSummary != null) {
                val upcoming = calSummary.upcomingLines.take(2).joinToString(" · ")
                val detail = listOf(calSummary.primaryDetail, upcoming).filter { it.isNotBlank() }.joinToString("  •  ")
                add(
                    SmartFeedCard(
                        id = "ha_calendar",
                        badge = calSummary.badge,
                        title = calSummary.primaryTitle,
                        subtitle = detail,
                        actionType = "tab_ha",
                        accentHex = calSummary.accentHex,
                        qrUrl = SmartFeedQrLinkBuilder.haCalendarDirectUrl(dummyCfg),
                        qrCaption = DeviceCopy.openTarget(isPhone, "calendar events"),
                        iconKey = "calendar",
                    ),
                )
            }
            weatherCard?.let(::add)
            if (activeLightNames.isNotEmpty()) {
                val count = activeLightNames.size
                val avgBri = activeLightBrightnessPct.takeIf { it.isNotEmpty() }?.average()?.toInt()
                val summary = activeLightNames.take(3).joinToString(", ") +
                    if (count > 3) " +${count - 3}" else ""
                val title = if (avgBri != null) "$count light${if (count == 1) "" else "s"} · $avgBri%" else "$count light${if (count == 1) "" else "s"} active"
                add(
                    SmartFeedCard(
                        id = "ha_lights",
                        badge = "LIGHTS ON",
                        title = title,
                        subtitle = summary,
                        actionType = "tab_ha",
                        accentHex = "#FBBF24",
                        qrUrl = SmartFeedQrLinkBuilder.haLightsDirectUrl(dummyCfg, activeLightIds),
                        qrCaption = DeviceCopy.openTarget(isPhone, "light controls"),
                        iconKey = "lights",
                        quickActions = listOf(
                            SmartFeedAction("ha_ctrl", "Lights", "tab_ha"),
                            SmartFeedAction("ha_ambi", "Ambilight", "ambilight_toggle"),
                        ),
                    ),
                )
            }
            if ((pvWatts ?: 0) > 0 || (powerWatts ?: 0) != 0) {
                val parts = listOfNotNull(
                    pvWatts?.takeIf { it > 0 }?.let { "PV $it W" },
                    powerWatts?.takeIf { it != 0 }?.let { "Load $it W" },
                )
                val headline = if (pvWatts != null && powerWatts != null && pvWatts!! > powerWatts!!) {
                    "Surplus +${pvWatts!! - powerWatts!!} W"
                } else {
                    parts.firstOrNull().orEmpty()
                }
                if (headline.isNotBlank()) {
                    add(
                        SmartFeedCard(
                            id = "ha_energy",
                            badge = "ENERGY",
                            title = headline,
                            subtitle = parts.joinToString(" · "),
                            actionType = "tab_ha",
                            accentHex = "#34D399",
                            iconKey = "energy",
                        ),
                    )
                }
            }
            dealCards.sortedByDescending { it.first }.take(1).forEach { add(it.second) }
        }
    }

    private fun parseHaDateTime(raw: String): Long? {
        if (raw.isBlank()) return null
        val patterns = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd")
        for (p in patterns) {
            val parsed = runCatching {
                java.text.SimpleDateFormat(p, Locale.ROOT).parse(raw.take(p.length))?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    fun buildDreamInsights(
        arr: JSONArray,
        hiddenEntityIds: Set<String> = emptySet(),
    ): List<DreamInsightItem> {
        val cards = parseHaStatesToCards(
            arr,
            haBaseUrl = "",
            haDashboardPath = "",
            hiddenEntityIds = hiddenEntityIds,
        )
        return cards.map { c ->
            DreamInsightItem(
                badge = c.badge,
                title = c.title,
                detail = c.subtitle,
                accentHex = c.accentHex,
            )
        }
    }

    private fun pickHottestActiveDeal(deals: JSONArray): Pair<Double, JSONObject>? {
        var bestTemp = Double.NEGATIVE_INFINITY
        var bestDeal: JSONObject? = null
        for (j in 0 until deals.length()) {
            val d = deals.optJSONObject(j) ?: continue
            if (d.optBoolean("is_expired", false)) continue
            val title = d.optString("title").trim()
            if (title.isBlank()) continue
            val temp = d.optDouble("temperature", 0.0)
            if (temp > bestTemp) {
                bestTemp = temp
                bestDeal = d
            }
        }
        return bestDeal?.let { bestTemp to it }
    }

    private fun formatMyDealzCard(deal: JSONObject, temp: Double): SmartFeedCard {
        val title = deal.optString("title").trim().take(64)
        val price = deal.optDouble("price", Double.NaN)
        val nextBest = deal.optDouble("next_best_price", Double.NaN)
        val merchant = deal.optString("merchant").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
        val url = deal.optString("url").takeIf { it.startsWith("http") }.orEmpty()
        val imageUrl = deal.optString("image_url").takeIf { it.startsWith("http") }.orEmpty()
        val tempInt = temp.toInt()
        val priceText = when {
            price.isNaN() -> ""
            price <= 0.0 -> "Gratis"
            else -> {
                val fmt = String.format(Locale.GERMANY, "%.2f €", price)
                if (!nextBest.isNaN() && nextBest > price) {
                    "$fmt (statt ${String.format(Locale.GERMANY, "%.2f €", nextBest)})"
                } else fmt
            }
        }
        val subtitle = listOf(priceText, merchant).filter { it.isNotBlank() }.joinToString(" · ")
            .ifBlank { "MyDealz Top Deal" }
        return SmartFeedCard(
            id = "mydealz_${deal.optString("id", tempInt.toString())}",
            badge = "🔥 MYDEALZ · ${tempInt}°",
            title = title,
            subtitle = subtitle,
            actionType = if (url.isNotBlank()) "qr_card" else "tab_ha",
            accentHex = "#FB7185",
            qrUrl = url,
            qrCaption = "Open $tempInt° deal on your phone",
            imageUrl = imageUrl,
            iconKey = "deal",
        )
    }
}
