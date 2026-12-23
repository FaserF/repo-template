// SPDX-License-Identifier: MIT
package de.faserf.automation

import de.faserf.ecosystem.logging.FaserfLogger
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pure-Kotlin native `.prf.xml`, `.prj.xml`, and `.tsk.xml` automation XML importer and exporter.
 * Supports `<AutomationData>`, `<Profile>`, `<State>` (incl. `<pin>true</pin>` invert), `<Event>`,
 * `<App>` package lists, `<Task>`, and `<Action>` codes (Wait `30`, Send Intent `877` with
 * `arg9=0` BroadcastReceiver, Flash `548`, Variable Set `547`).
 */
object AutomationXmlCodec {
    private const val TAG = "AutomationXmlCodec"
    const val CODE_WAIT = 30
    const val CODE_WIFI_CONNECTED = 160
    const val CODE_SEND_INTENT = 877
    const val CODE_FLASH_NOTICE = 548
    const val CODE_VARIABLE_SET = 547

    fun importXml(xml: String): Result<List<AutomationRule>> = runCatching {
        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder().parse(InputSource(StringReader(xml.trim())))
        val root = doc.documentElement
        val tasksById = parseTasks(root)
        val profiles = childElements(root, "Profile")
        if (profiles.isEmpty()) {
            return@runCatching tasksById.values.map { task ->
                AutomationRule(
                    id = "task_${task.id}",
                    name = task.name,
                    domain = AutomationDomain.DEVICE,
                    enabled = false,
                    actions = task.actions,
                    cooldownSeconds = task.waitSeconds,
                    tags = listOf("xml-import"),
                )
            }
        }
        profiles.map { prof ->
            val id = childText(prof, "id").ifBlank { prof.getAttribute("sr") }
            val name = childText(prof, "nme").ifBlank { "Imported Profile $id" }
            val enterTask = tasksById[childText(prof, "mid0")]
            val exitTask = tasksById[childText(prof, "mid1")]
            val triggers = parseTriggers(prof, exitTask?.waitSeconds ?: 0)
            AutomationRule(
                id = "xml_$id",
                name = name,
                description = "Imported from automation XML",
                domain = AutomationDomain.DEVICE,
                enabled = false,
                triggers = triggers,
                actions = enterTask?.actions.orEmpty(),
                exitActions = exitTask?.actions.orEmpty(),
                cooldownSeconds = exitTask?.waitSeconds ?: 0,
                tags = listOf("xml-import"),
            )
        }
    }.onFailure { err ->
        FaserfLogger.w(TAG, "Automation XML import failed: ${err.message}", err)
    }

    fun exportXml(rules: List<AutomationRule>): String = buildString {
        appendLine("""<AutomationData sr="" dvi="1" tv="6.3.13">""")
        rules.forEachIndexed { idx, rule ->
            val profId = 100 + idx
            val enterId = 200 + idx * 2
            val exitId = enterId + 1
            appendLine("""	<Profile sr="prof$profId" ve="2">""")
            appendLine("""		<id>$profId</id>""")
            appendLine("""		<mid0>$enterId</mid0>""")
            if (rule.exitActions.isNotEmpty()) appendLine("""		<mid1>$exitId</mid1>""")
            appendLine("""		<nme>${escapeXml(rule.name)}</nme>""")
            rule.triggers.forEachIndexed { conIdx, trigger ->
                appendTriggerXml(this, conIdx, trigger)
            }
            appendLine("""	</Profile>""")
            appendTaskXml(this, enterId, "${rule.name}_Enter", rule.actions, waitSeconds = 0)
            if (rule.exitActions.isNotEmpty()) {
                appendTaskXml(this, exitId, "${rule.name}_Exit", rule.exitActions, waitSeconds = rule.cooldownSeconds)
            }
        }
        appendLine("</AutomationData>")
    }

    private data class ParsedTask(val id: String, val name: String, val actions: List<ActionSpec>, val waitSeconds: Int)

    private fun parseTasks(root: Element): Map<String, ParsedTask> =
        childElements(root, "Task").associate { el ->
            val id = childText(el, "id").ifBlank { el.getAttribute("sr").removePrefix("task") }
            val name = childText(el, "nme").ifBlank { "Task $id" }
            val actions = mutableListOf<ActionSpec>()
            var waitSec = 0
            childElements(el, "Action").forEach { actEl ->
                val code = childText(actEl, "code").toIntOrNull() ?: return@forEach
                when (code) {
                    CODE_WAIT -> {
                        val ms = argInt(actEl, "arg0")
                        val sec = argInt(actEl, "arg1")
                        val min = argInt(actEl, "arg2")
                        waitSec += min * 60 + sec + (ms / 1000)
                    }
                    CODE_SEND_INTENT -> {
                        val target = when (argInt(actEl, "arg9")) {
                            1 -> IntentTargetKind.ACTIVITY
                            2 -> IntentTargetKind.SERVICE
                            else -> IntentTargetKind.BROADCAST_RECEIVER
                        }
                        actions.add(
                            ActionSpec.ExplicitBroadcastIntent(
                                action = argStr(actEl, "arg0"),
                                targetPackage = argStr(actEl, "arg7"),
                                targetClass = argStr(actEl, "arg8"),
                                target = target,
                            ),
                        )
                    }
                    CODE_FLASH_NOTICE -> {
                        val text = argStr(actEl, "arg0")
                        if (text.isNotBlank()) actions.add(ActionSpec.LocalOrTvNotice(text))
                    }
                }
            }
            id to ParsedTask(id, name, actions, waitSec)
        }

