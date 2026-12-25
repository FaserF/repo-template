// SPDX-License-Identifier: MIT
package de.faserf.mediacore.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.view.Display
import androidx.annotation.RequiresApi

/** Pure-JVM playback & polling state managed by the TV standby energy-mode guard. */
data class TvStandbyGuardState(
    val isDisplayOn: Boolean = true,
    val isLowPowerStandby: Boolean = false,
    val isHdmiAudioConnected: Boolean = true,
    val isPlaybackActive: Boolean = false,
    val pausedByStandbyGuard: Boolean = false,
) {
    /** True when the TV is awake, not in low-power standby, and HDMI audio is present. */
    val canPollAndPlay: Boolean
        get() = isDisplayOn && !isLowPowerStandby && isHdmiAudioConnected
}

/** Discrete hardware/power events driving [reduceTvStandbyState]. */
sealed interface TvStandbyEvent {
    data object ScreenOff : TvStandbyEvent
    data object ScreenOn : TvStandbyEvent
    data class LowPowerStandbyChanged(val enabled: Boolean) : TvStandbyEvent
    data class DisplayStateChanged(val isDisplayOff: Boolean) : TvStandbyEvent
    data class HdmiAudioPlugChanged(val connected: Boolean) : TvStandbyEvent
    data class PlaybackStateChanged(val isPlaying: Boolean) : TvStandbyEvent
}

/** Output actions emitted by [reduceTvStandbyState] for Media3 player / telemetry polling hooks. */
data class TvStandbyTransition(
    val state: TvStandbyGuardState,
    val shouldPausePlayback: Boolean = false,
    val shouldSuspendPolling: Boolean = false,
    val shouldResumePolling: Boolean = false,
)

/**
 * Pure-JVM reducer enforcing immediate playback pause and polling suspension whenever the TV
 * panel turns off, enters Low Power Standby, or disconnects HDMI audio.
 */
fun reduceTvStandbyState(
    current: TvStandbyGuardState,
    event: TvStandbyEvent,
): TvStandbyTransition {
    val wasAllowed = current.canPollAndPlay
    val updated = when (event) {
        TvStandbyEvent.ScreenOff -> current.copy(isDisplayOn = false)
        TvStandbyEvent.ScreenOn -> current.copy(isDisplayOn = true)
        is TvStandbyEvent.LowPowerStandbyChanged -> current.copy(isLowPowerStandby = event.enabled)
        is TvStandbyEvent.DisplayStateChanged -> current.copy(isDisplayOn = !event.isDisplayOff)
        is TvStandbyEvent.HdmiAudioPlugChanged -> current.copy(isHdmiAudioConnected = event.connected)
        is TvStandbyEvent.PlaybackStateChanged -> current.copy(
            isPlaybackActive = event.isPlaying,
            pausedByStandbyGuard = if (event.isPlaying) false else current.pausedByStandbyGuard,
        )
    }

    val nowAllowed = updated.canPollAndPlay
    return when {
        wasAllowed && !nowAllowed -> TvStandbyTransition(
            state = updated.copy(
                isPlaybackActive = false,
                pausedByStandbyGuard = current.isPlaybackActive || current.pausedByStandbyGuard,
            ),
            shouldPausePlayback = current.isPlaybackActive,
            shouldSuspendPolling = true,
        )

        !wasAllowed && nowAllowed -> TvStandbyTransition(
            state = updated,
            shouldResumePolling = true,
        )

        else -> TvStandbyTransition(state = updated)
    }
}

@RequiresApi(33)
private object Api33LowPowerStandbyOps {
    const val ACTION_LOW_POWER_STANDBY_ENABLED_CHANGED =
        PowerManager.ACTION_LOW_POWER_STANDBY_ENABLED_CHANGED

    fun isLowPowerStandbyEnabled(pm: PowerManager): Boolean =
        runCatching { pm.isLowPowerStandbyEnabled }.getOrDefault(false)

    fun registerNotExported(context: Context, receiver: BroadcastReceiver, filter: IntentFilter) {
        context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
    }
}

