// SPDX-License-Identifier: MIT
package de.faserf.googlehome

import java.util.Locale

sealed class GeminiHomeResponse {
    data class Answer(
        val text: String,
        val matchedDevices: List<GoogleHomeDevice> = emptyList(),
        val matchedEvents: List<CameraEventEntry> = emptyList(),
        val usedLlm: Boolean = false,
    ) : GeminiHomeResponse()

    data class Commands(
        val commands: List<GoogleHomeCommand>,
        val summary: String,
        val excludedRoomNames: List<String> = emptyList(),
        val usedLlm: Boolean = false,
    ) : GeminiHomeResponse()

    data class AutomationDraftResult(
        val draft: GoogleHomeAutomationDraft,
        val usedLlm: Boolean = false,
    ) : GeminiHomeResponse()
}

/**
 * Gemini for Home natural-language orchestration engine supporting German (DE) and English (EN):
 * - Ask Home state queries ("Welche Lichter sind an?" / "Which lights are on?")
 * - Multi-device trait commands with exception clauses ("Alle Lichter außer Küche aus" / "Turn off all lights except kitchen")
 * - "Help me create" automation draft generator ("Abends um 22 Uhr Wohnzimmer aus und Haustür verriegeln")
 * - Home Brief summaries & natural-language camera event search
 * - Optional OpenAI-compatible LLM escalation via [GeminiLlmClient] with deterministic local fallback
 */