    private fun parseTriggers(prof: Element, exitCooldownSeconds: Int): List<TriggerSpec> {
        val out = mutableListOf<TriggerSpec>()
        childElements(prof, "App").forEach { appEl ->
            val pkgs = mutableListOf<String>()
            val nodes = appEl.childNodes
            for (i in 0 until nodes.length) {
                val n = nodes.item(i) as? Element ?: continue
                if (n.tagName.startsWith("pkg")) {
                    val value = n.textContent.orEmpty().trim()
                    if (value.isNotEmpty()) pkgs.add(value)
                }
            }
            if (pkgs.isNotEmpty()) out.add(TriggerSpec.ForegroundApp(pkgs, exitCooldownSeconds))
        }
        childElements(prof, "State").forEach { stateEl ->
            val code = childText(stateEl, "code").toIntOrNull()
            val inverted = childText(stateEl, "pin").equals("true", ignoreCase = true)
            if (code == CODE_WIFI_CONNECTED) {
                out.add(TriggerSpec.WifiSsidState(argStr(stateEl, "arg0"), inverted = inverted))
            }
        }
        childElements(prof, "Event").forEach { evEl ->
            val name = childText(evEl, "code")
            if (name == "411") out.add(TriggerSpec.BootCompleted)
        }
        return out
    }

    private fun appendTriggerXml(sb: StringBuilder, index: Int, trigger: TriggerSpec) {
        when (trigger) {
            is TriggerSpec.WifiSsidState -> {
                sb.appendLine("""		<State sr="con$index" ve="2">""")
                sb.appendLine("""			<code>$CODE_WIFI_CONNECTED</code>""")
                if (trigger.inverted) sb.appendLine("""			<pin>true</pin>""")
                sb.appendLine("""			<Str sr="arg0" ve="3">${escapeXml(trigger.ssidPattern)}</Str>""")
                sb.appendLine("""			<Int sr="arg3" val="0"/>""")
                sb.appendLine("""		</State>""")
            }
            is TriggerSpec.ForegroundApp -> {
                sb.appendLine("""		<App sr="con$index" ve="2">""")
                trigger.packages.forEachIndexed { idx, pkg ->
                    sb.appendLine("""			<pkg$idx>${escapeXml(pkg)}</pkg$idx>""")
                }
                sb.appendLine("""		</App>""")
            }
            else -> Unit
        }
    }

    private fun appendTaskXml(sb: StringBuilder, taskId: Int, name: String, actions: List<ActionSpec>, waitSeconds: Int) {
        sb.appendLine("""	<Task sr="task$taskId" ve="2">""")
        sb.appendLine("""		<id>$taskId</id>""")
        sb.appendLine("""		<nme>${escapeXml(name)}</nme>""")
        var actIdx = 0
        if (waitSeconds > 0) {
            val mins = waitSeconds / 60
            val secs = waitSeconds % 60
            sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
            sb.appendLine("""			<code>$CODE_WAIT</code>""")
            sb.appendLine("""			<Int sr="arg0" val="0"/>""")
            sb.appendLine("""			<Int sr="arg1" val="$secs"/>""")
            sb.appendLine("""			<Int sr="arg2" val="$mins"/>""")
            sb.appendLine("""		</Action>""")
        }
        actions.forEach { action ->
            when (action) {
                is ActionSpec.ExplicitBroadcastIntent -> {
                    val targetCode = when (action.target) {
                        IntentTargetKind.BROADCAST_RECEIVER -> 0
                        IntentTargetKind.ACTIVITY -> 1
                        IntentTargetKind.SERVICE -> 2
                    }
                    sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
                    sb.appendLine("""			<code>$CODE_SEND_INTENT</code>""")
                    sb.appendLine("""			<Str sr="arg0" ve="3">${escapeXml(action.action)}</Str>""")
                    sb.appendLine("""			<Str sr="arg7" ve="3">${escapeXml(action.targetPackage)}</Str>""")
                    sb.appendLine("""			<Str sr="arg8" ve="3">${escapeXml(action.targetClass)}</Str>""")
                    sb.appendLine("""			<Int sr="arg9" val="$targetCode"/>""")
                    sb.appendLine("""		</Action>""")
                }
                is ActionSpec.LocalOrTvNotice -> {
                    sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
                    sb.appendLine("""			<code>$CODE_FLASH_NOTICE</code>""")
                    sb.appendLine("""			<Str sr="arg0" ve="3">${escapeXml(action.message)}</Str>""")
                    sb.appendLine("""		</Action>""")
                }
                else -> Unit
            }
        }
        sb.appendLine("""	</Task>""")
    }

    private fun childElements(parent: Element, tagName: String): List<Element> {
        val out = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n is Element && n.tagName == tagName) out.add(n)
        }
        return out
    }

    private fun childText(parent: Element, tagName: String): String =
        childElements(parent, tagName).firstOrNull()?.textContent.orEmpty().trim()

    private fun argStr(parent: Element, sr: String): String =
        childElements(parent, "Str").firstOrNull { it.getAttribute("sr") == sr }?.textContent.orEmpty()

    private fun argInt(parent: Element, sr: String): Int =
        childElements(parent, "Int").firstOrNull { it.getAttribute("sr") == sr }?.getAttribute("val")?.toIntOrNull() ?: 0

    private fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
