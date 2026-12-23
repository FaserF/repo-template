// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * Optional theme token overrides applied when rendering a [PluginUiDocument].
 */
data class PluginThemeOverride(
    val accentHex: String? = null,
    val surfaceHex: String? = null,
    val backgroundHex: String? = null,
    val cornerRadiusDp: Int? = null,
    val fontScale: Double? = null,
)

/**
 * Card entry used by [PluginUiNode.Shelf] and [PluginUiNode.CardGrid].
 */
data class PluginUiCard(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val imageUrl: String? = null,
    val badge: String? = null,
    val deepLink: String? = null,
    val actionId: String? = null,
)

/**
 * Metric tile displayed inside [PluginUiNode.StatRow].
 */
data class PluginUiStat(
    val label: String,
    val value: String,
    val trend: String? = null,
)

/**
 * Action button descriptor inside [PluginUiNode.ActionRow].
 */
data class PluginUiAction(
    val id: String,
    val label: String,
    val deepLink: String? = null,
    val primary: Boolean = false,
)

/**
 * Form input field inside [PluginUiNode.FormSection].
 */
data class PluginUiFormField(
    val key: String,
    val label: String,
    val type: PluginOptionType = PluginOptionType.STR,
    val value: String? = null,
    val choices: List<String> = emptyList(),
)

/**
 * Server-Driven Compose UI DSL node hierarchy shared by Android TV, Phone, and Desktop.
 */
sealed class PluginUiNode {
    abstract val type: String

    data class Shelf(
        val title: String,
        val items: List<PluginUiCard>,
    ) : PluginUiNode() {
        override val type: String = "shelf"
    }

    data class CardGrid(
        val title: String? = null,
        val columns: Int = 3,
        val items: List<PluginUiCard>,
    ) : PluginUiNode() {
        override val type: String = "card_grid"
    }

    data class StatRow(
        val stats: List<PluginUiStat>,
    ) : PluginUiNode() {
        override val type: String = "stat_row"
    }

    data class ActionRow(
        val actions: List<PluginUiAction>,
    ) : PluginUiNode() {
        override val type: String = "action_row"
    }

    data class FormSection(
        val title: String,
        val fields: List<PluginUiFormField>,
    ) : PluginUiNode() {
        override val type: String = "form_section"
    }

    data class Badge(
        val text: String,
        val tone: String = "neutral",
    ) : PluginUiNode() {
        override val type: String = "badge"
    }

    data class MarkdownBlock(
        val markdown: String,
    ) : PluginUiNode() {
        override val type: String = "markdown_block"
    }

    data class ThemeOverride(
        val theme: PluginThemeOverride,
    ) : PluginUiNode() {
        override val type: String = "theme_override"
    }
}

/**
 * Root Server-Driven UI document (`ui.json`) rendered by Compose on Android & Desktop.
 */
data class PluginUiDocument(
    val schemaVersion: String = "1.0",
    val pluginSlug: String = "",
    val title: String = "",
    val subtitle: String? = null,
    val theme: PluginThemeOverride? = null,
    val nodes: List<PluginUiNode> = emptyList(),
)

/**
 * JSON codec and validator for [PluginUiDocument].
 */
object PluginUiDslCodec {
    private val HEX_COLOR = Regex("""^#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?$""")

    fun parse(json: String): PluginUiDocument {
        val obj = JSONObject(json)
        val nodesArr = obj.optJSONArray("nodes") ?: JSONArray()
        val nodes = buildList {
            for (i in 0 until nodesArr.length()) {
                val nodeObj = nodesArr.optJSONObject(i) ?: continue
                parseNode(nodeObj)?.let(::add)
            }
        }
        return PluginUiDocument(
            schemaVersion = obj.optCleanString("schema_version") ?: "1.0",
            pluginSlug = obj.optCleanString("plugin_slug").orEmpty(),
            title = obj.optCleanString("title").orEmpty(),
            subtitle = obj.optCleanString("subtitle"),
            theme = obj.optJSONObject("theme")?.let(::parseTheme),
            nodes = nodes,
        )
    }

