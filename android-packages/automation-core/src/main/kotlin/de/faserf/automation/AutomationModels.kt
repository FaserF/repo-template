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

enum class CompareOperator {
    EQUALS,
    NOT_EQUALS,
    CONTAINS,
    REGEX,
    GREATER_THAN,
    LESS_THAN,
    IS_SET,
}

enum class SensorGestureKind {
    SHAKE,
    FACE_DOWN,
    PROXIMITY_NEAR,
    LIGHT_LUX_BELOW,
}

enum class HardwareStateKind {
    HEADSET_PLUGGED,
    USB_CONNECTED,
    DOCKED,
    POWER_AC,
    AIRPLANE_MODE,
}

enum class AutoInputKind {
    CLICK_TEXT,
    CLICK_ID,
    SWIPE,
    TYPE_TEXT,
    GLOBAL_ACTION,
}

enum class DeviceSettingNamespace {
    SYSTEM,
    SECURE,
    GLOBAL,
}

enum class DeviceControlKind {
    BRIGHTNESS,
    SCREEN_TIMEOUT,
    AUTO_ROTATE,
    LOCK_SCREEN,
    VIBRATE,
    RING_MODE,
    WIFI_TOGGLE,
    BLUETOOTH_TOGGLE,
    AIRPLANE_MODE,
    BATTERY_SAVER,
    SUPPRESS_AOD,
    REFRESH_RATE,
    AUTO_SYNC,
}

enum class SimSwitchKind {
    ENABLE_AND_SET_DATA,
    RESTORE_AND_DISABLE,
}

enum class FileOperationKind {
    READ,
    WRITE,
    APPEND,
    DELETE,
    LIST,
}

enum class NotificationOpKind {
    CREATE,
    CANCEL,
    REPLY,
    CLICK_BUTTON,
}

enum class CallControlKind {
    ANSWER,
    END,
    SILENCE,
}

enum class AlarmEventKind {
    RINGING,
    DISMISSED,
    SNOOZED,
}

enum class ShellPrivilegeLevel {
    AUTO,
    SHIZUKU,
    ADB,
    ROOT,
}

