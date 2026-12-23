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
        val onClick: (() -> Unit)? = null,
    ) : SettingsEntry

    companion object {
        val ALL_FORM_FACTORS: Set<SettingsFormFactor> = setOf(SettingsFormFactor.PHONE, SettingsFormFactor.TV)
    }
}

data class SettingsCardGroup(
    val id: String,
    val title: String? = null,
    val entries: List<SettingsEntry>,
)

data class SettingsSection(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val iconKey: String = "settings",
    val iconTint: SettingsTone = SettingsTone.PRIMARY,
    val groups: List<SettingsCardGroup>,
    val order: Int = 0,
    val osQuickChips: List<SettingsEntry.OsSystemEntry> = emptyList(),
    val keywords: List<String> = emptyList(),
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
) {
    /**
     * Orders sections using the canonical Google TV Streamer hierarchy:
     * 1. Android OS Settings, 2. Launcher, 3. Remote Control (Tellyscope),
     * 4. Media Hub (Revera), 5. Hermes & Virtual Apps, 6. Updates & About.
     */
    fun orderedForTv(): List<SettingsSection> {
        val rank = tvTopLevelOrder.withIndex().associate { (index, id) -> id to index }
        return sections.sortedWith(compareBy({ rank[it.id] ?: Int.MAX_VALUE }, { it.order }))
    }

    fun orderedForPhone(): List<SettingsSection> = sections.sortedBy { it.order }

    companion object {
        const val SECTION_ANDROID_OS = "android_os_settings"
        const val SECTION_LAUNCHER = "launcher"
        const val SECTION_TV_REMOTE = "tv_remote"
        const val SECTION_MEDIA_HUB = "media_hub"
        const val SECTION_HERMES_VIRTUAL_APPS = "hermes_virtual_apps"
        const val SECTION_UPDATES_ABOUT = "updates_about"

        val DefaultTvTopLevelOrder: List<String> = listOf(
            SECTION_ANDROID_OS,
            SECTION_LAUNCHER,
            SECTION_TV_REMOTE,
            SECTION_MEDIA_HUB,
            SECTION_HERMES_VIRTUAL_APPS,
            SECTION_UPDATES_ABOUT,
        )
    }
}

/**
 * Pure-JVM corner spec for Pixel 11 Pro M3 Expressive segmented card groups
 * (28.dp outer corners, 4.dp inner corners, 2.dp gap).
 */
data class SegmentedCornerRadiiDp(
    val topStart: Float,
    val topEnd: Float,
    val bottomEnd: Float,
    val bottomStart: Float,
)

object SettingsSegmentedShapeSpec {
    const val OUTER_RADIUS_DP = 28f
    const val INNER_RADIUS_DP = 4f
    const val ITEM_GAP_DP = 2f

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
}
