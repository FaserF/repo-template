// SPDX-License-Identifier: MIT
package de.faserf.tvremote

import de.faserf.tvremote.transport.AppProcessStat
import de.faserf.tvremote.transport.CastFrame
import de.faserf.tvremote.transport.ConnectionState
import de.faserf.tvremote.transport.GamepadEvent
import de.faserf.tvremote.transport.NowPlayingState
import de.faserf.tvremote.transport.PointerEvent
import de.faserf.tvremote.transport.RemoteKey
import de.faserf.tvremote.transport.ShellResult
import de.faserf.tvremote.transport.TransferProgress
import de.faserf.tvremote.transport.TransportKind
import de.faserf.tvremote.transport.TvFileEntry
import de.faserf.tvremote.transport.TvTransport
import de.faserf.tvremote.transport.TvVitals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.InputStream

class FakeTvTransport(
    override val kind: TransportKind = TransportKind.ADB_DIRECT,
    override val host: String = "127.0.0.1",
    override val port: Int = 5555,
    initialState: ConnectionState = ConnectionState.CONNECTED,
    private val shellHandler: (String) -> Result<ShellResult> = { Result.success(ShellResult("")) },
) : TvTransport {
    private val _state = MutableStateFlow(initialState)
    override val connectionState: StateFlow<ConnectionState> = _state
    val commands = mutableListOf<String>()
    val keys = mutableListOf<RemoteKey>()
    val castFrames = mutableListOf<CastFrame>()
    var adbKeysStore = mutableListOf<String>()
    var nowPlayingState = NowPlayingState()
    var failKeys = false

    fun setState(next: ConnectionState) { _state.value = next }

    override suspend fun connect(): Result<Unit> {
        _state.value = ConnectionState.CONNECTED
        return Result.success(Unit)
    }

    override suspend fun disconnect() { _state.value = ConnectionState.DISCONNECTED }

    override suspend fun shell(command: String, timeoutMs: Long): Result<ShellResult> {
        commands.add(command)
        return shellHandler(command)
    }

    override suspend fun installApkStream(
        streams: List<Pair<String, InputStream>>,
        sizes: List<Long>,
        allowDowngrade: Boolean,
        onProgress: (Float) -> Unit,
    ): Result<Unit> {
        onProgress(1f)
        return Result.success(Unit)
    }

    override suspend fun listFiles(remotePath: String): Result<List<TvFileEntry>> = Result.success(emptyList())

    override suspend fun pushFile(
        remotePath: String,
        input: InputStream,
        totalBytes: Long,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Unit> = Result.success(Unit)

    override suspend fun pullFile(
        remotePath: String,
        onChunk: suspend (ByteArray, Int) -> Unit,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Unit> = Result.success(Unit)

    override suspend fun sendKey(key: RemoteKey): Result<Unit> {
        if (failKeys) return Result.failure(IllegalStateException("Simulated sendKey failure"))
        keys.add(key)
        return Result.success(Unit)
    }

    override suspend fun sendText(text: String): Result<Unit> = Result.success(Unit)
    override suspend fun sendPointer(event: PointerEvent): Result<Unit> = Result.success(Unit)
    override suspend fun sendGamepad(event: GamepadEvent): Result<Unit> = Result.success(Unit)
    override suspend fun readVitals(): Result<TvVitals> = Result.success(TvVitals())
    override suspend fun readAppStats(): Result<List<AppProcessStat>> = Result.success(emptyList())
    override suspend fun readNowPlaying(): Result<NowPlayingState> = Result.success(nowPlayingState)
    override suspend fun captureScreenshotPng(): Result<ByteArray> = Result.success(byteArrayOf(1, 2, 3))

    override suspend fun sendCastFrame(frame: CastFrame): Result<Unit> {
        castFrames.add(frame)
        return Result.success(Unit)
    }

    override suspend fun readAdbKeys(): Result<List<String>> = Result.success(adbKeysStore.toList())
    override suspend fun writeAdbKeys(lines: List<String>): Result<Unit> {
        adbKeysStore = lines.toMutableList()
        return Result.success(Unit)
    }
}