sealed interface TriggerSpec {
    data class WifiSsidState(val ssidPattern: String, val inverted: Boolean = false) : TriggerSpec
    data class NetworkTransport(val transport: String, val connected: Boolean = true) : TriggerSpec
    data class ForegroundApp(val packages: List<String>, val exitCooldownSeconds: Int = 0) : TriggerSpec
    data class MediaAdKeyword(val keywords: List<String>) : TriggerSpec
    data class NotificationMatch(val packageName: String = "", val titleOrTextContains: String) : TriggerSpec
    data class BatteryChargingState(val charging: Boolean? = null, val belowPercent: Int? = null, val abovePercent: Int? = null) : TriggerSpec
    data class BluetoothDeviceConnected(val deviceNameOrAddress: String) : TriggerSpec
    data class ScreenLifecycle(val screenOn: Boolean) : TriggerSpec
    data object BootCompleted : TriggerSpec
    data class BootOrWakeIdle(
        val idleSeconds: Int = 120,
        val onBoot: Boolean = true,
        val onScreenWake: Boolean = true,
    ) : TriggerSpec
    data class TimeScheduleCron(val expression: String) : TriggerSpec
    data class ShortcutOrNfcTrigger(val triggerId: String) : TriggerSpec
    data class HaEntityStateTrigger(val entityId: String, val equalsState: String) : TriggerSpec
    data class TelephonyCallSmsTrigger(val incomingCall: Boolean = true, val smsContains: String = "") : TriggerSpec
    data class TailscaleVpnState(val connected: Boolean) : TriggerSpec
    data class DbfDepartureAlert(val stationName: String = "", val minDelayMinutes: Int = 5) : TriggerSpec
    data class GeofenceRegion(val id: String, val lat: Double, val lon: Double, val radiusMeters: Float = 150f, val onEnter: Boolean = true) : TriggerSpec
    data class SensorGesture(val kind: SensorGestureKind, val threshold: Float = 12f) : TriggerSpec
    data class ActivityTransition(val activity: String) : TriggerSpec
    data class CalendarEventActive(val titlePattern: String, val calendarName: String = "") : TriggerSpec
    data class HardwareState(val kind: HardwareStateKind, val active: Boolean = true) : TriggerSpec
    data class ClipboardChanged(val containsPattern: String = "") : TriggerSpec
    data class CustomBroadcastReceived(val action: String, val extraContains: String = "") : TriggerSpec
    data class AppLifecycle(val event: String, val packagePattern: String = "") : TriggerSpec
    data class QuickTileTapped(val tileSlot: Int) : TriggerSpec
    data class VoiceCommandTrigger(val phrase: String) : TriggerSpec
    data class AlarmClockEvent(
        val event: AlarmEventKind = AlarmEventKind.RINGING,
        val packagePattern: String = "com.google.android.deskclock*",
        val labelContains: String = "",
    ) : TriggerSpec
    data class UrlDomainMatch(val domainPatterns: List<String>, val exitCooldownSeconds: Int = 120) : TriggerSpec
    data class BedtimeModeState(val active: Boolean = true) : TriggerSpec
    data class HaNumericThreshold(
        val entityId: String,
        val operator: CompareOperator = CompareOperator.LESS_THAN,
        val threshold: Double = 0.0,
    ) : TriggerSpec
    data class NotificationActionButton(val actionId: String) : TriggerSpec
    data class MediaPlaybackLifecycle(
        val kind: MediaLifecycleKind,
        val sourceFilter: String = "",
    ) : TriggerSpec
    data class SponsorBlockTriggered(val category: String = "") : TriggerSpec
    data object SleepTimerFinished : TriggerSpec
    data class CastSessionChanged(
        val connected: Boolean = true,
        val targetName: String = "",
    ) : TriggerSpec
}

