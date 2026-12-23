// SPDX-License-Identifier: MIT
package de.faserf.tvremote.cast

import de.faserf.ecosystem.logging.FaserfLogger
import de.faserf.tvremote.transport.CastFrame
import de.faserf.tvremote.transport.TvTransport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class CastSessionState(
    val isCasting: Boolean = false,
    val videoEnabled: Boolean = true,
    val audioEnabled: Boolean = true,
    val phoneMutedForCast: Boolean = false,
    val framesSent: Long = 0L,
    val bytesSent: Long = 0L,
    val error: String? = null,
)

/** Abstraction over phone media volume so muting/restoring is unit-testable without AudioManager. */
interface PhoneAudioMuter {
    fun getCurrentVolume(): Int
    fun setVolume(value: Int)
}

/**
 * Coordinates MediaProjection H.264 video + Android 10+ AudioPlaybackCapture casting to the TV.
 * Automatically mutes the phone during audio casting and restores the original volume on stop.
 */
class ScreenAudioCastController(
    private val audioMuter: PhoneAudioMuter,
) {
    private val _state = MutableStateFlow(CastSessionState())
    val state: StateFlow<CastSessionState> = _state.asStateFlow()

    private var savedVolumeBeforeCast: Int? = null

    fun startSession(enableVideo: Boolean = true, enableAudio: Boolean = true, autoMutePhone: Boolean = true) {
        if (_state.value.isCasting) return
        var muted = false
        if (enableAudio && autoMutePhone) {
            runCatching {
                savedVolumeBeforeCast = audioMuter.getCurrentVolume()
                audioMuter.setVolume(0)
                muted = true
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Unable to auto-mute phone before cast: ${err.message}", err)
            }
        }
        _state.value = CastSessionState(
            isCasting = true,
            videoEnabled = enableVideo,
            audioEnabled = enableAudio,
            phoneMutedForCast = muted,
        )
    }

    suspend fun pushEncodedVideoFrame(
        transport: TvTransport,
        h264Data: ByteArray,
        timestampUs: Long,
        isKeyFrame: Boolean,
    ): Result<Unit> {
        if (!_state.value.isCasting || !_state.value.videoEnabled) return Result.success(Unit)
        val frame = CastFrame(
            timestampUs = timestampUs,
            codecMime = VIDEO_MIME_AVC,
            isKeyFrame = isKeyFrame,
            isAudio = false,
            payload = h264Data,
        )
        return sendTracked(transport, frame)
    }

    suspend fun pushCapturedAudioPcm(
        transport: TvTransport,
        pcmData: ByteArray,
        timestampUs: Long,
    ): Result<Unit> {
        if (!_state.value.isCasting || !_state.value.audioEnabled) return Result.success(Unit)
        val frame = CastFrame(
            timestampUs = timestampUs,
            codecMime = AUDIO_MIME_PCM,
            isKeyFrame = false,
            isAudio = true,
            payload = pcmData,
        )
        return sendTracked(transport, frame)
    }

    fun stopSession() {
        val prev = savedVolumeBeforeCast
        savedVolumeBeforeCast = null
        if (prev != null) {
            runCatching { audioMuter.setVolume(prev) }.onFailure { err ->
                FaserfLogger.w(TAG, "Failed restoring phone volume after cast: ${err.message}", err)
            }
        }
        _state.value = CastSessionState(isCasting = false)
    }

    private suspend fun sendTracked(transport: TvTransport, frame: CastFrame): Result<Unit> =
        transport.sendCastFrame(frame).onSuccess {
            val s = _state.value
            _state.value = s.copy(framesSent = s.framesSent + 1L, bytesSent = s.bytesSent + frame.payload.size, error = null)
        }.onFailure { err ->
            _state.value = _state.value.copy(error = err.message)
        }

    companion object {
        private const val TAG = "ScreenAudioCastController"
        const val VIDEO_MIME_AVC = "video/avc"
        const val AUDIO_MIME_PCM = "audio/raw"

        /** Encodes a length-prefixed framing packet for Companion WS / ADB stream transport. */
        fun encodeFramedPacket(frame: CastFrame): ByteArray {
            val flags = (if (frame.isAudio) 0x02 else 0x01) or (if (frame.isKeyFrame) 0x04 else 0x00)
            val buf = ByteBuffer.allocate(13 + frame.payload.size).order(ByteOrder.BIG_ENDIAN)
            buf.put(flags.toByte())
            buf.putLong(frame.timestampUs)
            buf.putInt(frame.payload.size)
            buf.put(frame.payload)
            return buf.array()
        }
    }
}
