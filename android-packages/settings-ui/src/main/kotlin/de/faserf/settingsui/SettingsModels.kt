// SPDX-License-Identifier: MIT
package de.faserf.settingsui

/**
 * Target device surface rendered from the same declarative [SettingsSchema].
 */
enum class SettingsFormFactor {
    PHONE,
    TV,
}

enum class SettingsTone {
    DEFAULT,
    PRIMARY,
    SUCCESS,
    WARNING,
    ERROR,
    INFO,
    TEAL,
    PURPLE,
    AMBER,
    CORAL,
}

enum class SettingsOsAction {
    ANDROID_SETTINGS,
    WIFI,
    DISPLAY_AND_SOUND,
    BLUETOOTH_AND_REMOTES,
    SCREENSAVER,
    APPS,
    SYSTEM,
    CUSTOM,
}

data class SettingsBadge(
    val label: String,
    val tone: SettingsTone = SettingsTone.INFO,
)

data class SettingsChoiceOption(
    val id: String,
    val label: String,
    val subtitle: String? = null,
)

/**
 * Declarative settings entry rendered as M3 Expressive rows on Phone
 * and inverse focus pills on Google TV Streamer.
 */
sealed interface SettingsEntry {
    val id: String
    val title: String
    val summary: String?
    val iconKey: String
    val iconTint: SettingsTone
    val keywords: List<String>
    val visibleOn: Set<SettingsFormFactor>
    val available: Boolean get() = true
    val unavailableReason: String? get() = null

    fun isVisibleOn(formFactor: SettingsFormFactor): Boolean = formFactor in visibleOn

    data class OsSystemEntry(
        override val id: String,
        override val title: String,
        override val summary: String? = null,
        override val iconKey: String = "android_settings",
        override val iconTint: SettingsTone = SettingsTone.INFO,
        val osAction: SettingsOsAction = SettingsOsAction.ANDROID_SETTINGS,
        override val keywords: List<String> = emptyList(),
        override val visibleOn: Set<SettingsFormFactor> = ALL_FORM_FACTORS,
        override val available: Boolean = true,
        override val unavailableReason: String? = null,
        val onOpen: () -> Unit = {},
    ) : SettingsEntry

    data class SubPage(
        override val id: String,
        override val title: String,
        override val summary: String? = null,
        override val iconKey: String = "settings",
        override val iconTint: SettingsTone = SettingsTone.PRIMARY,
        val badge: SettingsBadge? = null,
        val groups: List<SettingsCardGroup>,
        override val keywords: List<String> = emptyList(),
        override val visibleOn: Set<SettingsFormFactor> = ALL_FORM_FACTORS,
        override val available: Boolean = true,
        override val unavailableReason: String? = null,
    ) : SettingsEntry

    data class Toggle(
        override val id: String,
        override val title: String,
        override val summary: String? = null,
        val summaryOn: String? = null,
        val summaryOff: String? = null,
        override val iconKey: String = "tune",
        override val iconTint: SettingsTone = SettingsTone.TEAL,
        val checked: Boolean,
        val enabled: Boolean = true,
        override val keywords: List<String> = emptyList(),
        override val visibleOn: Set<SettingsFormFactor> = ALL_FORM_FACTORS,
        override val available: Boolean = true,
        override val unavailableReason: String? = null,
        val onCheckedChange: (Boolean) -> Unit = {},
    ) : SettingsEntry {
        fun resolvedSummary(): String? = if (checked) summaryOn ?: summary else summaryOff ?: summary
    }

    data class SingleChoice(
        override val id: String,
        override val title: String,
        override val summary: String? = null,
        override val iconKey: String = "list",
        override val iconTint: SettingsTone = SettingsTone.PURPLE,
        val selectedId: String,
        val options: List<SettingsChoiceOption>,
        override val keywords: List<String> = emptyList(),
        override val visibleOn: Set<SettingsFormFactor> = ALL_FORM_FACTORS,
        override val available: Boolean = true,
        override val unavailableReason: String? = null,
        val onSelect: (String) -> Unit = {},
    ) : SettingsEntry {
        fun selectedLabel(): String =
            options.firstOrNull { it.id == selectedId }?.label ?: summary.orEmpty()
    }

