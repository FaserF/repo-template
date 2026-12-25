// SPDX-License-Identifier: MIT
package de.faserf.automation

import org.json.JSONArray
import org.json.JSONObject

/**
 * Full schema-versioned JSON serializer/deserializer for [AutomationRule] (including triggers,
 * conditions, actions, exitActions, tags, and nested control flow) so custom rules never lose
 * their definition across app restarts.
 */
internal object AutomationRuleCodec {
    private const val SCHEMA_VERSION = 2

    fun encodeRules(rules: List<AutomationRule>): String {
        val arr = JSONArray()
        rules.forEach { arr.put(encodeRule(it)) }
        return arr.toString()
    }

    fun decodeRules(raw: String): List<AutomationRule> {
        if (raw.isBlank()) return emptyList()
        val arr = JSONArray(raw)
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let(::decodeRule)
        }
    }

    private fun encodeRule(r: AutomationRule): JSONObject = JSONObject()
        .put("v", SCHEMA_VERSION)
        .put("id", r.id)
        .put("name", r.name)
        .put("description", r.description)
        .put("domain", r.domain.name)
        .put("enabled", r.enabled)
        .put("is_preset", r.isPreset)
        .put("cooldown_s", r.cooldownSeconds)
        .put("tags", JSONArray(r.tags))
        .put("triggers", JSONArray().apply { r.triggers.forEach { put(encodeTrigger(it)) } })
        .put("conditions", JSONArray().apply { r.conditions.forEach { put(encodeCondition(it)) } })
        .put("actions", JSONArray().apply { r.actions.forEach { put(encodeAction(it)) } })
        .put("exit_actions", JSONArray().apply { r.exitActions.forEach { put(encodeAction(it)) } })
        .put("confirm", r.confirmBeforeRun)
        .put("confirm_prompt", r.confirmPrompt)
        .put("confirm_to", r.confirmTimeoutSeconds)

    private fun decodeRule(o: JSONObject): AutomationRule? {
        val id = o.optString("id").trim()
        if (id.isEmpty()) return null
        val tags = o.optJSONArray("tags")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }.orEmpty()
        val triggers = o.optJSONArray("triggers")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::decodeTrigger) } }.orEmpty()
        val conds = o.optJSONArray("conditions")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::decodeCondition) } }.orEmpty()
        val acts = o.optJSONArray("actions")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::decodeAction) } }.orEmpty()
        val exits = o.optJSONArray("exit_actions")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::decodeAction) } }.orEmpty()
        return AutomationRule(
            id = id,
            name = o.optString("name", id),
            description = o.optString("description"),
            domain = runCatching { AutomationDomain.valueOf(o.optString("domain")) }.getOrDefault(AutomationDomain.DEVICE),
            enabled = o.optBoolean("enabled", false),
            isPreset = o.optBoolean("is_preset", false),
            cooldownSeconds = o.optInt("cooldown_s", 0),
            tags = tags,
            triggers = triggers,
            conditions = conds,
            actions = acts,
            exitActions = exits,
            confirmBeforeRun = o.optBoolean("confirm", false),
            confirmPrompt = o.optString("confirm_prompt"),
            confirmTimeoutSeconds = o.optInt("confirm_to", 45),
        )
    }

    private fun encodeTrigger(t: TriggerSpec): JSONObject = when (t) {
        is TriggerSpec.WifiSsidState -> JSONObject().put("t", "wifi").put("ssid", t.ssidPattern).put("inv", t.inverted)
        is TriggerSpec.NetworkTransport -> JSONObject().put("t", "net").put("tr", t.transport).put("c", t.connected)
        is TriggerSpec.ForegroundApp -> JSONObject().put("t", "fg").put("pkgs", JSONArray(t.packages)).put("cd", t.exitCooldownSeconds)
        is TriggerSpec.MediaAdKeyword -> JSONObject().put("t", "ad").put("kw", JSONArray(t.keywords))
        is TriggerSpec.NotificationMatch -> JSONObject().put("t", "notif").put("pkg", t.packageName).put("txt", t.titleOrTextContains)
        is TriggerSpec.BatteryChargingState -> JSONObject().put("t", "batt").apply {
            t.charging?.let { put("ch", it) }
            t.belowPercent?.let { put("below", it) }
            t.abovePercent?.let { put("above", it) }
        }
        is TriggerSpec.BluetoothDeviceConnected -> JSONObject().put("t", "bt").put("dev", t.deviceNameOrAddress)
        is TriggerSpec.ScreenLifecycle -> JSONObject().put("t", "screen").put("on", t.screenOn)
        TriggerSpec.BootCompleted -> JSONObject().put("t", "boot")
        is TriggerSpec.BootOrWakeIdle -> JSONObject()
            .put("t", "boot_idle")
            .put("idle_s", t.idleSeconds)
            .put("boot", t.onBoot)
            .put("wake", t.onScreenWake)
        is TriggerSpec.TimeScheduleCron -> JSONObject().put("t", "cron").put("expr", t.expression)
        is TriggerSpec.ShortcutOrNfcTrigger -> JSONObject().put("t", "nfc").put("id", t.triggerId)
        is TriggerSpec.HaEntityStateTrigger -> JSONObject().put("t", "ha").put("eid", t.entityId).put("st", t.equalsState)
        is TriggerSpec.TelephonyCallSmsTrigger -> JSONObject().put("t", "tel").put("call", t.incomingCall).put("sms", t.smsContains)
        is TriggerSpec.TailscaleVpnState -> JSONObject().put("t", "ts").put("c", t.connected)
        is TriggerSpec.DbfDepartureAlert -> JSONObject().put("t", "dbf").put("st", t.stationName).put("min", t.minDelayMinutes)
        is TriggerSpec.GeofenceRegion -> JSONObject().put("t", "geo").put("id", t.id).put("lat", t.lat).put("lon", t.lon).put("r", t.radiusMeters.toDouble()).put("enter", t.onEnter)
        is TriggerSpec.SensorGesture -> JSONObject().put("t", "sensor").put("k", t.kind.name).put("th", t.threshold.toDouble())
        is TriggerSpec.ActivityTransition -> JSONObject().put("t", "act").put("a", t.activity)
        is TriggerSpec.CalendarEventActive -> JSONObject().put("t", "cal").put("pat", t.titlePattern).put("cal", t.calendarName)
        is TriggerSpec.HardwareState -> JSONObject().put("t", "hw").put("k", t.kind.name).put("on", t.active)
        is TriggerSpec.ClipboardChanged -> JSONObject().put("t", "clip").put("pat", t.containsPattern)
        is TriggerSpec.CustomBroadcastReceived -> JSONObject().put("t", "bc").put("act", t.action).put("ex", t.extraContains)
        is TriggerSpec.AppLifecycle -> JSONObject().put("t", "applife").put("ev", t.event).put("pat", t.packagePattern)
        is TriggerSpec.QuickTileTapped -> JSONObject().put("t", "tile").put("slot", t.tileSlot)
        is TriggerSpec.VoiceCommandTrigger -> JSONObject().put("t", "voice").put("ph", t.phrase)
        is TriggerSpec.AlarmClockEvent -> JSONObject().put("t", "alarm").put("ev", t.event.name).put("pkg", t.packagePattern).put("lbl", t.labelContains)
        is TriggerSpec.UrlDomainMatch -> JSONObject().put("t", "url").put("pats", JSONArray(t.domainPatterns)).put("cd", t.exitCooldownSeconds)
        is TriggerSpec.BedtimeModeState -> JSONObject().put("t", "bedtime").put("on", t.active)
        is TriggerSpec.HaNumericThreshold -> JSONObject().put("t", "ha_num").put("eid", t.entityId).put("op", t.operator.name).put("th", t.threshold)
        is TriggerSpec.NotificationActionButton -> JSONObject().put("t", "notif_btn").put("id", t.actionId)
        is TriggerSpec.MediaPlaybackLifecycle -> JSONObject().put("t", "media_life").put("k", t.kind.name).put("src", t.sourceFilter)
        is TriggerSpec.SponsorBlockTriggered -> JSONObject().put("t", "sponsorblock").put("cat", t.category)
        TriggerSpec.SleepTimerFinished -> JSONObject().put("t", "sleep_timer")
        is TriggerSpec.CastSessionChanged -> JSONObject().put("t", "cast_session").put("c", t.connected).put("tg", t.targetName)
    }

    private fun decodeTrigger(o: JSONObject): TriggerSpec? = runCatching {
        when (o.optString("t")) {
            "wifi" -> TriggerSpec.WifiSsidState(o.optString("ssid"), o.optBoolean("inv", false))
            "net" -> TriggerSpec.NetworkTransport(o.optString("tr"), o.optBoolean("c", true))
            "fg" -> TriggerSpec.ForegroundApp(strList(o, "pkgs"), o.optInt("cd", 0))
            "ad" -> TriggerSpec.MediaAdKeyword(strList(o, "kw"))
            "notif" -> TriggerSpec.NotificationMatch(o.optString("pkg"), o.optString("txt"))
            "batt" -> TriggerSpec.BatteryChargingState(
                charging = if (o.has("ch")) o.optBoolean("ch") else null,
                belowPercent = if (o.has("below")) o.optInt("below") else null,
                abovePercent = if (o.has("above")) o.optInt("above") else null,
            )
            "bt" -> TriggerSpec.BluetoothDeviceConnected(o.optString("dev"))
            "screen" -> TriggerSpec.ScreenLifecycle(o.optBoolean("on", true))
            "boot" -> TriggerSpec.BootCompleted
            "boot_idle" -> TriggerSpec.BootOrWakeIdle(
                idleSeconds = o.optInt("idle_s", 120).coerceAtLeast(1),
                onBoot = o.optBoolean("boot", true),
                onScreenWake = o.optBoolean("wake", true),
            )
            "cron" -> TriggerSpec.TimeScheduleCron(o.optString("expr"))
            "nfc" -> TriggerSpec.ShortcutOrNfcTrigger(o.optString("id"))
            "ha" -> TriggerSpec.HaEntityStateTrigger(o.optString("eid"), o.optString("st"))
            "tel" -> TriggerSpec.TelephonyCallSmsTrigger(o.optBoolean("call", true), o.optString("sms"))
            "ts" -> TriggerSpec.TailscaleVpnState(o.optBoolean("c", true))
            "dbf" -> TriggerSpec.DbfDepartureAlert(o.optString("st"), o.optInt("min", 5))
            "geo" -> TriggerSpec.GeofenceRegion(o.optString("id"), o.optDouble("lat"), o.optDouble("lon"), o.optDouble("r", 150.0).toFloat(), o.optBoolean("enter", true))
            "sensor" -> TriggerSpec.SensorGesture(SensorGestureKind.valueOf(o.optString("k")), o.optDouble("th", 12.0).toFloat())
            "act" -> TriggerSpec.ActivityTransition(o.optString("a"))
            "cal" -> TriggerSpec.CalendarEventActive(o.optString("pat"), o.optString("cal"))
            "hw" -> TriggerSpec.HardwareState(HardwareStateKind.valueOf(o.optString("k")), o.optBoolean("on", true))
            "clip" -> TriggerSpec.ClipboardChanged(o.optString("pat"))
            "bc" -> TriggerSpec.CustomBroadcastReceived(o.optString("act"), o.optString("ex"))
            "applife" -> TriggerSpec.AppLifecycle(o.optString("ev"), o.optString("pat"))
            "tile" -> TriggerSpec.QuickTileTapped(o.optInt("slot", 0))
            "voice" -> TriggerSpec.VoiceCommandTrigger(o.optString("ph"))
            "alarm" -> TriggerSpec.AlarmClockEvent(
                event = runCatching { AlarmEventKind.valueOf(o.optString("ev", "RINGING")) }.getOrDefault(AlarmEventKind.RINGING),
                packagePattern = o.optString("pkg", "com.google.android.deskclock*"),
                labelContains = o.optString("lbl"),
            )
            "url" -> TriggerSpec.UrlDomainMatch(strList(o, "pats"), o.optInt("cd", 120))
            "bedtime" -> TriggerSpec.BedtimeModeState(o.optBoolean("on", true))
            "ha_num" -> TriggerSpec.HaNumericThreshold(
                entityId = o.optString("eid"),
                operator = runCatching { CompareOperator.valueOf(o.optString("op", "LESS_THAN")) }.getOrDefault(CompareOperator.LESS_THAN),
                threshold = o.optDouble("th", 0.0),
            )
            "notif_btn" -> TriggerSpec.NotificationActionButton(o.optString("id"))
            "media_life" -> TriggerSpec.MediaPlaybackLifecycle(
                kind = MediaLifecycleKind.valueOf(o.optString("k", "STARTED")),
                sourceFilter = o.optString("src"),
            )
            "sponsorblock" -> TriggerSpec.SponsorBlockTriggered(o.optString("cat"))
            "sleep_timer" -> TriggerSpec.SleepTimerFinished
            "cast_session" -> TriggerSpec.CastSessionChanged(o.optBoolean("c", true), o.optString("tg"))
            else -> null
        }
    }.getOrNull()

    private fun encodeCondition(c: ConditionSpec): JSONObject = when (c) {
        is ConditionSpec.TimeWindow -> JSONObject().put("t", "time").put("s", c.startHour).put("e", c.endHour)
        is ConditionSpec.AtHomeWifi -> JSONObject().put("t", "home").put("v", c.expectedAtHome)
        is ConditionSpec.BatteryThreshold -> JSONObject().put("t", "batt").put("min", c.minPercent).put("max", c.maxPercent)
        is ConditionSpec.ExcludeSensitiveForeground -> JSONObject().put("t", "excl").put("pkgs", JSONArray(c.blockedPackages))
        is ConditionSpec.ManualOverrideRespect -> JSONObject().put("t", "override").put("v", c.respectUserToggle)
        is ConditionSpec.DaysOfWeek -> JSONObject().put("t", "days").put("d", JSONArray(c.days.toList()))
    }

    private fun decodeCondition(o: JSONObject): ConditionSpec? = when (o.optString("t")) {
        "time" -> ConditionSpec.TimeWindow(o.optInt("s", 0), o.optInt("e", 23))
        "home" -> ConditionSpec.AtHomeWifi(o.optBoolean("v", true))
        "batt" -> ConditionSpec.BatteryThreshold(o.optInt("min", 0), o.optInt("max", 100))
        "excl" -> ConditionSpec.ExcludeSensitiveForeground(strList(o, "pkgs"))
        "override" -> ConditionSpec.ManualOverrideRespect(o.optBoolean("v", true))
        "days" -> ConditionSpec.DaysOfWeek(strList(o, "d").toSet())
        else -> null
    }

    private fun encodeAction(a: ActionSpec): JSONObject = when (a) {
        is ActionSpec.ExplicitBroadcastIntent -> JSONObject().put("t", "intent").put("act", a.action).put("pkg", a.targetPackage).put("cls", a.targetClass).put("kind", a.target.name).put("ex", mapToJson(a.extras)).put("fb", a.quickTileFallback)
        is ActionSpec.AudioVolumeDnd -> JSONObject().put("t", "audio").put("c", a.control.name).apply { a.volumePercent?.let { put("vol", it) } }
        is ActionSpec.MediaTransportAction -> JSONObject().put("t", "media").put("a", a.action.name)
        is ActionSpec.TorchToggle -> JSONObject().put("t", "torch").put("on", a.enabled)
        is ActionSpec.LocalOrTvNotice -> JSONObject().put("t", "notice").put("m", a.message).put("tv", a.targetTv)
        is ActionSpec.LoopbackAdbCommand -> JSONObject().put("t", "adb").put("cmd", a.command)
        is ActionSpec.LauncherSurfaceOrAmbilight -> JSONObject().put("t", "surface").put("tg", a.target).put("v", a.value)
        is ActionSpec.HaServiceCall -> JSONObject().put("t", "ha").put("d", a.domain).put("s", a.service).put("dev", a.targetDevice).put("data", mapToJson(a.data)).put("tg", a.telegramApprovalRequired)
        is ActionSpec.HttpWebhookAction -> JSONObject().put("t", "http").put("url", a.url).put("m", a.method).put("b", a.bodyJson)
        is ActionSpec.HermesAgentPrompt -> JSONObject().put("t", "hermes").put("p", a.prompt)
        ActionSpec.FlushOfflineOutbox -> JSONObject().put("t", "flush")
        is ActionSpec.SetPrivateDns -> JSONObject().put("t", "dns").put("mode", a.mode).put("host", a.hostname)
        is ActionSpec.TailscaleToggle -> JSONObject().put("t", "ts").put("c", a.connect)
        is ActionSpec.ShieldDnsPause -> JSONObject().put("t", "shield").put("min", a.durationMinutes)
        is ActionSpec.OpenWrtAction -> JSONObject().put("t", "openwrt").put("a", a.action).put("tg", a.target)
        is ActionSpec.PaperlessUpload -> JSONObject().put("t", "paperless").put("tag", a.tag)
        is ActionSpec.SetVariable -> JSONObject().put("t", "setvar").put("n", a.name).put("v", a.valueExpr).put("math", a.isMath)
        is ActionSpec.ClearVariable -> JSONObject().put("t", "clrvar").put("n", a.name)
        is ActionSpec.IfBranch -> JSONObject().put("t", "if").put("l", a.leftExpr).put("op", a.operator.name).put("r", a.rightExpr)
            .put("then", JSONArray().apply { a.thenActions.forEach { put(encodeAction(it)) } })
            .put("else", JSONArray().apply { a.elseActions.forEach { put(encodeAction(it)) } })
        is ActionSpec.WaitDelay -> JSONObject().put("t", "wait").put("ms", a.millis)
        is ActionSpec.ForLoop -> JSONObject().put("t", "for").put("items", a.itemsExpr).put("var", a.itemVar).put("max", a.maxIterations)
            .put("body", JSONArray().apply { a.bodyActions.forEach { put(encodeAction(it)) } })
        is ActionSpec.StopTask -> JSONObject().put("t", "stop").put("r", a.reason)
        is ActionSpec.PerformSubTask -> JSONObject().put("t", "sub").put("id", a.ruleId).put("p", mapToJson(a.passParams))
        is ActionSpec.UiAutoInput -> JSONObject().put("t", "ui").put("k", a.kind.name).put("tg", a.target).put("tx", a.text)
        is ActionSpec.SystemSettingWrite -> JSONObject().put("t", "sys").put("ns", a.namespace.name).put("k", a.key).put("v", a.valueExpr)
        is ActionSpec.DeviceControlAction -> JSONObject().put("t", "dev").put("k", a.kind.name).put("v", a.value)
        is ActionSpec.TextToSpeechSpeak -> JSONObject().put("t", "tts").put("tx", a.textExpr).put("lang", a.languageTag).put("st", a.stream)
        is ActionSpec.ClipboardWrite -> JSONObject().put("t", "clip").put("tx", a.textExpr)
        is ActionSpec.FileOperation -> JSONObject().put("t", "file").put("k", a.kind.name).put("p", a.pathOrUri).put("v", a.contentOrTargetVar)
        is ActionSpec.NotificationAction -> JSONObject().put("t", "notif").put("k", a.kind.name).put("ch", a.channel).put("ti", a.title).put("tx", a.text).put("on", a.ongoing).put("id", a.notificationId)
        is ActionSpec.AppLaunchOrStop -> JSONObject().put("t", "app").put("pkg", a.packageName).put("stop", a.stop).put("ff", a.launchInFreeform)
        is ActionSpec.SendSmsAction -> JSONObject().put("t", "sms").put("to", a.phoneNumber).put("msg", a.messageExpr)
        is ActionSpec.CallControlAction -> JSONObject().put("t", "call").put("k", a.kind.name)
        is ActionSpec.ShellOrShizukuCommand -> JSONObject().put("t", "sh").put("cmd", a.command).put("priv", a.privilege.name).put("out", a.outputVar)
        is ActionSpec.FloatingOverlayScene -> JSONObject().put("t", "ovl").put("ti", a.title).put("b", a.body).put("to", a.timeoutSec)
        is ActionSpec.WaitForNetwork -> JSONObject().put("t", "wait_net").put("to", a.timeoutSeconds).put("wifi", a.requireWifi)
        is ActionSpec.HaEventFire -> JSONObject().put("t", "ha_event").put("ev", a.eventType).put("data", mapToJson(a.data))
        is ActionSpec.PlayCustomSound -> JSONObject().put("t", "sound")
            .put("preset", a.soundPreset)
            .put("uri", a.customUri)
            .put("bypass", a.bypassSilent)
            .put("vol", a.volumePercent)
            .put("rep", a.repeatCount)
        is ActionSpec.SimDataSwitch -> JSONObject().put("t", "sim")
            .put("act", a.action.name)
            .put("target", a.targetSubId)
            .put("fallback", a.fallbackSubId)
        is ActionSpec.PlayMediaTarget -> JSONObject().put("t", "play_media")
            .put("uri", a.targetUri)
            .put("mode", a.mode)
            .put("dev", a.deviceTarget)
        is ActionSpec.SwitchAudioVideoMode -> JSONObject().put("t", "switch_av_mode").put("mode", a.targetMode)
        is ActionSpec.SetAudioEqProfile -> JSONObject().put("t", "set_eq").put("profile", a.profileName)
        is ActionSpec.SwitchAmbilightPreset -> JSONObject().put("t", "ambilight_preset").put("preset", a.preset)
        is ActionSpec.TransferCastPlayback -> JSONObject().put("t", "transfer_cast").put("dev", a.targetDevice)
    }

    private fun decodeAction(o: JSONObject): ActionSpec? = runCatching {
        when (o.optString("t")) {
            "intent" -> ActionSpec.ExplicitBroadcastIntent(o.optString("act"), o.optString("pkg"), o.optString("cls"), IntentTargetKind.valueOf(o.optString("kind", "BROADCAST_RECEIVER")), jsonToMap(o.optJSONObject("ex")), o.optString("fb"))
            "audio" -> ActionSpec.AudioVolumeDnd(AudioControlKind.valueOf(o.optString("c")), if (o.has("vol")) o.optInt("vol") else null)
            "media" -> ActionSpec.MediaTransportAction(MediaActionKind.valueOf(o.optString("a")))
            "torch" -> ActionSpec.TorchToggle(o.optBoolean("on", true))
            "notice" -> ActionSpec.LocalOrTvNotice(o.optString("m"), o.optBoolean("tv", false))
            "adb" -> ActionSpec.LoopbackAdbCommand(o.optString("cmd"))
            "surface" -> ActionSpec.LauncherSurfaceOrAmbilight(o.optString("tg"), o.optString("v"))
            "ha" -> ActionSpec.HaServiceCall(o.optString("d"), o.optString("s"), o.optString("dev"), jsonToMap(o.optJSONObject("data")), o.optBoolean("tg", false))
            "http" -> ActionSpec.HttpWebhookAction(o.optString("url"), o.optString("m", "POST"), o.optString("b", "{}"))
            "hermes" -> ActionSpec.HermesAgentPrompt(o.optString("p"))
            "flush" -> ActionSpec.FlushOfflineOutbox
            "dns" -> ActionSpec.SetPrivateDns(o.optString("mode"), o.optString("host"))
            "ts" -> ActionSpec.TailscaleToggle(o.optBoolean("c", true))
            "shield" -> ActionSpec.ShieldDnsPause(o.optInt("min", 15))
            "openwrt" -> ActionSpec.OpenWrtAction(o.optString("a"), o.optString("tg"))
            "paperless" -> ActionSpec.PaperlessUpload(o.optString("tag"))
            "setvar" -> ActionSpec.SetVariable(o.optString("n"), o.optString("v"), o.optBoolean("math", false))
            "clrvar" -> ActionSpec.ClearVariable(o.optString("n"))
            "if" -> ActionSpec.IfBranch(o.optString("l"), CompareOperator.valueOf(o.optString("op")), o.optString("r"), actList(o, "then"), actList(o, "else"))
            "wait" -> ActionSpec.WaitDelay(o.optLong("ms", 1000L))
            "for" -> ActionSpec.ForLoop(o.optString("items"), o.optString("var", "ITEM"), actList(o, "body"), o.optInt("max", 100))
            "stop" -> ActionSpec.StopTask(o.optString("r"))
            "sub" -> ActionSpec.PerformSubTask(o.optString("id"), jsonToMap(o.optJSONObject("p")))
            "ui" -> ActionSpec.UiAutoInput(AutoInputKind.valueOf(o.optString("k")), o.optString("tg"), o.optString("tx"))
            "sys" -> ActionSpec.SystemSettingWrite(DeviceSettingNamespace.valueOf(o.optString("ns")), o.optString("k"), o.optString("v"))
            "dev" -> ActionSpec.DeviceControlAction(DeviceControlKind.valueOf(o.optString("k")), o.optString("v"))
            "tts" -> ActionSpec.TextToSpeechSpeak(o.optString("tx"), o.optString("lang", "de-DE"), o.optString("st", "music"))
            "clip" -> ActionSpec.ClipboardWrite(o.optString("tx"))
            "file" -> ActionSpec.FileOperation(FileOperationKind.valueOf(o.optString("k")), o.optString("p"), o.optString("v"))
            "notif" -> ActionSpec.NotificationAction(NotificationOpKind.valueOf(o.optString("k")), o.optString("ch", "automation"), o.optString("ti"), o.optString("tx"), o.optBoolean("on", false), o.optInt("id", 4200))
            "app" -> ActionSpec.AppLaunchOrStop(o.optString("pkg"), o.optBoolean("stop", false), o.optBoolean("ff", false))
            "sms" -> ActionSpec.SendSmsAction(o.optString("to"), o.optString("msg"))
            "call" -> ActionSpec.CallControlAction(CallControlKind.valueOf(o.optString("k")))
            "sh" -> ActionSpec.ShellOrShizukuCommand(o.optString("cmd"), ShellPrivilegeLevel.valueOf(o.optString("priv", "AUTO")), o.optString("out"))
            "ovl" -> ActionSpec.FloatingOverlayScene(o.optString("ti"), o.optString("b"), o.optInt("to", 8))
            "wait_net" -> ActionSpec.WaitForNetwork(o.optInt("to", 20), o.optBoolean("wifi", false))
            "ha_event" -> ActionSpec.HaEventFire(o.optString("ev"), jsonToMap(o.optJSONObject("data")))
            "sound" -> ActionSpec.PlayCustomSound(
                soundPreset = o.optString("preset", "doorbell_chime"),
                customUri = o.optString("uri"),
                bypassSilent = o.optBoolean("bypass", true),
                volumePercent = o.optInt("vol", 85),
                repeatCount = o.optInt("rep", 2),
            )
            "sim" -> ActionSpec.SimDataSwitch(
                action = runCatching { SimSwitchKind.valueOf(o.optString("act", "ENABLE_AND_SET_DATA")) }.getOrDefault(SimSwitchKind.ENABLE_AND_SET_DATA),
                targetSubId = o.optInt("target", -1),
                fallbackSubId = o.optInt("fallback", -1),
            )
            "play_media" -> ActionSpec.PlayMediaTarget(
                targetUri = o.optString("uri"),
                mode = o.optString("mode", "video"),
                deviceTarget = o.optString("dev"),
            )
            "switch_av_mode" -> ActionSpec.SwitchAudioVideoMode(o.optString("mode"))
            "set_eq" -> ActionSpec.SetAudioEqProfile(o.optString("profile"))
            "ambilight_preset" -> ActionSpec.SwitchAmbilightPreset(o.optString("preset"))
            "transfer_cast" -> ActionSpec.TransferCastPlayback(o.optString("dev"))
            else -> null
        }
    }.getOrNull()

    private fun actList(o: JSONObject, key: String): List<ActionSpec> =
        o.optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::decodeAction) } }.orEmpty()

    private fun strList(o: JSONObject, key: String): List<String> =
        o.optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }.orEmpty()

    private fun mapToJson(map: Map<String, String>): JSONObject = JSONObject().apply {
        map.forEach { (k, v) -> put(k, v) }
    }

    private fun jsonToMap(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        return buildMap { obj.keys().forEach { k -> put(k, obj.optString(k)) } }
    }
}
