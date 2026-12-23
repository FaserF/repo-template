// SPDX-License-Identifier: MIT
package de.faserf.tvremote.transport

import de.faserf.ecosystem.logging.FaserfLogger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.InputStream

/**
 * Coordinates the sub-5ms Companion WebSocket fast-path with direct ADB transport.
 * Routes keys/pointer/gamepad/cast over WS when connected, and automatically falls back to ADB
 * (and optional MQTT for input) with exponential-backoff reconnect.
 */
class DualTransportCoordinator(
    private val adb: TvTransport?,
    private val companionWs: TvTransport?,
    private val mqttFallback: MqttFallbackBridge? = null,
) : TvTransport {
    override val kind: TransportKind
        get() = when {
            companionWs?.connectionState?.value == ConnectionState.CONNECTED -> TransportKind.COMPANION_WS
            adb?.connectionState?.value == ConnectionState.CONNECTED -> adb.kind
            mqttFallback != null -> TransportKind.MQTT_FALLBACK
            else -> TransportKind.DISCONNECTED
        }

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    override val host: String get() = companionWs?.host ?: adb?.host.orEmpty()
    override val port: Int get() = adb?.port ?: companionWs?.port ?: 0

    override suspend fun connect(): Result<Unit> {
        _connectionState.value = ConnectionState.CONNECTING
        val wsRes = companionWs?.connect()
        val adbRes = adb?.connect()
        refreshState()
        return when {
            wsRes?.isSuccess == true || adbRes?.isSuccess == true -> Result.success(Unit)
            else -> {
                val err = adbRes?.exceptionOrNull() ?: wsRes?.exceptionOrNull()
                    ?: IllegalStateException("No transport configured")
                Result.failure(err)
            }
        }
    }

    suspend fun reconnectWithBackoff(maxAttempts: Int = 3, initialDelayMs: Long = 500L): Result<Unit> {
        _connectionState.value = ConnectionState.RECONNECTING
        var delayMs = initialDelayMs
        var lastErr: Throwable? = null
        repeat(maxAttempts.coerceAtLeast(1)) { attempt ->
            val res = connect()
            if (res.isSuccess) return res
            lastErr = res.exceptionOrNull()
            FaserfLogger.w(TAG, "Reconnect attempt ${attempt + 1}/$maxAttempts failed: ${lastErr?.message}")
            if (attempt < maxAttempts - 1) {
                delay(delayMs)
                delayMs = (delayMs * 2L).coerceAtMost(8_000L)
            }
        }
        refreshState()
        return Result.failure(lastErr ?: IllegalStateException("Reconnect failed"))
    }

    override suspend fun disconnect() {
        companionWs?.disconnect()
        adb?.disconnect()
        _connectionState.value = ConnectionState.DISCONNECTED
    }

    private fun refreshState() {
        val states = listOfNotNull(companionWs?.connectionState?.value, adb?.connectionState?.value)
        _connectionState.value = when {
            states.contains(ConnectionState.CONNECTED) -> ConnectionState.CONNECTED
            states.contains(ConnectionState.AWAITING_AUTH) -> ConnectionState.AWAITING_AUTH
            states.contains(ConnectionState.CONNECTING) -> ConnectionState.CONNECTING
            states.contains(ConnectionState.ERROR) -> ConnectionState.ERROR
            else -> ConnectionState.DISCONNECTED
        }
    }

    private fun activeFastPath(): TvTransport? =
        companionWs?.takeIf { it.connectionState.value == ConnectionState.CONNECTED }
            ?: adb?.takeIf { it.connectionState.value == ConnectionState.CONNECTED }

    private fun requireAdb(): TvTransport =
        adb ?: error("ADB transport required for this operation")

    override suspend fun sendKey(key: RemoteKey): Result<Unit> {
        val fast = activeFastPath()
        if (fast != null) {
            val res = fast.sendKey(key)
            if (res.isSuccess) return res
            if (fast === companionWs && adb?.connectionState?.value == ConnectionState.CONNECTED) {
                return adb.sendKey(key)
            }
            return res
        }
        return mqttFallback?.publishCommand("key", """{"code":${key.androidKeyCode}}""")
            ?: Result.failure(IllegalStateException("No connected transport for key=${key.label}"))
    }

    override suspend fun sendText(text: String): Result<Unit> {
        val fast = activeFastPath() ?: return Result.failure(IllegalStateException("Disconnected"))
        return fast.sendText(text).recoverCatching { err ->
            if (fast === companionWs && adb != null) adb.sendText(text).getOrThrow() else throw err
        }
    }

    override suspend fun sendPointer(event: PointerEvent): Result<Unit> {
        val fast = activeFastPath() ?: return Result.failure(IllegalStateException("Disconnected"))
        return fast.sendPointer(event)
    }

    override suspend fun sendGamepad(event: GamepadEvent): Result<Unit> {
        val fast = activeFastPath() ?: return Result.failure(IllegalStateException("Disconnected"))
        return fast.sendGamepad(event)
    }

    override suspend fun readNowPlaying(): Result<NowPlayingState> {
        if (companionWs?.connectionState?.value == ConnectionState.CONNECTED) {
            val wsNow = companionWs.readNowPlaying()
            if (wsNow.isSuccess && wsNow.getOrNull()?.title?.isNotBlank() == true) return wsNow
        }
        return adb?.readNowPlaying() ?: companionWs?.readNowPlaying()
            ?: Result.failure(IllegalStateException("Disconnected"))
    }

    override suspend fun sendCastFrame(frame: CastFrame): Result<Unit> =
        companionWs?.sendCastFrame(frame)
            ?: Result.failure(IllegalStateException("Companion WS required for cast streaming"))

    override suspend fun shell(command: String, timeoutMs: Long): Result<ShellResult> =
        requireAdb().shell(command, timeoutMs)

    override suspend fun installApkStream(
        streams: List<Pair<String, InputStream>>,
        sizes: List<Long>,
        allowDowngrade: Boolean,
        onProgress: (Float) -> Unit,
    ): Result<Unit> = requireAdb().installApkStream(streams, sizes, allowDowngrade, onProgress)

    override suspend fun listFiles(remotePath: String): Result<List<TvFileEntry>> =
        requireAdb().listFiles(remotePath)

    override suspend fun pushFile(
        remotePath: String,
        input: InputStream,
        totalBytes: Long,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Unit> = requireAdb().pushFile(remotePath, input, totalBytes, onProgress)

    override suspend fun pullFile(
        remotePath: String,
        onChunk: suspend (ByteArray, Int) -> Unit,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Unit> = requireAdb().pullFile(remotePath, onChunk, onProgress)

    override suspend fun readVitals(): Result<TvVitals> = requireAdb().readVitals()
    override suspend fun readAppStats(): Result<List<AppProcessStat>> = requireAdb().readAppStats()
    override suspend fun captureScreenshotPng(): Result<ByteArray> = requireAdb().captureScreenshotPng()
    override suspend fun readAdbKeys(): Result<List<String>> = requireAdb().readAdbKeys()
    override suspend fun writeAdbKeys(lines: List<String>): Result<Unit> = requireAdb().writeAdbKeys(lines)

    companion object {
        private const val TAG = "DualTransportCoordinator"
    }
}