    data class Action(
        override val id: String,
        override val title: String,
        override val summary: String? = null,
        override val iconKey: String = "bolt",
        override val iconTint: SettingsTone = SettingsTone.DEFAULT,
        val badge: SettingsBadge? = null,
        val destructive: Boolean = false,
        override val keywords: List<String> = emptyList(),
        override val visibleOn: Set<SettingsFormFactor> = ALL_FORM_FACTORS,
        override val available: Boolean = true,
        override val unavailableReason: String? = null,
        val onClick: () -> Unit = {},
    ) : SettingsEntry

    data class SliderStep(
        override val id: String,
        override val title: String,
        override val summary: String? = null,
        override val iconKey: String = "sliders",
        override val iconTint: SettingsTone = SettingsTone.AMBER,
        val value: Float,
        val valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
        val steps: Int = 0,
        val valueFormatter: (Float) -> String = { "%.1f".format(it) },
        override val keywords: List<String> = emptyList(),
        override val visibleOn: Set<SettingsFormFactor> = ALL_FORM_FACTORS,
        override val available: Boolean = true,
        override val unavailableReason: String? = null,
        val onValueChange: (Float) -> Unit = {},
    ) : SettingsEntry

    data class StatusPill(
        override val id: String,
        override val title: String,
        override val summary: String? = null,
        val statusLabel: String,
        val tone: SettingsTone = SettingsTone.SUCCESS,
        override val iconKey: String = "status",
        override val iconTint: SettingsTone = tone,
        override val keywords: List<String> = emptyList(),
        override val visibleOn: Set<SettingsFormFactor> = ALL_FORM_FACTORS,
        override val available: Boolean = true,
        override val unavailableReason: String? = null,
        val onClick: (() -> Unit)? = null,
    ) : SettingsEntry

    data class TextInput(
        override val id: String,
        override val title: String,
        override val summary: String? = null,
        override val iconKey: String = "edit",
        override val iconTint: SettingsTone = SettingsTone.DEFAULT,
        val value: String = "",
        val placeholder: String = "",
        val isNumeric: Boolean = false,
        val validatorError: String? = null,
        override val keywords: List<String> = emptyList(),
        override val visibleOn: Set<SettingsFormFactor> = ALL_FORM_FACTORS,
        override val available: Boolean = true,
        override val unavailableReason: String? = null,
        val onValueChange: (String) -> Unit = {},
    ) : SettingsEntry

    data class SecretInput(
        override val id: String,
        override val title: String,
        override val summary: String? = null,
        override val iconKey: String = "key",
        override val iconTint: SettingsTone = SettingsTone.AMBER,
        val isConfigured: Boolean = false,
        val maskedHint: String? = null,
        override val keywords: List<String> = emptyList(),
        override val visibleOn: Set<SettingsFormFactor> = ALL_FORM_FACTORS,
        override val available: Boolean = true,
        override val unavailableReason: String? = null,
        val onSecretChange: (String) -> Unit = {},
        val onClear: (() -> Unit)? = null,
    ) : SettingsEntry

    data class ListInput(
        override val id: String,
        override val title: String,
        override val summary: String? = null,
        override val iconKey: String = "list",
        override val iconTint: SettingsTone = SettingsTone.TEAL,
        val values: List<String> = emptyList(),
        val suggestions: List<String> = emptyList(),
        override val keywords: List<String> = emptyList(),
        override val visibleOn: Set<SettingsFormFactor> = ALL_FORM_FACTORS,
        override val available: Boolean = true,
        override val unavailableReason: String? = null,
        val onValuesChange: (List<String>) -> Unit = {},
    ) : SettingsEntry

    data class CustomSlot(
        override val id: String,
        override val title: String,
        override val summary: String? = null,
        override val iconKey: String = "extension",
        override val iconTint: SettingsTone = SettingsTone.PURPLE,
        val slotKey: String,
        val fullBleed: Boolean = false,
        override val keywords: List<String> = emptyList(),
        override val visibleOn: Set<SettingsFormFactor> = ALL_FORM_FACTORS,
        override val available: Boolean = true,
        override val unavailableReason: String? = null,
    ) : SettingsEntry

    companion object {
        val ALL_FORM_FACTORS: Set<SettingsFormFactor> = setOf(SettingsFormFactor.PHONE, SettingsFormFactor.TV)
    }
}

