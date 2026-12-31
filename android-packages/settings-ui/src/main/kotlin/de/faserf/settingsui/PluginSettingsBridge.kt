// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.LauncherPluginHost
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginOptionSpec
import de.faserf.plugin.PluginOptionType
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.PluginSettingsContribution
import de.faserf.plugin.PluginSettingsMountMode
import de.faserf.plugin.PluginSettingsPlacement
import de.faserf.plugin.PluginSettingsTrustPolicy
import de.faserf.plugin.PluginUiFormField
import de.faserf.plugin.PluginUiNode
import de.faserf.plugin.optionsReader

/**
 * Tier 1 & Tier 2 mapper converting [PluginManifest.schema] and [PluginUiNode] lists
 * into native [SettingsEntry] rows backed by [PluginConfigStore].
 */
object PluginSettingsAutoMapper {
    fun mapSchema(
        manifest: PluginManifest,
        configStore: PluginConfigStore,
        onAfterWrite: ((PluginManifest) -> Unit)? = null,
    ): List<SettingsEntry> {
        val reader = configStore.optionsReader(manifest)
        return manifest.schema.values.map { spec ->
            mapOptionSpec(manifest, spec, reader.raw(spec.key), configStore, onAfterWrite)
        }
    }

    fun mapOptionSpec(
        manifest: PluginManifest,
        spec: PluginOptionSpec,
        currentValue: Any?,
        configStore: PluginConfigStore,
        onAfterWrite: ((PluginManifest) -> Unit)? = null,
    ): SettingsEntry {
        val id = PluginSettingsTrustPolicy.namespaceId(manifest.slug, spec.key)
        val label = prettifyKey(spec.key)
        val keywords = listOf(manifest.slug, manifest.name, spec.key)

        return when {
            spec.type == PluginOptionType.BOOL -> {
                val checked = (currentValue as? Boolean) ?: (spec.defaultValue as? Boolean) ?: false
                SettingsEntry.Toggle(
                    id = id,
                    title = label,
                    checked = checked,
                    keywords = keywords,
                    onCheckedChange = { next ->
                        configStore.updateOptions(manifest, mapOf(spec.key to next))
                        onAfterWrite?.invoke(manifest)
                    },
                )
            }
            spec.type == PluginOptionType.LIST && spec.choices.isNotEmpty() -> {
                val selected = currentValue?.toString()
                    ?: spec.defaultValue?.toString()
                    ?: spec.choices.first()
                SettingsEntry.SingleChoice(
                    id = id,
                    title = label,
                    selectedId = selected,
                    options = spec.choices.map { SettingsChoiceOption(id = it, label = it) },
                    keywords = keywords,
                    onSelect = { next ->
                        configStore.updateOptions(manifest, mapOf(spec.key to next))
                        onAfterWrite?.invoke(manifest)
                    },
                )
            }
            spec.type == PluginOptionType.LIST -> {
                val values = coerceStringList(currentValue ?: spec.defaultValue)
                SettingsEntry.ListInput(
                    id = id,
                    title = label,
                    values = values,
                    suggestions = spec.choices,
                    keywords = keywords,
                    onValuesChange = { next ->
                        configStore.updateOptions(manifest, mapOf(spec.key to next))
                        onAfterWrite?.invoke(manifest)
                    },
                )
            }
            (spec.type == PluginOptionType.INT || spec.type == PluginOptionType.FLOAT) &&
                spec.min != null && spec.max != null -> {
                val min = spec.min!!.toFloat()
                val max = spec.max!!.toFloat()
                val raw = (currentValue as? Number)?.toFloat()
                    ?: (spec.defaultValue as? Number)?.toFloat()
                    ?: min
                val isInt = spec.type == PluginOptionType.INT
                val steps = if (isInt) ((max - min).toInt() - 1).coerceIn(0, 100) else 0
                SettingsEntry.SliderStep(
                    id = id,
                    title = label,
                    value = raw.coerceIn(min, max),
                    valueRange = min..max,
                    steps = steps,
                    valueFormatter = { v -> if (isInt) v.toInt().toString() else "%.1f".format(v) },
                    keywords = keywords,
                    onValueChange = { next ->
                        val boxed: Any = if (isInt) next.toInt() else next.toDouble()
                        configStore.updateOptions(manifest, mapOf(spec.key to boxed))
                        onAfterWrite?.invoke(manifest)
                    },
                )
            }
            spec.type == PluginOptionType.PASSWORD || spec.isSecret -> {
                val configured = !configStore.getSecret(manifest.slug, spec.key).isNullOrBlank()
                SettingsEntry.SecretInput(
                    id = id,
                    title = label,
                    iconKey = "key",
                    isConfigured = configured,
                    maskedHint = if (configured) "Configured" else null,
                    keywords = keywords,
                    onSecretChange = { next ->
                        if (next.isBlank()) {
                            configStore.removeSecret(manifest.slug, spec.key)
                        } else {
                            configStore.putSecret(manifest.slug, spec.key, next)
                        }
                        onAfterWrite?.invoke(manifest)
                    },
                    onClear = {
                        configStore.removeSecret(manifest.slug, spec.key)
                        onAfterWrite?.invoke(manifest)
                    },
                )
            }
            (spec.type == PluginOptionType.STR || spec.type == PluginOptionType.URL) &&
                spec.choices.isNotEmpty() -> {
                val selected = currentValue?.toString()
                    ?: spec.defaultValue?.toString()
                    ?: spec.choices.first()
                SettingsEntry.SingleChoice(
                    id = id,
                    title = label,
                    selectedId = selected,
                    options = spec.choices.map { SettingsChoiceOption(id = it, label = it) },
                    keywords = keywords,
                    onSelect = { next ->
                        configStore.updateOptions(manifest, mapOf(spec.key to next))
                        onAfterWrite?.invoke(manifest)
                    },
                )
            }
            else -> {
                val strVal = currentValue?.toString() ?: spec.defaultValue?.toString().orEmpty()
                val isNumeric = spec.type == PluginOptionType.INT || spec.type == PluginOptionType.FLOAT
                SettingsEntry.TextInput(
                    id = id,
                    title = label,
                    value = strVal,
                    placeholder = spec.defaultValue?.toString().orEmpty(),
                    isNumeric = isNumeric,
                    keywords = keywords,
                    onValueChange = { next ->
                        val boxed: Any = when (spec.type) {
                            PluginOptionType.INT -> next.trim().toIntOrNull() ?: next
                            PluginOptionType.FLOAT -> next.trim().toDoubleOrNull() ?: next
                            else -> next
                        }
                        configStore.updateOptions(manifest, mapOf(spec.key to boxed))
                        onAfterWrite?.invoke(manifest)
                    },
                )
            }
        }
    }