    fun toJson(doc: PluginUiDocument, indent: Int = 2): String = JSONObject().apply {
        put("schema_version", doc.schemaVersion)
        put("plugin_slug", doc.pluginSlug)
        put("title", doc.title)
        put("subtitle", doc.subtitle)
        doc.theme?.let { put("theme", themeToJson(it)) }
        put("nodes", JSONArray().apply { doc.nodes.forEach { put(nodeToJson(it)) } })
    }.toString(indent)

    fun validate(doc: PluginUiDocument): List<PluginValidationError> {
        val errors = mutableListOf<PluginValidationError>()
        doc.theme?.let { validateTheme("theme", it, errors) }
        doc.nodes.forEachIndexed { idx, node ->
            when (node) {
                is PluginUiNode.CardGrid -> {
                    if (node.columns !in 1..8) {
                        errors.add(PluginValidationError("nodes[$idx].columns", "columns must be between 1 and 8"))
                    }
                }
                is PluginUiNode.ThemeOverride -> validateTheme("nodes[$idx]", node.theme, errors)
                is PluginUiNode.ActionRow -> {
                    if (node.actions.any { it.id.isBlank() || it.label.isBlank() }) {
                        errors.add(PluginValidationError("nodes[$idx].actions", "action id and label are required"))
                    }
                }
                else -> Unit
            }
        }
        return errors
    }

    private fun validateTheme(prefix: String, theme: PluginThemeOverride, out: MutableList<PluginValidationError>) {
        listOf("accentHex" to theme.accentHex, "surfaceHex" to theme.surfaceHex, "backgroundHex" to theme.backgroundHex)
            .forEach { (field, value) ->
                if (value != null && !HEX_COLOR.matches(value)) {
                    out.add(PluginValidationError("$prefix.$field", "Invalid hex color '$value'"))
                }
            }
    }

    private fun parseNode(obj: JSONObject): PluginUiNode? = when (obj.optCleanString("type")?.lowercase()) {
        "shelf" -> PluginUiNode.Shelf(
            title = obj.optCleanString("title").orEmpty(),
            items = parseCards(obj.optJSONArray("items")),
        )
        "card_grid" -> PluginUiNode.CardGrid(
            title = obj.optCleanString("title"),
            columns = obj.optInt("columns", 3).coerceIn(1, 8),
            items = parseCards(obj.optJSONArray("items")),
        )
        "stat_row" -> PluginUiNode.StatRow(
            stats = obj.optJSONArray("stats").let { arr ->
                if (arr == null) emptyList() else buildList {
                    for (i in 0 until arr.length()) {
                        val s = arr.optJSONObject(i) ?: continue
                        add(PluginUiStat(s.optString("label"), s.optString("value"), s.optCleanString("trend")))
                    }
                }
            },
        )
        "action_row" -> PluginUiNode.ActionRow(
            actions = obj.optJSONArray("actions").let { arr ->
                if (arr == null) emptyList() else buildList {
                    for (i in 0 until arr.length()) {
                        val a = arr.optJSONObject(i) ?: continue
                        add(
                            PluginUiAction(
                                id = a.optString("id"),
                                label = a.optString("label"),
                                deepLink = a.optCleanString("deep_link"),
                                primary = a.optBoolean("primary", false),
                            ),
                        )
                    }
                }
            },
        )
        "form_section" -> PluginUiNode.FormSection(
            title = obj.optCleanString("title").orEmpty(),
            fields = obj.optJSONArray("fields").let { arr ->
                if (arr == null) emptyList() else buildList {
                    for (i in 0 until arr.length()) {
                        val f = arr.optJSONObject(i) ?: continue
                        add(
                            PluginUiFormField(
                                key = f.optString("key"),
                                label = f.optString("label"),
                                type = PluginOptionType.fromWire(f.optCleanString("type")) ?: PluginOptionType.STR,
                                value = f.optCleanString("value"),
                                choices = f.optJSONArray("choices").toStringList(),
                            ),
                        )
                    }
                }
            },
        )
        "badge" -> PluginUiNode.Badge(
            text = obj.optString("text"),
            tone = obj.optCleanString("tone") ?: "neutral",
        )
        "markdown_block" -> PluginUiNode.MarkdownBlock(markdown = obj.optString("markdown"))
        "theme_override" -> PluginUiNode.ThemeOverride(theme = parseTheme(obj.optJSONObject("theme") ?: obj))
        else -> null
    }

