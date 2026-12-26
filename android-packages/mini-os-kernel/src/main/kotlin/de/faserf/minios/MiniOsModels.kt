// SPDX-License-Identifier: MIT
package de.faserf.minios

import de.faserf.plugin.PluginAudioTrack
import de.faserf.plugin.PluginAvailability
import de.faserf.plugin.PluginKind
import de.faserf.plugin.PluginMediaItem
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginPlatformMode
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.VirtualAppContribution

/**
 * Target platform identity consumed by the Mini-OS kernel.
 */
typealias MiniOsPlatform = PluginPlatform

/**
 * Diagnostic summary returned by [MiniOsBootCoordinator.boot].
 */
data class MiniOsBootReport(
    val platform: MiniOsPlatform,
    val registeredCount: Int,
    val activeCount: Int,
    val protectedCount: Int,
    val softUninstalledCount: Int,
    val disabledCount: Int,
    val platformFilteredCount: Int,
    val unmetDependencies: Map<String, List<String>> = emptyMap(),
    val bootTimestampMs: Long = 0L,
)

/**
 * Resolved runtime surface descriptor for a single registered plugin on a given platform.
 */
data class MiniOsPluginSurface(
    val slug: String,
    val name: String,
    val kind: PluginKind,
    val category: String,
    val installed: Boolean,
    val enabled: Boolean,
    val effectiveActive: Boolean,
    val isProtected: Boolean,
    val supportedPlatforms: List<PluginPlatform>,
    val virtualAppId: String?,
    val declaredFacets: List<String>,
    val deepLink: String?,
    val platformMode: PluginPlatformMode = PluginPlatformMode.NATIVE,
    val availability: PluginAvailability = PluginAvailability.DEFAULT_ON,
    val companionRequirements: List<String> = emptyList(),
)

/**
 * Snapshot state emitted by [MiniOsKernel.state].
 */
data class MiniOsKernelState(
    val platform: MiniOsPlatform,
    val booted: Boolean = false,
    val activePluginSlugs: Set<String> = emptySet(),
    val installedPluginSlugs: Set<String> = emptySet(),
    val surfaces: List<MiniOsPluginSurface> = emptyList(),
    val virtualApps: List<VirtualAppContribution> = emptyList(),
    val lastBootReport: MiniOsBootReport? = null,
)

/**
 * Aggregated cross-facet search result produced by [MiniOsUniversalSearchBus.search].
 */
data class MiniOsSearchResult(
    val query: String,
    val hits: List<PluginSearchHit> = emptyList(),
    val connectorHits: List<PluginSearchHit> = emptyList(),
    val mediaHits: List<PluginMediaItem> = emptyList(),
    val audioHits: List<PluginAudioTrack> = emptyList(),
    val errors: Map<String, String> = emptyMap(),
)