    fun mapUiNodes(
        manifest: PluginManifest,
        nodes: List<PluginUiNode>,
        configStore: PluginConfigStore,
        onAction: ((actionId: String, deepLink: String?) -> Unit)? = null,
        onAfterWrite: ((PluginManifest) -> Unit)? = null,
    ): List<SettingsEntry> = buildList {
        val reader = configStore.optionsReader(manifest)
        for ((nodeIdx, node) in nodes.withIndex()) {
            when (node) {
                is PluginUiNode.ActionRow -> {
                    for (action in node.actions) {
                        add(
                            SettingsEntry.Action(
                                id = PluginSettingsTrustPolicy.namespaceId(manifest.slug, "action_${action.id}"),
                                title = action.label,
                                iconKey = "bolt",
                                iconTint = if (action.primary) SettingsTone.PRIMARY else SettingsTone.DEFAULT,
                                keywords = listOf(manifest.slug, manifest.name, action.id),
                                onClick = { onAction?.invoke(action.id, action.deepLink) },
                            ),
                        )
                    }
                }
                is PluginUiNode.StatRow -> {
                    for ((statIdx, stat) in node.stats.withIndex()) {
                        add(
                            SettingsEntry.StatusPill(
                                id = PluginSettingsTrustPolicy.namespaceId(manifest.slug, "stat_${nodeIdx}_$statIdx"),
                                title = stat.label,
                                summary = stat.trend,
                                statusLabel = stat.value,
                                tone = SettingsTone.INFO,
                                keywords = listOf(manifest.slug, manifest.name, stat.label),
                            ),
                        )
                    }
                }
                is PluginUiNode.FormSection -> {
                    for (field in node.fields) {
                        add(mapFormField(manifest, field, reader.raw(field.key), configStore, onAfterWrite))
                    }
                }
                else -> Unit
            }
        }
    }

    private fun mapFormField(
        manifest: PluginManifest,
        field: PluginUiFormField,
        storedValue: Any?,
        configStore: PluginConfigStore,
        onAfterWrite: ((PluginManifest) -> Unit)?,
    ): SettingsEntry {
        val syntheticSpec = PluginOptionSpec(
            key = field.key,
            type = field.type,
            required = false,
            choices = field.choices,
            defaultValue = field.value,
            isSecret = field.type == PluginOptionType.PASSWORD,
        )
        val effective = storedValue ?: field.value
        val base = mapOptionSpec(manifest, syntheticSpec, effective, configStore, onAfterWrite)
        return when (base) {
            is SettingsEntry.Toggle -> base.copy(title = field.label)
            is SettingsEntry.SingleChoice -> base.copy(title = field.label)
            is SettingsEntry.SliderStep -> base.copy(title = field.label)
            is SettingsEntry.TextInput -> base.copy(title = field.label)
            is SettingsEntry.SecretInput -> base.copy(title = field.label)
            is SettingsEntry.ListInput -> base.copy(title = field.label)
            else -> base
        }
    }

