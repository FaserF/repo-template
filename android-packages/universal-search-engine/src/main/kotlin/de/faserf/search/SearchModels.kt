// SPDX-License-Identifier: MIT
package de.faserf.search

/**
 * Search scope supporting both interactive filter chips and leading slash sub-commands
 * (`/ha`, `/set`, `/scrum`, `/hermes`, `/int`, `/fin`, `/doc`, `/m`, `/med`, `/play`, `/ai`, `/sys`, `/g`, `/c`, `/a`).
 */
enum class SearchScope(
    val id: String,
    val commandAliases: List<String>,
    val labelEn: String,
    val labelDe: String,
    val iconKey: String,
) {
    ALL("all", emptyList(), "All", "Alle", "search"),
    APPS("apps", listOf("/a", "/app", "/apps"), "Apps", "Apps", "apps"),
    SMART_HOME("smart_home", listOf("/ha", "/h", "/home", "/licht"), "Smart Home", "Smart Home", "light"),
    SETTINGS("settings", listOf("/set", "/s", "/cfg", "/settings"), "Settings", "Einstellungen", "settings"),
    SCRUM("scrum", listOf("/scrum", "/task", "/board", "/kanban", "/sprint"), "Scrum", "Scrum", "scrum"),
    HERMES("hermes", listOf("/hermes", "/wiki", "/mem", "/agent", "/chat"), "Hermes", "Hermes", "hermes"),
    INTEGRATIONS("integrations", listOf("/int", "/hub", "/conn"), "Integrations", "Integrationen", "integrations"),
    FINANCE("finance", listOf("/fin", "/f", "/geld", "/bill"), "Finance", "Finanzen", "finance"),
    PAPERLESS("paperless", listOf("/doc", "/pdf", "/p", "/docs"), "Docs", "Dokumente", "document"),
    MUSIC("music", listOf("/m", "/mus", "/song", "/spotify"), "Music", "Musik", "music"),
    MEDIA("media", listOf("/med", "/vid", "/jf", "/seerr", "/tv"), "Media", "Medien", "media"),
    STORE("store", listOf("/play", "/store", "/apk"), "Store", "Store", "store"),
    FILES("files", listOf("/file", "/files", "/datei", "/dl"), "Files", "Dateien", "document"),
    SYSTEM("system", listOf("/sys", "/cmd", "/os"), "System", "System", "system"),
    PEOPLE("people", listOf("/c", "/tel", "/call"), "People", "Kontakte", "person"),
    GOOGLE("google", listOf("/g", "/web", "/search"), "Google", "Google", "google"),
    AI("ai", listOf("/ai", "/ask", "/gemini"), "AI", "KI", "ai");

    fun label(german: Boolean): String = if (german) labelDe else labelEn

    val primaryCommand: String? get() = commandAliases.firstOrNull()
}

enum class SearchResultKind {
    APP,
    HA_DEVICE,
    HA_SCENE_SCRIPT,
    HA_AREA,
    LAUNCHER_SETTING,
    SCRUM_TASK,
    HERMES_MEMORY,
    HERMES_SESSION,
    HERMES_WIKI,
    INTEGRATED_APP,
    FINANCE_METRIC,
    FINANCE_INVOICE,
    PAPERLESS_DOC,
    MUSIC_TRACK,
    MEDIA_ITEM,
    STORE_APP,
    SYSTEM_ACTION,
    CALCULATOR_CONVERTER,
    CONTACT,
    APP_SHORTCUT,
    GOOGLE_SUGGESTION,
    PLUGIN_HIT,
    AI_ANSWER,
    LOCAL_FILE,
    CALENDAR_EVENT,
    INSTANT_ANSWER,
    IN_APP_SEARCH,
    DIRECT_URL,
    SYSTEM_SETTING,
}

