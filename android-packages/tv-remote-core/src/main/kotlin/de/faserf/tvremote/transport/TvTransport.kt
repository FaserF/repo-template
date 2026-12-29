// SPDX-License-Identifier: MIT
package de.faserf.tvremote.transport

import kotlinx.coroutines.flow.StateFlow
import java.io.InputStream

enum class TransportKind {
    COMPANION_WS,
    ADB_DIRECT,
    ADB_LOOPBACK,
    MQTT_FALLBACK,
    DISCONNECTED,
}

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    AWAITING_AUTH,
    CONNECTED,
    RECONNECTING,
    ERROR,
}

data class ShellResult(
    val stdout: String,
    val stderr: String = "",
    val exitCode: Int = 0,
) {
    val combined: String
        get() = if (stderr.isBlank()) stdout else if (stdout.isBlank()) stderr else "$stdout\n$stderr"
    val isSuccess: Boolean get() = exitCode == 0
}

enum class RemoteKey(val androidKeyCode: Int, val label: String) {
    DPAD_UP(19, "Up"),
    DPAD_DOWN(20, "Down"),
    DPAD_LEFT(21, "Left"),
    DPAD_RIGHT(22, "Right"),
    DPAD_CENTER(23, "OK"),
    BACK(4, "Back"),
    HOME(3, "Home"),
    MENU(82, "Menu"),
    PLAY_PAUSE(85, "Play/Pause"),
    NEXT(87, "Next"),
    PREVIOUS(88, "Prev"),
    VOLUME_UP(24, "Vol+"),
    VOLUME_DOWN(25, "Vol-"),
    VOLUME_MUTE(164, "Mute"),
    POWER(26, "Power"),
    SLEEP(223, "Sleep"),
    WAKE(224, "Wake"),
    SEARCH(84, "Search"),
    SETTINGS(176, "Settings"),
    CAPTIONS(175, "CC"),
    BUTTON_A(96, "A"),
    BUTTON_B(97, "B"),
    BUTTON_X(99, "X"),
    BUTTON_Y(100, "Y"),
    BUTTON_L1(102, "L"),
    BUTTON_R1(103, "R"),
    BUTTON_START(108, "Start"),
    BUTTON_SELECT(109, "Select"),
}

sealed interface PointerEvent {
    data class Move(val dx: Float, val dy: Float) : PointerEvent
    data class Tap(val x: Float = -1f, val y: Float = -1f) : PointerEvent
    data class Scroll(val dx: Float, val dy: Float) : PointerEvent
    data class LongPress(val x: Float = -1f, val y: Float = -1f) : PointerEvent
}

data class GamepadEvent(
    val key: RemoteKey,
    val pressed: Boolean,
)

data class TvFileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val lastModifiedMs: Long = 0L,
)

data class TransferProgress(
    val path: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val isUpload: Boolean,
    val cancelled: Boolean = false,
    val error: String? = null,
) {
    val fraction: Float
        get() = if (totalBytes <= 0L) 0f else (bytesTransferred.toFloat() / totalBytes).coerceIn(0f, 1f)
}

data class TvVitals(
    val cpuPercent: Float = 0f,
    val ramUsedMb: Long = 0L,
    val ramTotalMb: Long = 0L,
    val storageUsedMb: Long = 0L,
    val storageTotalMb: Long = 0L,
    val rxBytesPerSec: Long = 0L,
    val txBytesPerSec: Long = 0L,
    val temperatureC: Float? = null,
    val uptimeSeconds: Long = 0L,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class AppProcessStat(
    val packageName: String,
    val label: String,
    val cpuPercent: Float,
    val ramMb: Long,
    val activeConnections: Int = 0,
    val dataBytes: Long = 0L,
)

data class NowPlayingState(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val artworkUri: String = "",
    val appPackage: String = "",
    val appLabel: String = "",
    val foregroundPackage: String = "",
    val foregroundLabel: String = "",
    val isPlaying: Boolean = false,
    val isActive: Boolean = false,
    val canSkipNext: Boolean = false,
    val canSkipPrev: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volumePercent: Int? = null,
    val isMuted: Boolean = false,
    val fixedHdmiVolume: Boolean = false,
)

data class AdbAuthorizedKey(
    val rawLine: String,
    val label: String,
    val fingerprintSha256: String,
    val isActive: Boolean = false,
    val isMine: Boolean = false,
)

data class CastFrame(
    val timestampUs: Long,
    val codecMime: String,
    val isKeyFrame: Boolean,
    val isAudio: Boolean,
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CastFrame) return false
        return timestampUs == other.timestampUs &&
            codecMime == other.codecMime &&
            isKeyFrame == other.isKeyFrame &&
            isAudio == other.isAudio &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = timestampUs.hashCode()
        result = 31 * result + codecMime.hashCode()
        result = 31 * result + isKeyFrame.hashCode()
        result = 31 * result + isAudio.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

interface TvTransport {
    val kind: TransportKind
    val connectionState: StateFlow<ConnectionState>
    val host: String
    val port: Int

    suspend fun connect(): Result<Unit>
    suspend fun disconnect()
    suspend fun shell(command: String, timeoutMs: Long = 15_000L): Result<ShellResult>
    suspend fun installApkStream(
        streams: List<Pair<String, InputStream>>,
        sizes: List<Long>,
        allowDowngrade: Boolean = false,
        onProgress: (Float) -> Unit = {},
    ): Result<Unit>
    suspend fun listFiles(remotePath: String): Result<List<TvFileEntry>>
    suspend fun pushFile(
        remotePath: String,
        input: InputStream,
        totalBytes: Long,
        onProgress: (TransferProgress) -> Unit = {},
    ): Result<Unit>
    suspend fun pullFile(
        remotePath: String,
        onChunk: suspend (ByteArray, Int) -> Unit,
        onProgress: (TransferProgress) -> Unit = {},
    ): Result<Unit>
    suspend fun sendKey(key: RemoteKey): Result<Unit>
    suspend fun sendText(text: String): Result<Unit>
    suspend fun sendPointer(event: PointerEvent): Result<Unit>
    suspend fun sendGamepad(event: GamepadEvent): Result<Unit>
    suspend fun readVitals(): Result<TvVitals>
    suspend fun readAppStats(): Result<List<AppProcessStat>>
    suspend fun readNowPlaying(): Result<NowPlayingState>
    suspend fun captureScreenshotPng(): Result<ByteArray>
    suspend fun sendCastFrame(frame: CastFrame): Result<Unit>
    suspend fun readAdbKeys(): Result<List<String>>
    suspend fun writeAdbKeys(lines: List<String>): Result<Unit>
}