    private fun coerceStringList(raw: Any?): List<String> = when (raw) {
        is List<*> -> raw.mapNotNull { it?.toString()?.trim()?.ifEmpty { null } }
        is String -> raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        else -> emptyList()
    }

    private fun prettifyKey(key: String): String =
        key.replace('_', ' ').replace('-', ' ')
            .split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part -> part.replaceFirstChar { it.uppercaseChar() } }
}

/**
 * Resolves Tier 3 (`settingsFacet()`), Tier 2 (`manifest.settingsUi`), and Tier 1 (`manifest.schema`)
 * contributions from active plugins in [PluginRegistry], enforces [PluginSettingsTrustPolicy],
 * and merges them into a base [SettingsSchema].
 */
object PluginSettingsAggregator {
    private data class ResolvedContribution(
        val manifest: PluginManifest,
        val contribution: PluginSettingsContribution,
        val entries: List<SettingsEntry>,
    )

    fun mergeIntoSchema(
        baseSchema: SettingsSchema,
        registry: PluginRegistry,
        configStore: PluginConfigStore,
        host: LauncherPluginHost? = null,
        platform: PluginPlatform? = null,
        onAction: ((pluginSlug: String, actionId: String, deepLink: String?) -> Unit)? = null,
        onAfterWrite: ((PluginManifest) -> Unit)? = null,
    ): SettingsSchema {
        val activePlugins = registry.activePlugins(configStore, platform)
        if (activePlugins.isEmpty()) return baseSchema

        val resolved = activePlugins.flatMap { plugin ->
            resolvePlugin(plugin, configStore, host, onAction, onAfterWrite)
        }.sortedWith(compareBy({ it.contribution.placement.order }, { it.contribution.title.lowercase() }))

        if (resolved.isEmpty()) return baseSchema

        val sections = baseSchema.sections.toMutableList()
        for (item in resolved) {
            val c = item.contribution
            val pluginBadge = if (c.isCommunityPlugin) SettingsBadge("Plugin", SettingsTone.INFO) else null
            when (c.placement.mountMode) {
                PluginSettingsMountMode.SECTION -> {
                    val sectionId = PluginSettingsTrustPolicy.namespaceId(c.pluginSlug, "section_${c.id}")
                    sections += SettingsSection(
                        id = sectionId,
                        title = c.title,
                        subtitle = c.subtitle,
                        iconKey = c.iconKey,
                        badge = pluginBadge,
                        order = c.placement.order,
                        keywords = c.keywords + c.pluginSlug,
                        categoryGroup = c.placement.targetGroup,
                        pluginSlug = c.pluginSlug,
                        isCommunityPlugin = c.isCommunityPlugin,
                        groups = listOf(
                            SettingsCardGroup(
                                id = "${c.id}_group",
                                title = null,
                                entries = item.entries,
                                pluginSlug = c.pluginSlug,
                                isCommunityPlugin = c.isCommunityPlugin,
                            ),
                        ),
                    )
                }
                PluginSettingsMountMode.INLINE -> {
                    val targetIdx = ensureTargetSection(sections, c.placement.targetGroup)
                    val target = sections[targetIdx]
                    val addedGroup = SettingsCardGroup(
                        id = "${c.id}_inline",
                        title = c.title,
                        entries = item.entries,
                        pluginSlug = c.pluginSlug,
                        isCommunityPlugin = c.isCommunityPlugin,
                    )
                    sections[targetIdx] = target.copy(groups = target.groups + addedGroup)
                }
                PluginSettingsMountMode.SUBPAGE -> {
                    val targetIdx = ensureTargetSection(sections, c.placement.targetGroup)
                    val target = sections[targetIdx]
                    val subPage = SettingsEntry.SubPage(
                        id = c.id,
                        title = c.title,
                        summary = c.subtitle,
                        iconKey = c.iconKey,
                        badge = pluginBadge,
                        keywords = c.keywords + c.pluginSlug,
                        groups = listOf(
                            SettingsCardGroup(
                                id = "${c.id}_sub",
                                title = null,
                                entries = item.entries,
                                pluginSlug = c.pluginSlug,
                                isCommunityPlugin = c.isCommunityPlugin,
                            ),
                        ),
                    )
                    val subGroup = SettingsCardGroup(
                        id = "${c.id}_mount",
                        title = null,
                        entries = listOf(subPage),
                        pluginSlug = c.pluginSlug,
                        isCommunityPlugin = c.isCommunityPlugin,
                    )
                    sections[targetIdx] = target.copy(groups = target.groups + subGroup)
                }
            }
        }
        return baseSchema.copy(sections = sections)
    }