data class UniversalSearchEngineConfig(
    val externalMinQueryLength: Int = 4,
    val externalDebounceMs: Long = 280L,
    val explicitExternalMinQueryLength: Int = 2,
    val explicitExternalDebounceMs: Long = 200L,
    val asyncTimeoutMs: Long = 2_400L,
    val appOnlyMaxQueryLength: Int = 2,
    val maxVisibleSections: Int = 4,
    val defaultSectionCap: Int = 4,
    val appsSectionCap: Int = 8,
    val explicitSectionCap: Int = 20,
    val relativeScoreCutoffRatio: Double = 0.52,
    val relativeScoreCutoffAnchor: Double = 85.0,
    val minAbsoluteScoreFloor: Double = 24.0,
    val zeroQueryMaxApps: Int = 6,
    val zeroQueryMaxRecents: Int = 5,
    val topHitThreshold: Double = 116.0,
    val explicitTopHitThreshold: Double = 80.0,
)

data class SearchSecondaryAction(
    val id: String,
    val label: String,
    val iconKey: String,
    val onClick: () -> Unit,
)

sealed interface InlineControl {
    data object None : InlineControl
    data class Toggle(val checked: Boolean, val onToggle: () -> Unit) : InlineControl
    data class LightSlider(
        val isOn: Boolean,
        val brightnessPct: Int,
        val onToggle: () -> Unit,
        val onBrightnessChange: (Int) -> Unit,
    ) : InlineControl
    data class ClimateStep(
        val currentTemp: String,
        val targetTemp: Double,
        val mode: String,
        val onDelta: (Double) -> Unit,
        val onToggle: () -> Unit,
    ) : InlineControl
    data class MediaTransport(
        val isPlaying: Boolean,
        val onPlayPause: () -> Unit,
    ) : InlineControl
    data class CoverControls(
        val isOpen: Boolean,
        val onOpen: () -> Unit,
        val onClose: () -> Unit,
    ) : InlineControl
    data class QuickActions(
        val actions: List<SearchSecondaryAction>,
    ) : InlineControl
}

data class UniversalSearchItem(
    val id: String,
    val kind: SearchResultKind,
    val scope: SearchScope,
    val title: String,
    val subtitle: String = "",
    val badge: String? = null,
    val iconKey: String = "",
    val imageUrl: String? = null,
    val baseScore: Double = 0.0,
    val inlineControl: InlineControl = InlineControl.None,
    val payload: Any? = null,
    val onPrimaryAction: () -> Unit = {},
)

data class SearchSectionGroup(
    val scope: SearchScope,
    val title: String,
    val items: List<UniversalSearchItem>,
    val sectionScore: Double,
    val totalAvailableCount: Int = items.size,
    val overflowItems: List<UniversalSearchItem> = emptyList(),
)

data class ParsedSearchQuery(
    val raw: String,
    val cleanQuery: String,
    val scope: SearchScope,
    val isExplicitCommand: Boolean,
    val isAiQuestion: Boolean,
    val showCommandPalette: Boolean = false,
)

data class UniversalSearchState(
    val parsed: ParsedSearchQuery = ParsedSearchQuery("", "", SearchScope.ALL, false, false),
    val topHit: UniversalSearchItem? = null,
    val sections: List<SearchSectionGroup> = emptyList(),
    val hiddenSections: List<SearchSectionGroup> = emptyList(),
    val zeroQueryApps: List<UniversalSearchItem> = emptyList(),
    val recentQueries: List<String> = emptyList(),
    val isAppOnlyMode: Boolean = false,
    val isLoadingLive: Boolean = false,
    val aiInlineAnswer: String? = null,
    val isAiAnswering: Boolean = false,
) {
    val isEmpty: Boolean get() = topHit == null && sections.isEmpty() && aiInlineAnswer.isNullOrBlank()
}

/** Provider SPI implemented by apps/modules (HA, Settings, Scrum, Hermes, Finance, Paperless, Media, etc.). */
interface UniversalSearchProvider {
    val id: String
    val scope: SearchScope
    val isAsync: Boolean get() = false
    val supportsEmptyExplicitCommand: Boolean get() = false
    suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem>
}