    private fun parseCards(arr: JSONArray?): List<PluginUiCard> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val id = c.optCleanString("id") ?: continue
                add(
                    PluginUiCard(
                        id = id,
                        title = c.optString("title"),
                        subtitle = c.optCleanString("subtitle"),
                        imageUrl = c.optCleanString("image_url"),
                        badge = c.optCleanString("badge"),
                        deepLink = c.optCleanString("deep_link"),
                        actionId = c.optCleanString("action_id"),
                    ),
                )
            }
        }
    }

    private fun parseTheme(obj: JSONObject): PluginThemeOverride = PluginThemeOverride(
        accentHex = obj.optCleanString("accent_hex"),
        surfaceHex = obj.optCleanString("surface_hex"),
        backgroundHex = obj.optCleanString("background_hex"),
        cornerRadiusDp = if (obj.has("corner_radius_dp") && !obj.isNull("corner_radius_dp")) {
            obj.optInt("corner_radius_dp")
        } else null,
        fontScale = if (obj.has("font_scale") && !obj.isNull("font_scale")) obj.optDouble("font_scale") else null,
    )

    private fun themeToJson(t: PluginThemeOverride): JSONObject = JSONObject().apply {
        put("accent_hex", t.accentHex)
        put("surface_hex", t.surfaceHex)
        put("background_hex", t.backgroundHex)
        put("corner_radius_dp", t.cornerRadiusDp)
        put("font_scale", t.fontScale)
    }

    private fun nodeToJson(node: PluginUiNode): JSONObject = JSONObject().apply {
        put("type", node.type)
        when (node) {
            is PluginUiNode.Shelf -> {
                put("title", node.title)
                put("items", cardsToJson(node.items))
            }
            is PluginUiNode.CardGrid -> {
                put("title", node.title)
                put("columns", node.columns)
                put("items", cardsToJson(node.items))
            }
            is PluginUiNode.StatRow -> put("stats", JSONArray().apply {
                node.stats.forEach { s ->
                    put(JSONObject().put("label", s.label).put("value", s.value).put("trend", s.trend))
                }
            })
            is PluginUiNode.ActionRow -> put("actions", JSONArray().apply {
                node.actions.forEach { a ->
                    put(
                        JSONObject().put("id", a.id).put("label", a.label)
                            .put("deep_link", a.deepLink).put("primary", a.primary),
                    )
                }
            })
            is PluginUiNode.FormSection -> {
                put("title", node.title)
                put("fields", JSONArray().apply {
                    node.fields.forEach { f ->
                        put(
                            JSONObject().put("key", f.key).put("label", f.label).put("type", f.type.wireName)
                                .put("value", f.value).put("choices", JSONArray(f.choices)),
                        )
                    }
                })
            }
            is PluginUiNode.Badge -> {
                put("text", node.text)
                put("tone", node.tone)
            }
            is PluginUiNode.MarkdownBlock -> put("markdown", node.markdown)
            is PluginUiNode.ThemeOverride -> put("theme", themeToJson(node.theme))
        }
    }

    private fun cardsToJson(cards: List<PluginUiCard>): JSONArray = JSONArray().apply {
        cards.forEach { c ->
            put(
                JSONObject().put("id", c.id).put("title", c.title).put("subtitle", c.subtitle)
                    .put("image_url", c.imageUrl).put("badge", c.badge)
                    .put("deep_link", c.deepLink).put("action_id", c.actionId),
            )
        }
    }
}