    private fun resolvePlugin(
        plugin: LauncherPlugin,
        configStore: PluginConfigStore,
        host: LauncherPluginHost?,
        onAction: ((pluginSlug: String, actionId: String, deepLink: String?) -> Unit)?,
        onAfterWrite: ((PluginManifest) -> Unit)?,
    ): List<ResolvedContribution> {
        val m = plugin.manifest
        val actionCallback: (String, String?) -> Unit = { actionId, deepLink ->
            onAction?.invoke(m.slug, actionId, deepLink)
        }
        val facet = plugin.settingsFacet()
        if (facet != null && host != null) {
            val rawContribs = facet.buildSettingsContributions(host)
            if (rawContribs.isNotEmpty()) {
                return rawContribs.map { raw ->
                    val enforced = PluginSettingsTrustPolicy.enforceContribution(m, raw)
                    val entries = buildList {
                        if (!enforced.customSlotId.isNullOrBlank()) {
                            add(
                                SettingsEntry.CustomSlot(
                                    id = PluginSettingsTrustPolicy.namespaceId(m.slug, "slot_${enforced.customSlotId}"),
                                    title = enforced.title,
                                    summary = enforced.subtitle,
                                    iconKey = enforced.iconKey,
                                    slotKey = enforced.customSlotId!!,
                                    keywords = enforced.keywords + m.slug,
                                ),
                            )
                        }
                        if (enforced.uiNodes.isNotEmpty()) {
                            addAll(PluginSettingsAutoMapper.mapUiNodes(m, enforced.uiNodes, configStore, actionCallback, onAfterWrite))
                        } else if (enforced.customSlotId.isNullOrBlank()) {
                            addAll(PluginSettingsAutoMapper.mapSchema(m, configStore, onAfterWrite))
                        }
                    }
                    ResolvedContribution(m, enforced, entries)
                }
            }
        }

        val rawPlacement = facet?.placement()
            ?: m.settingsPlacement
            ?: PluginSettingsPlacement(
                targetGroup = "connections",
                mountMode = PluginSettingsMountMode.SUBPAGE,
                order = 100,
                title = m.name,
                subtitle = m.description.ifBlank { null },
            )
        val enforcedPlacement = PluginSettingsTrustPolicy.enforcePlacement(m, rawPlacement)
        val entries = if (m.settingsUi.isNotEmpty()) {
            PluginSettingsAutoMapper.mapUiNodes(m, m.settingsUi, configStore, actionCallback, onAfterWrite)
        } else {
            PluginSettingsAutoMapper.mapSchema(m, configStore, onAfterWrite)
        }
        if (entries.isEmpty()) return emptyList()

        val contribution = PluginSettingsTrustPolicy.enforceContribution(
            m,
            PluginSettingsContribution(
                id = "main",
                pluginSlug = m.slug,
                placement = enforcedPlacement,
                title = enforcedPlacement.title ?: m.name,
                subtitle = enforcedPlacement.subtitle ?: m.description.ifBlank { null },
                iconKey = enforcedPlacement.iconKey ?: "extension",
                keywords = enforcedPlacement.keywords + m.slug,
                isCommunityPlugin = PluginSettingsTrustPolicy.isCommunity(m),
                uiNodes = m.settingsUi,
            ),
        )
        return listOf(ResolvedContribution(m, contribution, entries))
    }

    private fun ensureTargetSection(sections: MutableList<SettingsSection>, targetGroup: String): Int {
        val targetPillar = SettingsTopPillars.classifyUnifiedGroup(targetGroup)
            ?: SettingsTopPillarId.CONNECTIONS
        val existingIdx = sections.indexOfFirst { sec ->
            sec.id.equals(targetGroup, ignoreCase = true) ||
                SettingsTopPillars.classifyUnifiedGroup(sec.id) == targetPillar
        }
        if (existingIdx >= 0) return existingIdx

        val newSection = SettingsSection(
            id = targetPillar.defaultSectionId,
            title = when (targetPillar) {
                SettingsTopPillarId.GENERAL -> "General"
                SettingsTopPillarId.APPEARANCE -> "Appearance"
                SettingsTopPillarId.CONNECTIONS -> "Connections"
                SettingsTopPillarId.PLUGINS_UPDATES -> "Plugins & Updates"
                SettingsTopPillarId.ADVANCED -> "Advanced"
                else -> targetGroup.replaceFirstChar { it.uppercaseChar() }
            },
            iconKey = targetPillar.wireId,
            order = targetPillar.order,
            groups = emptyList(),
        )
        sections += newSection
        return sections.lastIndex
    }
}