data class SettingsCardGroup(
    val id: String,
    val title: String? = null,
    val entries: List<SettingsEntry>,
    val pluginSlug: String? = null,
    val isCommunityPlugin: Boolean = false,
)

data class SettingsDeviceTarget(
    val id: String,
    val name: String,
    val platform: String = "android",
    val online: Boolean = true,
    val isLocal: Boolean = false,
    val lastSeenLabel: String? = null,
)

data class SettingsDeviceSwitcher(
    val devices: List<SettingsDeviceTarget>,
    val selectedDeviceId: String,
    val onSelectDevice: (String) -> Unit,
    val statusLabel: String? = null,
)

data class SettingsSection(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val iconKey: String = "settings",
    val iconTint: SettingsTone = SettingsTone.PRIMARY,
    val badge: SettingsBadge? = null,
    val groups: List<SettingsCardGroup>,
    val order: Int = 0,
    val osQuickChips: List<SettingsEntry.OsSystemEntry> = emptyList(),
    val keywords: List<String> = emptyList(),
    val available: Boolean = true,
    val unavailableReason: String? = null,
    val categoryGroup: String? = null,
    val pluginSlug: String? = null,
    val isCommunityPlugin: Boolean = false,
)

data class SettingsAccountHeader(
    val displayName: String,
    val subtitle: String,
    val deviceLabel: String,
    val initials: String,
    val badge: SettingsBadge? = null,
    val onClick: (() -> Unit)? = null,
)

data class SettingsSchema(
    val sections: List<SettingsSection>,
    val accountHeader: SettingsAccountHeader? = null,
    val tvTopLevelOrder: List<String> = DefaultTvTopLevelOrder,
    val deviceSwitcher: SettingsDeviceSwitcher? = null,
) {
    /**
     * Orders sections using the canonical 5-pillar Google TV hierarchy
     * (`os_settings -> launcher_settings -> in_app_settings -> updates -> about`),
     * preserving [tvTopLevelOrder] ordering within the same pillar and placing
     * unavailable/not-installed sections at the very bottom.
     */
    fun orderedForTv(): List<SettingsSection> {
        val rank = tvTopLevelOrder.withIndex().associate { (index, id) -> id to index }
        return sections.sortedWith(
            compareBy(
                { !it.available },
                { SettingsTopPillars.classifySectionId(it.id)?.order ?: Int.MAX_VALUE },
                { rank[it.id] ?: Int.MAX_VALUE },
                { it.order },
            ),
        )
    }

    fun orderedForPhone(): List<SettingsSection> =
        sections.sortedWith(compareBy({ !it.available }, { it.order }))

    /** Resolves a section or nested [SettingsEntry.SubPage] frame by [frameId] from the live schema. */
    fun findFrameById(frameId: String, returnFocusEntryId: String? = null): SettingsNavFrame? {
        sections.firstOrNull { it.id == frameId }?.let { section ->
            return SettingsNavFrame(section.id, section.title, section.groups, returnFocusEntryId ?: section.id)
        }
        fun walkGroups(groups: List<SettingsCardGroup>): SettingsEntry.SubPage? {
            for (group in groups) {
                for (entry in group.entries) {
                    if (entry is SettingsEntry.SubPage) {
                        if (entry.id == frameId) return entry
                        walkGroups(entry.groups)?.let { return it }
                    }
                }
            }
            return null
        }
        for (section in sections) {
            walkGroups(section.groups)?.let { page ->
                return SettingsNavFrame(page.id, page.title, page.groups, returnFocusEntryId ?: page.id)
            }
        }
        return null
    }

    companion object {
        fun orderEntriesByAvailability(entries: List<SettingsEntry>): List<SettingsEntry> {
            val (avail, unavail) = entries.partition { it.available }
            return avail + unavail
        }
        const val SECTION_OS_SETTINGS = "os_settings"
        const val SECTION_LAUNCHER_SETTINGS = "launcher_settings"
        const val SECTION_IN_APP_SETTINGS = "in_app_settings"
        const val SECTION_UPDATES = "updates"
        const val SECTION_ABOUT = "about"

        // Legacy section ID constants preserved for backwards compatibility
        const val SECTION_ANDROID_OS = "android_os_settings"
        const val SECTION_LAUNCHER = "launcher"
        const val SECTION_TV_REMOTE = "tv_remote"
        const val SECTION_MEDIA_HUB = "media_hub"
        const val SECTION_HERMES_VIRTUAL_APPS = "hermes_virtual_apps"
        const val SECTION_UPDATES_ABOUT = "updates_about"

        val CanonicalFivePillarOrder: List<String> = listOf(
            SECTION_OS_SETTINGS,
            SECTION_LAUNCHER_SETTINGS,
            SECTION_IN_APP_SETTINGS,
            SECTION_UPDATES,
            SECTION_ABOUT,
        )

        val DefaultTvTopLevelOrder: List<String> = listOf(
            SECTION_OS_SETTINGS,
            SECTION_ANDROID_OS,
            SECTION_LAUNCHER_SETTINGS,
            SECTION_LAUNCHER,
            SECTION_IN_APP_SETTINGS,
            SECTION_TV_REMOTE,
            SECTION_MEDIA_HUB,
            SECTION_HERMES_VIRTUAL_APPS,
            SECTION_UPDATES,
            SECTION_UPDATES_ABOUT,
            SECTION_ABOUT,
        )
    }
}