sealed interface ConditionSpec {
    data class TimeWindow(val startHour: Int, val endHour: Int) : ConditionSpec
    data class AtHomeWifi(val expectedAtHome: Boolean) : ConditionSpec
    data class BatteryThreshold(val minPercent: Int = 0, val maxPercent: Int = 100) : ConditionSpec
    data class ExcludeSensitiveForeground(val blockedPackages: List<String>) : ConditionSpec
    data class ManualOverrideRespect(val respectUserToggle: Boolean = true) : ConditionSpec
    data class DaysOfWeek(val days: Set<String>) : ConditionSpec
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
    // Pro Automation Control Flow & Variables
    data class SetVariable(val name: String, val valueExpr: String, val isMath: Boolean = false) : ActionSpec
    data class ClearVariable(val name: String) : ActionSpec
    data class IfBranch(
        val leftExpr: String,
        val operator: CompareOperator,
        val rightExpr: String = "",
        val thenActions: List<ActionSpec> = emptyList(),
        val elseActions: List<ActionSpec> = emptyList(),
    ) : ActionSpec
    data class WaitDelay(val millis: Long) : ActionSpec
    data class ForLoop(
        val itemsExpr: String,
        val itemVar: String = "ITEM",
        val bodyActions: List<ActionSpec> = emptyList(),
        val maxIterations: Int = 100,
    ) : ActionSpec
    data class StopTask(val reason: String = "") : ActionSpec
    data class PerformSubTask(val ruleId: String, val passParams: Map<String, String> = emptyMap()) : ActionSpec
    // Pro Automation Device, AutoInput, File, Notification, Comms & Shell Actions
    data class UiAutoInput(val kind: AutoInputKind, val target: String, val text: String = "") : ActionSpec
    data class SystemSettingWrite(val namespace: DeviceSettingNamespace, val key: String, val valueExpr: String) : ActionSpec
    data class DeviceControlAction(val kind: DeviceControlKind, val value: String = "") : ActionSpec
    data class TextToSpeechSpeak(val textExpr: String, val languageTag: String = "de-DE", val stream: String = "music") : ActionSpec
    data class ClipboardWrite(val textExpr: String) : ActionSpec
    data class FileOperation(val kind: FileOperationKind, val pathOrUri: String, val contentOrTargetVar: String = "") : ActionSpec
    data class NotificationAction(
        val kind: NotificationOpKind,
        val channel: String = "automation",
        val title: String = "",
        val text: String = "",
        val ongoing: Boolean = false,
        val notificationId: Int = 4200,
    ) : ActionSpec
    data class AppLaunchOrStop(val packageName: String, val stop: Boolean = false, val launchInFreeform: Boolean = false) : ActionSpec
    data class SendSmsAction(val phoneNumber: String, val messageExpr: String) : ActionSpec
    data class CallControlAction(val kind: CallControlKind) : ActionSpec
    data class ShellOrShizukuCommand(
        val command: String,
        val privilege: ShellPrivilegeLevel = ShellPrivilegeLevel.AUTO,
        val outputVar: String = "",
    ) : ActionSpec
    data class FloatingOverlayScene(
        val title: String,
        val body: String,
        val timeoutSec: Int = 8,
    ) : ActionSpec
    data class WaitForNetwork(
        val timeoutSeconds: Int = 20,
        val requireWifi: Boolean = false,
    ) : ActionSpec
    data class HaEventFire(
        val eventType: String,
        val data: Map<String, String> = emptyMap(),
    ) : ActionSpec
    data class PlayCustomSound(
        val soundPreset: String = "doorbell_chime",
        val customUri: String = "",
        val bypassSilent: Boolean = true,
        val volumePercent: Int = 85,
        val repeatCount: Int = 2,
    ) : ActionSpec
    data class SimDataSwitch(
        val action: SimSwitchKind,
        val targetSubId: Int = -1,
        val fallbackSubId: Int = -1,
    ) : ActionSpec
    data class PlayMediaTarget(
        val targetUri: String,
        val mode: String = "video",
        val deviceTarget: String = "",
    ) : ActionSpec
    data class SwitchAudioVideoMode(val targetMode: String) : ActionSpec
    data class SetAudioEqProfile(val profileName: String) : ActionSpec
    data class SwitchAmbilightPreset(val preset: String) : ActionSpec
    data class TransferCastPlayback(val targetDevice: String) : ActionSpec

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
    val confirmBeforeRun: Boolean = false,
    val confirmPrompt: String = "",
    val confirmTimeoutSeconds: Int = 45,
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
    val geofenceId: String = "",
    val geofenceEntered: Boolean? = null,
    val sensorGesture: SensorGestureKind? = null,
    val sensorValue: Float? = null,
    val activityName: String = "",
    val calendarEventTitle: String = "",
    val hardwareState: HardwareStateKind? = null,
    val hardwareActive: Boolean? = null,
    val clipboardText: String = "",
    val broadcastAction: String = "",
    val appLifecycleEvent: String = "",
    val quickTileSlot: Int? = null,
    val voiceCommand: String = "",
    val cronFiredExpression: String = "",
    val alarmEvent: AlarmEventKind? = null,
    val alarmPackage: String = "",
    val alarmLabel: String = "",
    val dayOfWeek: String = "",
    val activeUrlOrDomain: String = "",
    val bedtimeModeActive: Boolean? = null,
    val haNumericValue: Double? = null,
    val notificationActionId: String = "",
    val mediaLifecycle: MediaLifecycleKind? = null,
    val mediaSource: String = "",
    val sponsorBlockCategory: String = "",
    val sleepTimerFinished: Boolean = false,
    val castConnected: Boolean? = null,
    val castTargetName: String = "",
    val bootOrWakeIdleSeconds: Int? = null,
    val bootOrWakeKind: String = "",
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
