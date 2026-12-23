// SPDX-License-Identifier: MIT
package de.faserf.tvremote.transport

import dadb.Dadb
import de.faserf.ecosystem.logging.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okio.buffer
import okio.sink
import okio.source
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * Direct TCP/loopback ADB transport powered by Apache-2.0 `dev.mobile:dadb`.
 * Supports standard wireless debugging ports and on-TV `127.0.0.1:5555` loopback mode.
 */
class AdbDirectTransport(
    override val host: String,
    override val port: Int = 5555,
    private val keyDir: File,
    private val isLoopback: Boolean = host == LOOPBACK_HOST,
) : TvTransport {
    override val kind: TransportKind = if (isLoopback) TransportKind.ADB_LOOPBACK else TransportKind.ADB_DIRECT
    private val _state = MutableStateFlow(ConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<ConnectionState> = _state.asStateFlow()

    private val pairing = AdbWirelessPairing(keyDir)
    @Volatile private var dadb: Dadb? = null

    override suspend fun connect(): Result<Unit> = withContext(Dispatchers.IO) {
        _state.value = ConnectionState.CONNECTING
        runCatching {
            val keyPair = pairing.ensureKeyPair()
            val client = Dadb.create(host, port, keyPair)
            val probe = client.shell("echo ok")
            if (probe.exitCode != 0 && !probe.allOutput.contains("ok")) {
                client.close()
                error("ADB probe failed with exit=${probe.exitCode}")
            }
            dadb?.close()
            dadb = client
            _state.value = ConnectionState.CONNECTED
        }.onFailure { err ->
            _state.value = if (err.message?.contains("AUTH", ignoreCase = true) == true) {
                ConnectionState.AWAITING_AUTH
            } else {
                ConnectionState.ERROR
            }
            FaserfLogger.w(TAG, "ADB connect failed ($host:$port): ${err.message}", err)
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        runCatching { dadb?.close() }.onFailure { err ->
            FaserfLogger.w(TAG, "Error closing Dadb: ${err.message}", err)
        }
        dadb = null
        _state.value = ConnectionState.DISCONNECTED
    }

    private fun requireClient(): Dadb = dadb ?: error("ADB transport not connected ($host:$port)")

    override suspend fun shell(command: String, timeoutMs: Long): Result<ShellResult> = withContext(Dispatchers.IO) {
        runCatching {
            val response = requireClient().shell(command)
            ShellResult(stdout = response.output, stderr = response.errorOutput, exitCode = response.exitCode)
        }.onFailure { err ->
            FaserfLogger.w(TAG, "ADB shell error: ${err.message}", err)
        }
    }

    override suspend fun installApkStream(
        streams: List<Pair<String, InputStream>>,
        sizes: List<Long>,
        allowDowngrade: Boolean,
        onProgress: (Float) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val staged = mutableListOf<String>()
        var sessionId: String? = null
        runCatching {
            require(streams.isNotEmpty() && streams.size == sizes.size) { "Streams and sizes must match and be non-empty" }
            val client = requireClient()
            val totalSize = sizes.sum().coerceAtLeast(1L)
            val flags = buildString {
                append("-r")
                if (allowDowngrade) append(" -d")
            }
            val create = client.shell("pm install-create $flags -S $totalSize")
            sessionId = Regex("""\[(\d+)]""").find(create.allOutput)?.groupValues?.get(1)
                ?: error("pm install-create failed: ${create.allOutput}")

            var written = 0L
            streams.forEachIndexed { idx, (name, input) ->
                val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val tmpPath = "/data/local/tmp/faserf_${UUID.randomUUID().toString().take(8)}_$safeName"
                staged.add(tmpPath)
                client.push(input.source(), tmpPath, FILE_MODE_0644, System.currentTimeMillis())
                val writeRes = client.shell("pm install-write -S ${sizes[idx]} $sessionId $safeName \"$tmpPath\"")
                if (!writeRes.allOutput.contains("Success", ignoreCase = true)) {
                    error("pm install-write failed for $safeName: ${writeRes.allOutput}")
                }
                written += sizes[idx]
                onProgress((written.toFloat() / totalSize).coerceIn(0f, 0.95f))
            }

            val commit = client.shell("pm install-commit $sessionId")
            if (!commit.allOutput.contains("Success", ignoreCase = true)) {
                error("pm install-commit failed: ${commit.allOutput}")
            }
            sessionId = null
            onProgress(1f)
        }.onFailure { err ->
            sessionId?.let { id ->
                runCatching { dadb?.shell("pm install-abandon $id") }.onFailure { abandonErr ->
                    FaserfLogger.w(TAG, "Failed to abandon install session $id: ${abandonErr.message}")
                }
            }
            FaserfLogger.w(TAG, "installApkStream failed: ${err.message}", err)
        }.also {
            if (staged.isNotEmpty()) {
                val joined = staged.joinToString(" ") { "\"$it\"" }
                runCatching { dadb?.shell("rm -f $joined") }.onFailure { rmErr ->
                    FaserfLogger.w(TAG, "Temp APK cleanup failed: ${rmErr.message}")
                }
            }
        }
    }

    override suspend fun listFiles(remotePath: String): Result<List<TvFileEntry>> = withContext(Dispatchers.IO) {
        val escaped = shellEscape(remotePath)
        shell("ls -la $escaped").map { res -> parseLsLa(remotePath, res.stdout) }
    }

    override suspend fun pushFile(
        remotePath: String,
        input: InputStream,
        totalBytes: Long,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            onProgress(TransferProgress(remotePath, 0L, totalBytes, isUpload = true))
            val result = requireClient().push(input.source(), remotePath, FILE_MODE_0644, System.currentTimeMillis())
            if (result is dadb.SyncResult.Failure) error("ADB push failed: ${result.reason}")
            onProgress(TransferProgress(remotePath, totalBytes, totalBytes, isUpload = true))
        }.onFailure { err ->
            onProgress(TransferProgress(remotePath, 0L, totalBytes, isUpload = true, error = err.message))
            FaserfLogger.w(TAG, "ADB push failed: ${err.message}", err)
        }
    }

    override suspend fun pullFile(
        remotePath: String,
        onChunk: suspend (ByteArray, Int) -> Unit,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val tmp = File(keyDir, "pull_${UUID.randomUUID().toString().take(8)}.tmp")
        runCatching {
            val result = requireClient().pull(tmp.sink(append = false), remotePath)
            if (result is dadb.SyncResult.Failure) error("ADB pull failed: ${result.reason}")
            val total = tmp.length()
            var readTotal = 0L
            tmp.inputStream().use { stream ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    onChunk(buf.copyOf(n), n)
                    readTotal += n
                    onProgress(TransferProgress(remotePath, readTotal, total, isUpload = false))
                }
            }
        }.onFailure { err ->
            onProgress(TransferProgress(remotePath, 0L, 0L, isUpload = false, error = err.message))
            FaserfLogger.w(TAG, "ADB pull failed: ${err.message}", err)
        }.also {
            if (tmp.exists() && !tmp.delete()) {
                FaserfLogger.w(TAG, "Could not delete temp pull file ${tmp.name}")
            }
        }
    }

    override suspend fun sendKey(key: RemoteKey): Result<Unit> =
        shell("input keyevent ${key.androidKeyCode}").map { Unit }

    override suspend fun sendText(text: String): Result<Unit> {
        val encoded = text.replace("%", "%25").replace(" ", "%s")
        return shell("input text ${shellEscape(encoded)}").map { Unit }
    }

    override suspend fun sendPointer(event: PointerEvent): Result<Unit> = when (event) {
        is PointerEvent.Move -> shell("input swipe 500 500 ${(500 + event.dx).toInt()} ${(500 + event.dy).toInt()} 60").map { Unit }
        is PointerEvent.Tap -> {
            val x = if (event.x >= 0f) event.x.toInt() else 960
            val y = if (event.y >= 0f) event.y.toInt() else 540
            shell("input tap $x $y").map { Unit }
        }
        is PointerEvent.Scroll -> shell("input swipe 960 540 ${(960 - event.dx).toInt()} ${(540 - event.dy).toInt()} 120").map { Unit }
        is PointerEvent.LongPress -> {
            val x = if (event.x >= 0f) event.x.toInt() else 960
            val y = if (event.y >= 0f) event.y.toInt() else 540
            shell("input swipe $x $y $x $y 650").map { Unit }
        }
    }

    override suspend fun sendGamepad(event: GamepadEvent): Result<Unit> =
        if (event.pressed) sendKey(event.key) else Result.success(Unit)

    override suspend fun readVitals(): Result<TvVitals> =
        shell("cat /proc/meminfo; echo '---DF---'; df -m /data; echo '---UP---'; cat /proc/uptime").map { res ->
            parseBasicVitals(res.stdout)
        }

    override suspend fun readAppStats(): Result<List<AppProcessStat>> =
        shell("dumpsys meminfo --short 2>/dev/null || ps -A -o NAME,RSS").map { res ->
            parseProcessList(res.stdout)
        }

    override suspend fun readNowPlaying(): Result<NowPlayingState> =
        shell("dumpsys media_session | head -n 80").map { res -> parseNowPlaying(res.stdout) }

    override suspend fun captureScreenshotPng(): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val stream = requireClient().open("shell:screencap -p")
            stream.use { s ->
                val out = ByteArrayOutputStream()
                val buf = s.source.buffer()
                while (!buf.exhausted()) {
                    out.write(buf.readByteArray())
                }
                out.toByteArray()
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Screenshot capture failed: ${err.message}", err)
        }
    }

    override suspend fun sendCastFrame(frame: CastFrame): Result<Unit> =
        Result.failure(UnsupportedOperationException("Use Companion WS fast-path for low-latency cast frames."))

    override suspend fun readAdbKeys(): Result<List<String>> =
        shell("cat /data/misc/adb/adb_keys 2>/dev/null || cat /adb_keys 2>/dev/null").map { res ->
            res.stdout.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        }

    override suspend fun writeAdbKeys(lines: List<String>): Result<Unit> {
        val payload = lines.joinToString("\n").replace("'", "'\"'\"'")
        return shell("printf '%s\n' '$payload' > /data/misc/adb/adb_keys").map { Unit }
    }

    companion object {
        private const val TAG = "AdbDirectTransport"
        const val LOOPBACK_HOST = "127.0.0.1"
        private const val FILE_MODE_0644 = 420 // octal 0644

        fun shellEscape(value: String): String = "'${value.replace("'", "'\"'\"'")}'"

        internal fun parseLsLa(basePath: String, output: String): List<TvFileEntry> =
            output.lineSequence().mapNotNull { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("total ")) return@mapNotNull null
                val parts = trimmed.split(Regex("\\s+"), limit = 8)
                if (parts.size < 8) return@mapNotNull null
                val name = parts[7].substringBefore(" -> ")
                if (name == "." || name == "..") return@mapNotNull null
                val full = if (basePath.endsWith("/")) "$basePath$name" else "$basePath/$name"
                TvFileEntry(
                    name = name,
                    path = full,
                    isDirectory = parts[0].startsWith("d"),
                    sizeBytes = parts[4].toLongOrNull() ?: 0L,
                )
            }.toList()

        internal fun parseBasicVitals(raw: String): TvVitals {
            val totalKb = Regex("""MemTotal:\s+(\d+)""").find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val availKb = Regex("""MemAvailable:\s+(\d+)""").find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val dfLine = raw.substringAfter("---DF---", "").lineSequence().drop(1).firstOrNull { it.contains("/") }.orEmpty()
            val dfCols = dfLine.trim().split(Regex("\\s+"))
            val storageTotal = dfCols.getOrNull(1)?.toLongOrNull() ?: 0L
            val storageUsed = dfCols.getOrNull(2)?.toLongOrNull() ?: 0L
            val uptime = raw.substringAfter("---UP---", "").trim().substringBefore(" ").toDoubleOrNull()?.toLong() ?: 0L
            return TvVitals(
                ramUsedMb = ((totalKb - availKb).coerceAtLeast(0L)) / 1024L,
                ramTotalMb = totalKb / 1024L,
                storageUsedMb = storageUsed,
                storageTotalMb = storageTotal,
                uptimeSeconds = uptime,
            )
        }

        private fun parseProcessList(raw: String): List<AppProcessStat> =
            raw.lineSequence().drop(1).mapNotNull { line ->
                val cols = line.trim().split(Regex("\\s+"))
                val name = cols.firstOrNull()?.takeIf { it.contains(".") } ?: return@mapNotNull null
                val rssKb = cols.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
                AppProcessStat(packageName = name, label = name.substringAfterLast("."), cpuPercent = 0f, ramMb = rssKb / 1024L)
            }.sortedByDescending { it.ramMb }.take(40).toList()

        internal fun parseNowPlaying(raw: String): NowPlayingState {
            val playing = raw.contains("state=3") || raw.contains("PLAYING")
            val desc = Regex("""description=([^,\n]+)""").find(raw)?.groupValues?.get(1).orEmpty().trim()
            val pkg = Regex("""package=([A-Za-z0-9._]+)""").find(raw)?.groupValues?.get(1).orEmpty()
            val fixed = raw.contains("fixedVolume=true", ignoreCase = true)
            return NowPlayingState(title = desc, appPackage = pkg, appLabel = pkg.substringAfterLast("."), isPlaying = playing, fixedHdmiVolume = fixed)
        }
    }
}
