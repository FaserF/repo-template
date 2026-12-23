// SPDX-License-Identifier: MIT
package de.faserf.automation

enum class AutomationDomain {
    DEVICE,
    LAUNCHER,
    HOME_ASSISTANT,
    HERMES,
    WINDOWS,
}

enum class IntentTargetKind {
    BROADCAST_RECEIVER,
    ACTIVITY,
    SERVICE,
}

enum class AudioControlKind {
    MUTE_MEDIA,
    RESTORE_MEDIA,
    SET_MEDIA_VOLUME,
    ENABLE_DND,
    DISABLE_DND,
}

enum class MediaActionKind {
    PLAY_PAUSE,
    PAUSE,
    RESUME,
    NEXT,
    PREVIOUS,
}

sealed interface TriggerSpec {
    data class WifiSsidState(val ssidPattern: String, val inverted: Boolean = false) : TriggerSpec
    data class NetworkTransport(val transport: String, val connected: Boolean = true) : TriggerSpec
    data class ForegroundApp(val packages: List<String>, val exitCooldownSeconds: Int = 0) : TriggerSpec
    data class MediaAdKeyword(val keywords: List<String>) : TriggerSpec
    data class NotificationMatch(val packageName: String = "", val titleOrTextContains: String) : TriggerSpec
    data class BatteryChargingState(val charging: Boolean? = null, val belowPercent: Int? = null) : TriggerSpec
    data class BluetoothDeviceConnected(val deviceNameOrAddress: String) : TriggerSpec
    data class ScreenLifecycle(val screenOn: Boolean) : TriggerSpec
    data object BootCompleted : TriggerSpec
    data class TimeScheduleCron(val expression: String) : TriggerSpec
    data class ShortcutOrNfcTrigger(val triggerId: String) : TriggerSpec
    data class HaEntityStateTrigger(val entityId: String, val equalsState: String) : TriggerSpec
    data class TelephonyCallSmsTrigger(val incomingCall: Boolean = true, val smsContains: String = "") : TriggerSpec
    data class TailscaleVpnState(val connected: Boolean) : TriggerSpec
    data class DbfDepartureAlert(val stationName: String = "", val minDelayMinutes: Int = 5) : TriggerSpec
}

sealed interface ConditionSpec {
    data class TimeWindow(val startHour: Int, val endHour: Int) : ConditionSpec
    data class AtHomeWifi(val expectedAtHome: Boolean) : ConditionSpec
    data class BatteryThreshold(val minPercent: Int = 0, val maxPercent: Int = 100) : ConditionSpec
    data class ExcludeSensitiveForeground(val blockedPackages: List<String>) : ConditionSpec
    data class ManualOverrideRespect(val respectUserToggle: Boolean = true) : ConditionSpec
}

sealed interface ActionSpec {
    data class ExplicitBroadcastIntent(
        val action: String,
        val targetPackage: String,
        val targetClass: String,
        val target: IntentTargetKind = IntentTargetKind.BROADCAST_RECEIVER,
        val extras: Map<String, String> = emptyMap(),
        val quickTileFallback: String = "",
    ) : ActionSpec

    data class AudioVolumeDnd(val control: AudioControlKind, val volumePercent: Int? = null) : ActionSpec
    data class MediaTransportAction(val action: MediaActionKind) : ActionSpec
    data class TorchToggle(val enabled: Boolean) : ActionSpec
    data class LocalOrTvNotice(val message: String, val targetTv: Boolean = false) : ActionSpec
    data class LoopbackAdbCommand(val command: String) : ActionSpec
    data class LauncherSurfaceOrAmbilight(val target: String, val value: String = "") : ActionSpec
    data class HaServiceCall(
        val domain: String,
        val service: String,
        val targetDevice: String = "",
        val data: Map<String, String> = emptyMap(),
        val telegramApprovalRequired: Boolean = requiresTelegramApproval(targetDevice),
    ) : ActionSpec

    data class HttpWebhookAction(val url: String, val method: String = "POST", val bodyJson: String = "{}") : ActionSpec
    data class HermesAgentPrompt(val prompt: String) : ActionSpec
    data object FlushOfflineOutbox : ActionSpec
    data class SetPrivateDns(val mode: String, val hostname: String = "") : ActionSpec
    data class TailscaleToggle(val connect: Boolean) : ActionSpec
    data class ShieldDnsPause(val durationMinutes: Int = 15) : ActionSpec
    data class OpenWrtAction(val action: String, val target: String = "") : ActionSpec
    data class PaperlessUpload(val tag: String = "") : ActionSpec

    companion object {
        private val SENSITIVE_HOSTS = listOf("gaming_pc", "fabian_pc", "fabian-pc")

        /**
         * Dell WoL is permitted automatically; Gaming PC control actions are always hard-gated
         * behind explicit Telegram approval.
         */
        fun requiresTelegramApproval(targetDevice: String): Boolean {
            val norm = targetDevice.trim().lowercase()
            return norm.isNotEmpty() && SENSITIVE_HOSTS.any { norm.contains(it) }
        }
    }
}

data class AutomationRule(
    val id: String,
    val name: String,
    val description: String = "",
    val domain: AutomationDomain = AutomationDomain.DEVICE,
    val enabled: Boolean = false,
    val isPreset: Boolean = false,
    val triggers: List<TriggerSpec> = emptyList(),
    val conditions: List<ConditionSpec> = emptyList(),
    val actions: List<ActionSpec> = emptyList(),
    val exitActions: List<ActionSpec> = emptyList(),
    val cooldownSeconds: Int = 0,
    val tags: List<String> = emptyList(),
)

data class AutomationEvent(
    val wifiSsid: String = "",
    val isAtHomeWifi: Boolean = false,
    val networkTransport: String = "",
    val foregroundPackage: String = "",
    val mediaTitleOrText: String = "",
    val notificationPackage: String = "",
    val notificationText: String = "",
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val hourOfDay: Int = 12,
    val bluetoothDevice: String = "",
    val screenOn: Boolean? = null,
    val isBoot: Boolean = false,
    val shortcutOrNfcId: String = "",
    val haEntityId: String = "",
    val haEntityState: String = "",
    val incomingCall: Boolean = false,
    val smsText: String = "",
    val manualOverrideActive: Boolean = false,
    val tailscaleConnected: Boolean = false,
    val dbfStationName: String = "",
    val dbfDelayMinutes: Int = 0,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class ActionStepResult(
    val actionSummary: String,
    val succeeded: Boolean,
    val detail: String = "",
    val gatedByTelegram: Boolean = false,
)

data class AutomationRunRecord(
    val id: String,
    val ruleId: String,
    val ruleName: String,
    val phase: String,
    val timestampMs: Long,
    val steps: List<ActionStepResult>,
) {
    val allSucceeded: Boolean get() = steps.all { it.succeeded }
}

/** Callback executor invoked by [AutomationEngine] when a rule matches an event. */
fun interface AutomationActionExecutor {
    suspend fun execute(rule: AutomationRule, action: ActionSpec): ActionStepResult
}
