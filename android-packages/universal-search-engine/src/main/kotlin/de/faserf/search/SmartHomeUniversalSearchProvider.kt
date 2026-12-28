// SPDX-License-Identifier: MIT
package de.faserf.search

import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.ecosystem.ha.HaLiveServiceActions
import java.util.Locale

/**
 * Pure-JVM Home Assistant Universal Search provider shared across Phone, TV, and Desktop.
 * - Strictly excludes hidden, disabled, restored, and `config`/`diagnostic` category entities
 *   (matching Home Assistant's own UI parity) plus noisy infra switches.
 * - Surfaces real devices with inline controls, `scene`/`script` 1-tap actions, and Area cards.
 */
class SmartHomeUniversalSearchProvider(
    private val entitiesSnapshot: () -> List<HaLiveEntity>,
    private val excludedPatternsProvider: () -> Set<String> = { emptySet() },
    private val germanLabels: Boolean = true,
    private val onToggle: (entityId: String) -> Unit = {},
    private val onSetBrightness: (entityId: String, pct: Int) -> Unit = { _, _ -> },
    private val onSetClimateDelta: (entityId: String, targetTemp: Double) -> Unit = { _, _ -> },
    private val onSetCover: (entityId: String, open: Boolean) -> Unit = { _, _ -> },
    private val onMediaPlayPause: (entityId: String) -> Unit = {},
    private val onSetLock: (entityId: String, lock: Boolean) -> Unit = { _, _ -> },
    private val onToggleArea: (areaName: String, entityIds: List<String>, turnOn: Boolean) -> Unit = { _, _, _ -> },
) : UniversalSearchProvider {
    override val id: String = "smart_home_devices"
    override val scope: SearchScope = SearchScope.SMART_HOME
    override val isAsync: Boolean = false
    override val supportsEmptyExplicitCommand: Boolean = true

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        val q = query.cleanQuery.trim()
        if (q.isEmpty() && !query.isExplicitCommand) return emptyList()

        val filtered = HaEntityNoiseFilter.filterSearchable(
            entities = entitiesSnapshot(),
            excludedPatterns = excludedPatternsProvider(),
            includeScenesAndScripts = true,
        )
        if (filtered.isEmpty()) return emptyList()

        val areaItems = buildAreaItems(filtered, q, query.isExplicitCommand)
        val deviceItems = filtered.mapNotNull { entity ->
            val score = scoreEntity(entity, q, query.isExplicitCommand) ?: return@mapNotNull null
            toSearchItem(entity, score)
        }

        val combined = (areaItems + deviceItems).sortedWith(
            compareByDescending<UniversalSearchItem> { it.baseScore }
                .thenBy { it.title.lowercase(Locale.ROOT) },
        )
        return combined.take(if (query.isExplicitCommand) 20 else 8)
    }

    private fun buildAreaItems(
        entities: List<HaLiveEntity>,
        q: String,
        explicit: Boolean,
    ): List<UniversalSearchItem> {
        val grouped = entities
            .filter { it.areaName.isNotBlank() && it.domain in HaLiveServiceActions.INTERACTIVE_DEVICE_DOMAINS }
            .groupBy { it.areaName.trim() }
        if (grouped.isEmpty()) return emptyList()

        return grouped.mapNotNull { (areaName, members) ->
            if (members.size < 2) return@mapNotNull null
            val score = if (q.isEmpty()) {
                if (explicit) 78.0 else return@mapNotNull null
            } else {
                val raw = CusmSearchScorer.scoreNormalized(
                    query = q,
                    label = areaName,
                    keywords = "raum room area zimmer bereich",
                )
                if (raw <= 0.0) return@mapNotNull null
                (raw - 4.0).coerceIn(60.0, 118.0)
            }
            val activeCount = members.count { isEntityActive(it) }
            val anyOn = activeCount > 0
            val subtitle = if (germanLabels) {
                "${members.size} Geräte · $activeCount an"
            } else {
                "${members.size} devices · $activeCount on"
            }
            val entityIds = members.map { it.entityId }
            UniversalSearchItem(
                id = "ha_area:${areaName.lowercase(Locale.ROOT)}",
                kind = SearchResultKind.HA_AREA,
                scope = SearchScope.SMART_HOME,
                title = areaName,
                subtitle = subtitle,
                badge = if (anyOn) "$activeCount AN" else null,
                iconKey = "area",
                baseScore = score,
                inlineControl = InlineControl.Toggle(
                    checked = anyOn,
                    onToggle = { onToggleArea(areaName, entityIds, !anyOn) },
                ),
                payload = areaName,
                onPrimaryAction = { onToggleArea(areaName, entityIds, !anyOn) },
            )
        }
    }

    private fun toSearchItem(entity: HaLiveEntity, score: Double): UniversalSearchItem {
        val isSceneOrScript = entity.domain == "scene" || entity.domain == "script"
        val isActive = isEntityActive(entity)
        val room = entity.areaName.takeIf { it.isNotBlank() }
        val subtitle = buildList {
            if (room != null) add(room)
            add(domainLabel(entity.domain, germanLabels))
            if (!isSceneOrScript) add(entity.detail.ifBlank { entity.state.uppercase(Locale.ROOT) })
        }.joinToString(" · ")

        if (isSceneOrScript) {
            val badge = if (entity.domain == "scene") {
                if (germanLabels) "SZENE" else "SCENE"
            } else {
                if (germanLabels) "SKRIPT" else "SCRIPT"
            }
            val actionLabel = if (germanLabels) "Start" else "Run"
            return UniversalSearchItem(
                id = "ha:${entity.entityId}",
                kind = SearchResultKind.HA_SCENE_SCRIPT,
                scope = SearchScope.SMART_HOME,
                title = entity.name,
                subtitle = subtitle,
                badge = badge,
                iconKey = entity.domain,
                baseScore = score,
                inlineControl = InlineControl.QuickActions(
                    listOf(SearchSecondaryAction("run", actionLabel, "play") { onToggle(entity.entityId) }),
                ),
                payload = entity,
                onPrimaryAction = { onToggle(entity.entityId) },
            )
        }

        val control: InlineControl = when (entity.domain) {
            "light" -> {
                val pct = if (entity.brightness >= 0) (entity.brightness * 100 / 255).coerceIn(1, 100) else -1
                InlineControl.LightSlider(
                    isOn = entity.state == "on",
                    brightnessPct = pct,
                    onToggle = { onToggle(entity.entityId) },
                    onBrightnessChange = { next -> onSetBrightness(entity.entityId, next) },
                )
            }
            "climate" -> {
                val target = entity.targetTemp ?: entity.currentTemp.toDoubleOrNull() ?: 21.0
                InlineControl.ClimateStep(
                    currentTemp = entity.currentTemp,
                    targetTemp = target,
                    mode = entity.state,
                    onDelta = { delta -> onSetClimateDelta(entity.entityId, target + delta) },
                    onToggle = { onToggle(entity.entityId) },
                )
            }
            "cover" -> InlineControl.CoverControls(
                isOpen = entity.state == "open" || entity.state == "opening",
                onOpen = { onSetCover(entity.entityId, true) },
                onClose = { onSetCover(entity.entityId, false) },
            )
            "media_player" -> InlineControl.MediaTransport(
                isPlaying = entity.state == "playing",
                onPlayPause = { onMediaPlayPause(entity.entityId) },
            )
            "lock" -> InlineControl.Toggle(
                checked = entity.state == "locked",
                onToggle = { onSetLock(entity.entityId, entity.state != "locked") },
            )
            else -> InlineControl.Toggle(
                checked = isActive,
                onToggle = { onToggle(entity.entityId) },
            )
        }

        return UniversalSearchItem(
            id = "ha:${entity.entityId}",
            kind = SearchResultKind.HA_DEVICE,
            scope = SearchScope.SMART_HOME,
            title = entity.name,
            subtitle = subtitle,
            badge = if (isActive) (if (germanLabels) "AN" else "ON") else null,
            iconKey = entity.domain,
            baseScore = score,
            inlineControl = control,
            payload = entity,
            onPrimaryAction = { onToggle(entity.entityId) },
        )
    }

    private fun scoreEntity(entity: HaLiveEntity, q: String, explicit: Boolean): Double? {
        if (q.isEmpty()) {
            if (!explicit) return null
            val activeBoost = if (isEntityActive(entity)) 22.0 else 0.0
            return 72.0 + activeBoost + domainAndAreaAdjustment(entity)
        }
        val raw = CusmSearchScorer.scoreNormalized(
            query = q,
            label = entity.name,
            keywords = "${entity.entityId} ${entity.areaName} ${entity.domain}",
            aliases = domainSynonyms[entity.domain].orEmpty(),
        )
        if (raw <= 0.0) return null
        val adjusted = raw + domainAndAreaAdjustment(entity) + if (isEntityActive(entity)) 4.0 else 0.0
        return adjusted.coerceIn(10.0, 128.0)
    }

    private fun domainAndAreaAdjustment(entity: HaLiveEntity): Double {
        var delta = 0.0
        if (entity.areaName.isNotBlank()) delta += 12.0
        when (entity.domain) {
            "light", "climate", "cover", "scene", "media_player" -> delta += 8.0
            "switch" -> if (entity.areaName.isBlank()) delta -= 18.0
        }
        return delta
    }

    private fun isEntityActive(entity: HaLiveEntity): Boolean =
        entity.state == "on" || entity.state == "playing" || entity.state == "open" || entity.state == "cleaning"

    companion object {
        private val domainSynonyms = mapOf(
            "light" to listOf("light", "licht", "lampe", "led", "leds", "beleuchtung", "spot"),
            "switch" to listOf("switch", "steckdose", "schalter", "plug", "strom"),
            "fan" to listOf("fan", "ventilator", "lüfter", "lufter"),
            "cover" to listOf("cover", "rollo", "rollladen", "jalousie", "vorhang", "blinds"),
            "climate" to listOf("climate", "heizung", "thermostat", "klima", "temperatur"),
            "media_player" to listOf("tv", "fernseher", "speaker", "box", "media", "player", "soundbar"),
            "lock" to listOf("lock", "schloss", "tür", "tur", "door"),
            "vacuum" to listOf("vacuum", "staubsauger", "sauger", "roborock", "valetudo"),
            "scene" to listOf("scene", "szene", "mood", "stimmung"),
            "script" to listOf("script", "skript", "routine", "aktion"),
        )

        private fun domainLabel(domain: String, german: Boolean): String = when (domain) {
            "light" -> if (german) "Licht" else "Light"
            "switch" -> if (german) "Schalter" else "Switch"
            "fan" -> if (german) "Ventilator" else "Fan"
            "cover" -> if (german) "Rollo" else "Cover"
            "climate" -> if (german) "Klima" else "Climate"
            "media_player" -> "Media"
            "lock" -> if (german) "Schloss" else "Lock"
            "vacuum" -> if (german) "Staubsauger" else "Vacuum"
            "scene" -> if (german) "Szene" else "Scene"
            "script" -> if (german) "Skript" else "Script"
            else -> domain
        }
    }
}
