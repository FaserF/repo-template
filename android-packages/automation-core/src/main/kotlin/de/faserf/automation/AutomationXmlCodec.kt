// SPDX-License-Identifier: MIT
package de.faserf.automation

import de.faserf.ecosystem.hermes.DomainLog as FaserfLogger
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
    const val CODE_VARIABLE_CLEAR = 549
    const val CODE_HTTP_REQUEST = 339
    const val CODE_SAY_TTS = 559
    const val CODE_TORCH = 511
    const val CODE_SET_CLIPBOARD = 105
    const val CODE_LAUNCH_APP = 20
    const val CODE_NOTIFY = 523
    const val CODE_RUN_SHELL = 123
    const val CODE_STOP = 137
    const val CODE_PERFORM_TASK = 130
    const val CODE_BRIGHTNESS = 810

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
                    CODE_VARIABLE_SET -> {
                        val name = argStr(actEl, "arg0")
                        val value = argStr(actEl, "arg1")
                        val isMath = argInt(actEl, "arg3") == 1
                        if (name.isNotBlank()) actions.add(ActionSpec.SetVariable(name, value, isMath))
                    }
                    CODE_VARIABLE_CLEAR -> {
                        val name = argStr(actEl, "arg0")
                        if (name.isNotBlank()) actions.add(ActionSpec.ClearVariable(name))
                    }
                    CODE_HTTP_REQUEST -> {
                        val method = argStr(actEl, "arg0").ifBlank { "GET" }
                        val url = argStr(actEl, "arg1")
                        val body = argStr(actEl, "arg4").ifBlank { "{}" }
                        if (url.isNotBlank()) actions.add(ActionSpec.HttpWebhookAction(url, method, body))
                    }
                    CODE_SAY_TTS -> {
                        val text = argStr(actEl, "arg0")
                        val lang = argStr(actEl, "arg2").ifBlank { "de-DE" }
                        if (text.isNotBlank()) actions.add(ActionSpec.TextToSpeechSpeak(text, lang))
                    }
                    CODE_TORCH -> actions.add(ActionSpec.TorchToggle(argInt(actEl, "arg0") != 0))
                    CODE_SET_CLIPBOARD -> actions.add(ActionSpec.ClipboardWrite(argStr(actEl, "arg0")))
                    CODE_LAUNCH_APP -> {
                        val pkg = argStr(actEl, "arg0")
                        if (pkg.isNotBlank()) actions.add(ActionSpec.AppLaunchOrStop(pkg))
                    }
                    CODE_NOTIFY -> {
                        actions.add(ActionSpec.NotificationAction(NotificationOpKind.CREATE, title = argStr(actEl, "arg0"), text = argStr(actEl, "arg1")))
                    }
                    CODE_RUN_SHELL -> {
                        val cmd = argStr(actEl, "arg0")
                        val priv = if (argInt(actEl, "arg2") == 1) ShellPrivilegeLevel.ROOT else ShellPrivilegeLevel.AUTO
                        if (cmd.isNotBlank()) actions.add(ActionSpec.ShellOrShizukuCommand(cmd, priv, argStr(actEl, "arg3")))
                    }
                    CODE_STOP -> actions.add(ActionSpec.StopTask(argStr(actEl, "arg0")))
                    CODE_PERFORM_TASK -> {
                        val subId = argStr(actEl, "arg0")
                        if (subId.isNotBlank()) actions.add(ActionSpec.PerformSubTask(subId))
                    }
                    CODE_BRIGHTNESS -> actions.add(ActionSpec.DeviceControlAction(DeviceControlKind.BRIGHTNESS, argInt(actEl, "arg0").toString()))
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
                is ActionSpec.SetVariable -> {
                    sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
                    sb.appendLine("""			<code>$CODE_VARIABLE_SET</code>""")
                    sb.appendLine("""			<Str sr="arg0" ve="3">${escapeXml(action.name)}</Str>""")
                    sb.appendLine("""			<Str sr="arg1" ve="3">${escapeXml(action.valueExpr)}</Str>""")
                    sb.appendLine("""			<Int sr="arg3" val="${if (action.isMath) 1 else 0}"/>""")
                    sb.appendLine("""		</Action>""")
                }
                is ActionSpec.ClearVariable -> {
                    sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
                    sb.appendLine("""			<code>$CODE_VARIABLE_CLEAR</code>""")
                    sb.appendLine("""			<Str sr="arg0" ve="3">${escapeXml(action.name)}</Str>""")
                    sb.appendLine("""		</Action>""")
                }
                is ActionSpec.HttpWebhookAction -> {
                    sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
                    sb.appendLine("""			<code>$CODE_HTTP_REQUEST</code>""")
                    sb.appendLine("""			<Str sr="arg0" ve="3">${escapeXml(action.method)}</Str>""")
                    sb.appendLine("""			<Str sr="arg1" ve="3">${escapeXml(action.url)}</Str>""")
                    sb.appendLine("""			<Str sr="arg4" ve="3">${escapeXml(action.bodyJson)}</Str>""")
                    sb.appendLine("""		</Action>""")
                }
                is ActionSpec.TextToSpeechSpeak -> {
                    sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
                    sb.appendLine("""			<code>$CODE_SAY_TTS</code>""")
                    sb.appendLine("""			<Str sr="arg0" ve="3">${escapeXml(action.textExpr)}</Str>""")
                    sb.appendLine("""			<Str sr="arg2" ve="3">${escapeXml(action.languageTag)}</Str>""")
                    sb.appendLine("""		</Action>""")
                }
                is ActionSpec.TorchToggle -> {
                    sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
                    sb.appendLine("""			<code>$CODE_TORCH</code>""")
                    sb.appendLine("""			<Int sr="arg0" val="${if (action.enabled) 1 else 0}"/>""")
                    sb.appendLine("""		</Action>""")
                }
                is ActionSpec.ClipboardWrite -> {
                    sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
                    sb.appendLine("""			<code>$CODE_SET_CLIPBOARD</code>""")
                    sb.appendLine("""			<Str sr="arg0" ve="3">${escapeXml(action.textExpr)}</Str>""")
                    sb.appendLine("""		</Action>""")
                }
                is ActionSpec.AppLaunchOrStop -> {
                    sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
                    sb.appendLine("""			<code>$CODE_LAUNCH_APP</code>""")
                    sb.appendLine("""			<Str sr="arg0" ve="3">${escapeXml(action.packageName)}</Str>""")
                    sb.appendLine("""		</Action>""")
                }
                is ActionSpec.NotificationAction -> {
                    sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
                    sb.appendLine("""			<code>$CODE_NOTIFY</code>""")
                    sb.appendLine("""			<Str sr="arg0" ve="3">${escapeXml(action.title)}</Str>""")
                    sb.appendLine("""			<Str sr="arg1" ve="3">${escapeXml(action.text)}</Str>""")
                    sb.appendLine("""		</Action>""")
                }
                is ActionSpec.ShellOrShizukuCommand -> {
                    sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
                    sb.appendLine("""			<code>$CODE_RUN_SHELL</code>""")
                    sb.appendLine("""			<Str sr="arg0" ve="3">${escapeXml(action.command)}</Str>""")
                    sb.appendLine("""			<Int sr="arg2" val="${if (action.privilege == ShellPrivilegeLevel.ROOT) 1 else 0}"/>""")
                    sb.appendLine("""			<Str sr="arg3" ve="3">${escapeXml(action.outputVar)}</Str>""")
                    sb.appendLine("""		</Action>""")
                }
                is ActionSpec.StopTask -> {
                    sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
                    sb.appendLine("""			<code>$CODE_STOP</code>""")
                    sb.appendLine("""			<Str sr="arg0" ve="3">${escapeXml(action.reason)}</Str>""")
                    sb.appendLine("""		</Action>""")
                }
                is ActionSpec.PerformSubTask -> {
                    sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
                    sb.appendLine("""			<code>$CODE_PERFORM_TASK</code>""")
                    sb.appendLine("""			<Str sr="arg0" ve="3">${escapeXml(action.ruleId)}</Str>""")
                    sb.appendLine("""		</Action>""")
                }
                is ActionSpec.DeviceControlAction -> if (action.kind == DeviceControlKind.BRIGHTNESS) {
                    sb.appendLine("""		<Action sr="act${actIdx++}" ve="7">""")
                    sb.appendLine("""			<code>$CODE_BRIGHTNESS</code>""")
                    sb.appendLine("""			<Int sr="arg0" val="${action.value.toIntOrNull() ?: 128}"/>""")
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