class GeminiForHomeEngine(
    private val llmClient: GeminiLlmClient = GeminiLlmClient(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    suspend fun process(
        prompt: String,
        structures: List<GoogleHomeStructure>,
        events: List<CameraEventEntry> = emptyList(),
        llmConfig: GeminiLlmConfig = GeminiLlmConfig(),
    ): GeminiHomeResponse {
        val clean = prompt.trim()
        val locale = detectLocale(clean)
        val lower = clean.lowercase(Locale.ROOT)
        if (clean.isEmpty()) {
            return GeminiHomeResponse.Answer(
                text = if (locale == "de") "Bitte gib eine Frage oder einen Befehl ein." else "Please enter a question or command.",
            )
        }
        if (isAutomationPrompt(lower)) {
            return GeminiHomeResponse.AutomationDraftResult(buildAutomationDraft(clean, structures, locale))
        }
        if (isEventQuery(lower)) {
            return searchEvents(clean, events, locale)
        }
        if (isStateQuery(lower)) {
            val local = answerStateQuery(clean, structures, locale)
            if (llmConfig.isConfigured && local.matchedDevices.isEmpty()) {
                val llm = llmClient.complete(llmConfig, buildSystemPrompt(structures, locale), clean)
                if (llm.isSuccess) return local.copy(text = llm.getOrThrow(), usedLlm = true)
            }
            return local
        }
        val commands = parseCommands(clean, structures, locale)
        if (commands.commands.isNotEmpty()) return commands
        if (llmConfig.isConfigured) {
            val llm = llmClient.complete(llmConfig, buildSystemPrompt(structures, locale), clean)
            if (llm.isSuccess) return GeminiHomeResponse.Answer(text = llm.getOrThrow(), usedLlm = true)
        }
        return answerStateQuery(clean, structures, locale)
    }

    fun answerStateQuery(
        query: String,
        structures: List<GoogleHomeStructure>,
        locale: String = detectLocale(query),
    ): GeminiHomeResponse.Answer {
        val lower = query.lowercase(Locale.ROOT)
        val all = structures.flatMap { it.allDevices() }
        val wantsLights = lower.containsAny("licht", "lampe", "light", "lamp")
        val wantsLocks = lower.containsAny("tür", "schloss", "lock", "door", "verriegel")
        val wantsTemp = lower.containsAny("temp", "heiz", "thermostat", "warm", "kalt", "degree", "grad")
        val rooms = matchRooms(lower, structures)
        val scoped = if (rooms.isEmpty()) all else all.filter { d -> rooms.any { it.id == d.roomId } }

        return when {
            wantsLights -> {
                val lights = scoped.filter { it.type == GoogleHomeDeviceType.LIGHT }
                val onLights = lights.filter { it.isOn }
                val text = if (onLights.isEmpty()) {
                    if (locale == "de") "Derzeit sind alle Lichter aus." else "All lights are currently off."
                } else {
                    val names = onLights.joinToString(", ") { it.name }
                    if (locale == "de") "${onLights.size} Licht(er) an: $names." else "${onLights.size} light(s) on: $names."
                }
                GeminiHomeResponse.Answer(text = text, matchedDevices = onLights)
            }
            wantsLocks -> {
                val locks = scoped.filter { it.trait<GoogleHomeTrait.Lock>() != null }
                val unlocked = locks.filter { it.isLocked == false }
                val text = if (unlocked.isEmpty()) {
                    if (locale == "de") "Alle Schlösser sind verriegelt." else "All locks are locked."
                } else {
                    val names = unlocked.joinToString(", ") { it.name }
                    if (locale == "de") "Entriegelt: $names." else "Unlocked: $names."
                }
                GeminiHomeResponse.Answer(text = text, matchedDevices = unlocked.ifEmpty { locks })
            }
            wantsTemp -> {
                val thermostats = scoped.filter { it.trait<GoogleHomeTrait.Thermostat>() != null }
                val summary = thermostats.joinToString("; ") { d ->
                    val t = d.trait<GoogleHomeTrait.Thermostat>()!!
                    "${d.name}: ${t.currentCelsius}°C → ${t.targetCelsius}°C"
                }
                val text = summary.ifBlank {
                    if (locale == "de") "Keine Thermostate gefunden." else "No thermostats found."
                }
                GeminiHomeResponse.Answer(text = text, matchedDevices = thermostats)
            }
            else -> {
                val online = scoped.count { it.isOnline }
                val onCount = scoped.count { it.isOn }
                val text = if (locale == "de") {
                    "$online/${scoped.size} Geräte online, $onCount aktiv."
                } else {
                    "$online/${scoped.size} devices online, $onCount active."
                }
                GeminiHomeResponse.Answer(text = text, matchedDevices = scoped.filter { it.isOn })
            }
        }
    }

    fun parseCommands(
        prompt: String,
        structures: List<GoogleHomeStructure>,
        locale: String = detectLocale(prompt),
    ): GeminiHomeResponse.Commands {
        val lower = prompt.lowercase(Locale.ROOT)
        val (includePart, excludePart) = splitExceptionClause(lower)
        val excludedRooms = matchRooms(excludePart, structures)
        val excludedIds = excludedRooms.map { it.id }.toSet()
        val allDevices = structures.flatMap { it.allDevices() }.filterNot { it.roomId in excludedIds }
        val allScope = includePart.containsAny("alle", "alles", "all ", "every")
        val targetRooms = matchRooms(includePart, structures)

        val percentMatch = PERCENT_REGEX.find(includePart)
        val tempMatch = TEMP_REGEX.find(includePart)
        val wantsLock = includePart.containsAny("verriegel", "abschließ", "abschliess", "lock")
        val wantsUnlock = includePart.containsAny("entriegel", "aufschließ", "aufschliess", "unlock")
        val wantsOff = includePart.containsAny(" aus", "ausschalt", "turn off", "switch off", "off") || includePart.endsWith("aus")
        val wantsOn = includePart.containsAny(" an", "ein", "einschalt", "turn on", "switch on", "on") || includePart.endsWith("an")
        val wantsLights = includePart.containsAny("licht", "lampe", "light", "lamp")

        val matched = when {
            wantsLock || wantsUnlock -> filterDevices(allDevices, targetRooms, includePart, allScope) {
                it.type == GoogleHomeDeviceType.LOCK || it.trait<GoogleHomeTrait.Lock>() != null
            }
            tempMatch != null -> filterDevices(allDevices, targetRooms, includePart, allScope) {
                it.type == GoogleHomeDeviceType.THERMOSTAT || it.trait<GoogleHomeTrait.Thermostat>() != null
            }
            percentMatch != null -> filterDevices(allDevices, targetRooms, includePart, allScope) {
                it.trait<GoogleHomeTrait.Brightness>() != null || it.type == GoogleHomeDeviceType.LIGHT
            }
            wantsLights -> filterDevices(allDevices, targetRooms, includePart, allScope) {
                it.type == GoogleHomeDeviceType.LIGHT
            }
            else -> filterDevices(allDevices, targetRooms, includePart, allScope) { it.trait<GoogleHomeTrait.OnOff>() != null }
        }

        val commands = matched.mapNotNull { dev ->
            when {
                wantsUnlock && dev.trait<GoogleHomeTrait.Lock>() != null ->
                    GoogleHomeCommand(dev.id, "lock", "unlock")
                wantsLock && dev.trait<GoogleHomeTrait.Lock>() != null ->
                    GoogleHomeCommand(dev.id, "lock", "lock")
                tempMatch != null && dev.trait<GoogleHomeTrait.Thermostat>() != null -> {
                    val deg = tempMatch.groupValues[1].replace(',', '.').toDoubleOrNull()?.coerceIn(5.0, 32.0) ?: return@mapNotNull null
                    GoogleHomeCommand(dev.id, "thermostat", "set_temperature", mapOf("celsius" to deg.toString()))
                }
                percentMatch != null -> {
                    val pct = percentMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 100) ?: return@mapNotNull null
                    GoogleHomeCommand(dev.id, "brightness", "set_brightness", mapOf("percent" to pct.toString()))
                }
                wantsOff -> GoogleHomeCommand(dev.id, "on_off", "turn_off")
                wantsOn -> GoogleHomeCommand(dev.id, "on_off", "turn_on")
                else -> null
            }
        }
        val excludedNames = excludedRooms.map { it.name }
        val summary = if (commands.isEmpty()) {
            ""
        } else if (locale == "de") {
            val excl = if (excludedNames.isNotEmpty()) " (außer ${excludedNames.joinToString(", ")})" else ""
            "${commands.size} Befehl(e) vorbereitet$excl."
        } else {
            val excl = if (excludedNames.isNotEmpty()) " (except ${excludedNames.joinToString(", ")})" else ""
            "Prepared ${commands.size} command(s)$excl."
        }
        return GeminiHomeResponse.Commands(commands = commands, summary = summary, excludedRoomNames = excludedNames)
    }

    fun buildAutomationDraft(
        prompt: String,
        structures: List<GoogleHomeStructure>,
        locale: String = detectLocale(prompt),
    ): GoogleHomeAutomationDraft {
        val lower = prompt.lowercase(Locale.ROOT)
        val timeMatch = TIME_REGEX.find(lower)
        val trigger = when {
            timeMatch != null -> {
                val hour = timeMatch.groupValues[1].toInt().coerceIn(0, 23)
                val min = timeMatch.groupValues[2].ifBlank { "00" }.toInt().coerceIn(0, 59)
                val formatted = "%02d:%02d".format(hour, min)
                GoogleHomeTrigger("time", if (locale == "de") "Täglich um $formatted" else "Daily at $formatted", cronOrTime = formatted)
            }
            lower.containsAny("sonnenuntergang", "sunset", "dusk") ->
                GoogleHomeTrigger("sunset", if (locale == "de") "Bei Sonnenuntergang" else "At sunset", cronOrTime = "sunset")
            lower.containsAny("bewegung", "motion") ->
                GoogleHomeTrigger("motion", if (locale == "de") "Bei Bewegung" else "On motion detected")
            else -> GoogleHomeTrigger("manual", if (locale == "de") "Manueller Start" else "Manual start")
        }
        val clauses = lower.split(Regex("""\s+(?:und|and|then|dann|,)\s+"""))
        val deviceById = structures.flatMap { it.allDevices() }.associateBy { it.id }
        val actions = clauses.flatMap { clause ->
            parseCommands(clause, structures, locale).commands.map { cmd ->
                GoogleHomeActionSpec(
                    targetId = cmd.deviceId,
                    targetName = deviceById[cmd.deviceId]?.name ?: cmd.deviceId,
                    traitName = cmd.traitName,
                    command = cmd.command,
                    params = cmd.params,
                )
            }
        }.distinctBy { "${it.targetId}:${it.traitName}:${it.command}" }
        val warnings = buildList {
            if (actions.isEmpty()) add(if (locale == "de") "Keine passenden Geräte gefunden." else "No matching devices found.")
            if (actions.any { it.traitName == "lock" && it.command == "unlock" }) {
                add(if (locale == "de") "Automatisches Entriegeln erfordert Bestätigung." else "Auto-unlock requires confirmation.")
            }
        }
        val name = if (trigger.cronOrTime != null) "${trigger.cronOrTime} – ${prompt.take(32).trim()}" else prompt.take(40).trim()
        return GoogleHomeAutomationDraft(
            name = name,
            originalPrompt = prompt,
            locale = locale,
            trigger = trigger,
            actions = actions,
            warnings = warnings,
            confidence = if (actions.isNotEmpty() && trigger.type != "manual") 0.9 else if (actions.isNotEmpty()) 0.65 else 0.2,
        )
    }

    fun buildHomeBrief(
        structures: List<GoogleHomeStructure>,
        events: List<CameraEventEntry>,
        locale: String = "en",
    ): HomeBriefSummary {
        val all = structures.flatMap { it.allDevices() }
        val activeLights = all.count { it.type == GoogleHomeDeviceType.LIGHT && it.isOn }
        val unlockedLocks = all.count { it.isLocked == false }
        val packages = events.count { it.eventType.equals("package", true) || "package" in it.labels }
        val highlights = buildList {
            add(if (locale == "de") "$activeLights Licht(er) aktiv" else "$activeLights light(s) active")
            if (unlockedLocks > 0) add(if (locale == "de") "$unlockedLocks Schloss/Schlösser entriegelt" else "$unlockedLocks lock(s) unlocked")
            if (packages > 0) add(if (locale == "de") "$packages Paket-Ereignis(se)" else "$packages package event(s)")
            events.sortedByDescending { it.timestampMs }.take(2).forEach { add("${it.deviceName}: ${it.summary}") }
        }
        val headline = if (locale == "de") {
            "Home Brief: $activeLights Lichter an, ${events.size} Ereignisse"
        } else {
            "Home Brief: $activeLights lights on, ${events.size} events"
        }
        return HomeBriefSummary(headline, highlights, activeLights, unlockedLocks, events.size, clockMs(), locale)
    }

    fun searchEvents(
        query: String,
        events: List<CameraEventEntry>,
        locale: String = detectLocale(query),
    ): GeminiHomeResponse.Answer {
        val lower = query.lowercase(Locale.ROOT)
        val keywords = EVENT_KEYWORD_MAP.entries.filter { (token, _) -> lower.contains(token) }.map { it.value }.toSet()
        val matched = events.filter { ev ->
            if (keywords.isEmpty()) true
            else ev.eventType.lowercase(Locale.ROOT) in keywords ||
                ev.labels.any { it.lowercase(Locale.ROOT) in keywords } ||
                keywords.any { ev.summary.lowercase(Locale.ROOT).contains(it) }
        }.sortedByDescending { it.timestampMs }
        val text = if (matched.isEmpty()) {
            if (locale == "de") "Keine passenden Kamera-Ereignisse gefunden." else "No matching camera events found."
        } else {
            val preview = matched.take(3).joinToString("; ") { "${it.deviceName}: ${it.summary}" }
            if (locale == "de") "${matched.size} Ereignis(se) gefunden: $preview" else "Found ${matched.size} event(s): $preview"
        }
        return GeminiHomeResponse.Answer(text = text, matchedEvents = matched)
    }

    fun detectLocale(text: String): String {
        val lower = text.lowercase(Locale.ROOT)
        return if (GERMAN_MARKERS.any { lower.contains(it) }) "de" else "en"
    }

    private fun splitExceptionClause(lower: String): Pair<String, String> {
        val match = EXCEPTION_REGEX.find(lower) ?: return lower to ""
        val before = lower.substring(0, match.range.first).trim()
        val tail = lower.substring(match.range.last + 1).trim()
        val trailingVerb = TRAILING_ACTION_REGEX.find(tail)
        return if (trailingVerb != null) {
            "$before ${trailingVerb.value}".trim() to tail.substring(0, trailingVerb.range.first).trim()
        } else {
            before to tail
        }
    }

    private fun matchRooms(text: String, structures: List<GoogleHomeStructure>): List<GoogleHomeRoom> {
        if (text.isBlank()) return emptyList()
        return structures.flatMap { it.rooms }.filter { room ->
            text.contains(room.name.lowercase(Locale.ROOT))
        }
    }

    private fun filterDevices(
        devices: List<GoogleHomeDevice>,
        rooms: List<GoogleHomeRoom>,
        text: String,
        allScope: Boolean,
        predicate: (GoogleHomeDevice) -> Boolean,
    ): List<GoogleHomeDevice> {
        val candidates = devices.filter(predicate)
        val exact = candidates.filter { text.contains(it.name.lowercase(Locale.ROOT)) }
        if (exact.isNotEmpty() && !allScope) return exact
        if (rooms.isNotEmpty()) return candidates.filter { d -> rooms.any { it.id == d.roomId } }
        return if (allScope) candidates else exact
    }

    private fun isAutomationPrompt(lower: String): Boolean =
        lower.containsAny("help me create", "automation", "automatisierung", "abends um", "jeden tag", "every day", "sonnenuntergang", "sunset") ||
            (TIME_REGEX.containsMatchIn(lower) && lower.containsAny("und ", "and "))

    private fun isEventQuery(lower: String): Boolean =
        lower.containsAny("paket", "package", "delivery", "geliefert", "camera", "kamera", "doorbell", "klingel", "motion", "bewegung", "person", "brief")

    private fun isStateQuery(lower: String): Boolean =
        lower.endsWith("?") || lower.startsWith("welche") || lower.startsWith("which") ||
            lower.startsWith("what") || lower.startsWith("was ") || lower.startsWith("is ") ||
            lower.startsWith("are ") || lower.startsWith("ist ") || lower.startsWith("sind ")

    private fun buildSystemPrompt(structures: List<GoogleHomeStructure>, locale: String): String {
        val devices = structures.flatMap { it.allDevices() }.joinToString(", ") { "${it.name}(${it.type.wireName},on=${it.isOn})" }
        return "You are Gemini for Home. Respond concisely in $locale. Devices: $devices"
    }

    private fun String.containsAny(vararg needles: String): Boolean = needles.any { this.contains(it) }

    private companion object {
        val EXCEPTION_REGEX = Regex("""\b(?:außer|ausser|ohne|except|excluding)\b""")
        val TRAILING_ACTION_REGEX = Regex("""\b(?:aus|an|ein|ausschalten|einschalten|verriegeln|entriegeln|off|on)\s*$""")
        val PERCENT_REGEX = Regex("""(\d{1,3})\s*%""")
        val TEMP_REGEX = Regex("""(\d{1,2}(?:[.,]\d)?)\s*(?:°c|°|grad|degrees?)""")
        val TIME_REGEX = Regex("""\b(\d{1,2})(?::(\d{2}))?\s*(?:uhr|am|pm)\b""")
        val GERMAN_MARKERS = listOf("welche", "lichter", "außer", "ausser", "küche", "wohnzimmer", "haustür", "verriegel", "uhr", "paket", "geliefert", "abends", "sind", "derzeit")
        val EVENT_KEYWORD_MAP = mapOf(
            "paket" to "package", "package" to "package", "delivery" to "package", "geliefert" to "package",
            "person" to "person", "bewegung" to "motion", "motion" to "motion",
            "klingel" to "doorbell", "doorbell" to "doorbell", "auto" to "vehicle", "vehicle" to "vehicle",
        )
    }
}