/**
 * Media3-friendly TV standby & energy-mode lifecycle controller supporting:
 * - API 33+ `PowerManager.isLowPowerStandbyEnabled`
 * - Google TV 11+ `Display.STATE_OFF` & `Intent.ACTION_SCREEN_OFF`
 * - `AudioManager.ACTION_HDMI_AUDIO_PLUG` disconnect auto-pause
 */
class FaserfMediaSessionController(
    context: Context,
    private val onPausePlayback: () -> Unit,
    private val onSuspendPolling: () -> Unit,
    private val onResumePolling: () -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val displayManager = appContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

    @Volatile
    var state: TvStandbyGuardState = readInitialState()
        private set

    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                Intent.ACTION_SCREEN_OFF -> dispatch(TvStandbyEvent.ScreenOff)
                Intent.ACTION_SCREEN_ON -> dispatch(TvStandbyEvent.ScreenOn)
                AudioManager.ACTION_HDMI_AUDIO_PLUG -> {
                    val plugged = intent.getIntExtra(AudioManager.EXTRA_AUDIO_PLUG_STATE, 1) == 1
                    dispatch(TvStandbyEvent.HdmiAudioPlugChanged(connected = plugged))
                }
                else -> {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        action == Api33LowPowerStandbyOps.ACTION_LOW_POWER_STANDBY_ENABLED_CHANGED
                    ) {
                        val enabled = powerManager?.let { Api33LowPowerStandbyOps.isLowPowerStandbyEnabled(it) } == true
                        dispatch(TvStandbyEvent.LowPowerStandbyChanged(enabled))
                    }
                }
            }
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            val isOff = displayManager?.getDisplay(displayId)?.state == Display.STATE_OFF
            dispatch(TvStandbyEvent.DisplayStateChanged(isDisplayOff = isOff))
        }
    }

    private fun readInitialState(): TvStandbyGuardState {
        val interactive = runCatching { powerManager?.isInteractive != false }.getOrDefault(true)
        val displayStateOff = runCatching {
            displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.state == Display.STATE_OFF
        }.getOrDefault(false)
        val lowPower = if (Build.VERSION.SDK_INT >= 33 && powerManager != null) {
            Api33LowPowerStandbyOps.isLowPowerStandbyEnabled(powerManager)
        } else {
            false
        }
        return TvStandbyGuardState(
            isDisplayOn = interactive && !displayStateOff,
            isLowPowerStandby = lowPower,
        )
    }

    /** Call whenever the attached Media3 `Player.Listener.onIsPlayingChanged` fires. */
    fun notifyPlaybackState(isPlaying: Boolean) {
        dispatch(TvStandbyEvent.PlaybackStateChanged(isPlaying))
    }

    /** Registers system broadcast and display listeners; safe to call repeatedly. */
    fun start() {
        if (registered) return
        registered = true
        state = readInitialState()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(AudioManager.ACTION_HDMI_AUDIO_PLUG)
            if (Build.VERSION.SDK_INT >= 33) {
                addAction(Api33LowPowerStandbyOps.ACTION_LOW_POWER_STANDBY_ENABLED_CHANGED)
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                Api33LowPowerStandbyOps.registerNotExported(appContext, receiver, filter)
            } else {
                appContext.registerReceiver(receiver, filter)
            }
        }
        runCatching {
            displayManager?.registerDisplayListener(displayListener, null)
        }
        if (!state.canPollAndPlay) {
            onSuspendPolling()
        }
    }

    /** Unregisters all system listeners; safe to call repeatedly. */
    fun stop() {
        if (!registered) return
        registered = false
        runCatching { appContext.unregisterReceiver(receiver) }
        runCatching { displayManager?.unregisterDisplayListener(displayListener) }
    }

    private fun dispatch(event: TvStandbyEvent) {
        val transition = reduceTvStandbyState(state, event)
        state = transition.state
        if (transition.shouldPausePlayback) onPausePlayback()
        if (transition.shouldSuspendPolling) onSuspendPolling()
        if (transition.shouldResumePolling) onResumePolling()
    }
}