/**
 * Pure-JVM corner spec for Pixel Android 17 M3 Expressive segmented card groups
 * (24.dp outer corners, 4.dp inner corners, 2.dp item gap, 16.dp group gap).
 */
data class SegmentedCornerRadiiDp(
    val topStart: Float,
    val topEnd: Float,
    val bottomEnd: Float,
    val bottomStart: Float,
)

object SettingsSegmentedShapeSpec {
    const val OUTER_RADIUS_DP = 24f
    const val INNER_RADIUS_DP = 4f
    const val ITEM_GAP_DP = 2f
    const val GROUP_GAP_DP = 16f

    fun cornersFor(index: Int, count: Int): SegmentedCornerRadiiDp {
        require(count > 0) { "Segmented group count must be > 0" }
        require(index in 0 until count) { "Index $index out of range 0..${count - 1}" }
        val isFirst = index == 0
        val isLast = index == count - 1
        val top = if (isFirst) OUTER_RADIUS_DP else INNER_RADIUS_DP
        val bottom = if (isLast) OUTER_RADIUS_DP else INNER_RADIUS_DP
        return SegmentedCornerRadiiDp(
            topStart = top,
            topEnd = top,
            bottomEnd = bottom,
            bottomStart = bottom,
        )
    }
}

/**
 * Immutable drill-down stack that tracks the invoking entry ID at each depth
 * for deterministic FocusRequester restoration on BACK / DPAD_LEFT.
 */
data class SettingsNavFrame(
    val id: String,
    val title: String,
    val groups: List<SettingsCardGroup>,
    val returnFocusEntryId: String? = null,
)

data class SettingsNavigationStack(
    val frames: List<SettingsNavFrame> = emptyList(),
) {
    val isAtRoot: Boolean get() = frames.isEmpty()
    val current: SettingsNavFrame? get() = frames.lastOrNull()
    val breadcrumbs: List<String> get() = frames.map { it.title }

    fun pushSection(section: SettingsSection, returnFocusId: String = section.id): SettingsNavigationStack =
        copy(frames = frames + SettingsNavFrame(section.id, section.title, section.groups, returnFocusId))

    fun pushSubPage(page: SettingsEntry.SubPage, returnFocusId: String = page.id): SettingsNavigationStack =
        copy(frames = frames + SettingsNavFrame(page.id, page.title, page.groups, returnFocusId))

    fun pop(): Pair<SettingsNavigationStack, String?> {
        if (frames.isEmpty()) return this to null
        val popped = frames.last()
        return copy(frames = frames.dropLast(1)) to popped.returnFocusEntryId
    }

    fun popToRoot(): SettingsNavigationStack = copy(frames = emptyList())

    /** Resolves the top frame against the latest [schema] so toggles/choices update live in place. */
    fun resolveCurrent(schema: SettingsSchema): SettingsNavFrame? {
        val top = frames.lastOrNull() ?: return null
        return schema.findFrameById(top.id, top.returnFocusEntryId) ?: top
    }

    /** Resolves breadcrumb titles against the latest [schema]. */
    fun resolveBreadcrumbs(schema: SettingsSchema): List<String> =
        frames.map { frame -> schema.findFrameById(frame.id)?.title ?: frame.title }
}
