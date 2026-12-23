// SPDX-License-Identifier: MIT
package de.faserf.tvremote.monitor

import de.faserf.tvremote.transport.AppProcessStat
import de.faserf.tvremote.transport.TvTransport
import de.faserf.tvremote.transport.TvVitals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NetworkSample(
    val timestampMs: Long,
    val rxBytesPerSec: Long,
    val txBytesPerSec: Long,
)

data class TvHardwareFacts(
    val manufacturer: String = "",
    val model: String = "",
    val deviceCode: String = "",
    val androidVersion: String = "",
    val sdkInt: Int = 0,
    val abi: String = "",
    val connectedPeripherals: List<String> = emptyList(),
)

/**
 * Advanced TV telemetry monitor:
 * CPU / RAM / Storage gauges, 60-second rolling network sparkline, hardware facts & peripherals,
 * and per-app CPU/RAM/connections/data stats.
 */
class TvAdvancedMonitor {
    private val _vitals = MutableStateFlow(TvVitals())
    val vitals: StateFlow<TvVitals> = _vitals.asStateFlow()

    private val _sparkline = MutableStateFlow<List<NetworkSample>>(emptyList())
    val networkSparkline60s: StateFlow<List<NetworkSample>> = _sparkline.asStateFlow()

    private val _appStats = MutableStateFlow<List<AppProcessStat>>(emptyList())
    val appStats: StateFlow<List<AppProcessStat>> = _appStats.asStateFlow()

    private var lastRxBytes: Long? = null
    private var lastTxBytes: Long? = null
    private var lastSampleMs: Long = 0L

    suspend fun poll(transport: TvTransport): Result<TvVitals> {
        val base = transport.readVitals().getOrElse { return Result.failure(it) }
        val cpuPct = transport.shell("grep '^cpu ' /proc/stat").getOrNull()?.stdout
            ?.let(::estimateCpuPercent) ?: base.cpuPercent
        val netRaw = transport.shell("cat /proc/net/dev").getOrNull()?.stdout.orEmpty()
        val (rxTotal, txTotal) = parseNetDevTotals(netRaw)
        val now = System.currentTimeMillis()
        val elapsedSec = ((now - lastSampleMs).coerceAtLeast(500L)) / 1000.0
        val rxRate = if (lastRxBytes != null && rxTotal >= lastRxBytes!!) ((rxTotal - lastRxBytes!!) / elapsedSec).toLong() else 0L
        val txRate = if (lastTxBytes != null && txTotal >= lastTxBytes!!) ((txTotal - lastTxBytes!!) / elapsedSec).toLong() else 0L
        lastRxBytes = rxTotal
        lastTxBytes = txTotal
        lastSampleMs = now

        val enriched = base.copy(cpuPercent = cpuPct, rxBytesPerSec = rxRate, txBytesPerSec = txRate, timestampMs = now)
        _vitals.value = enriched
        val history = (_sparkline.value + NetworkSample(now, rxRate, txRate)).takeLast(MAX_SPARKLINE_SAMPLES)
        _sparkline.value = history
        return Result.success(enriched)
    }

    suspend fun pollAppStats(transport: TvTransport): Result<List<AppProcessStat>> =
        transport.readAppStats().onSuccess { _appStats.value = it }

    suspend fun fetchHardwareFacts(transport: TvTransport): Result<TvHardwareFacts> =
        transport.shell(
            "echo MFR=$(getprop ro.product.manufacturer); " +
                "echo MDL=$(getprop ro.product.model); " +
                "echo DEV=$(getprop ro.product.device); " +
                "echo REL=$(getprop ro.build.version.release); " +
                "echo SDK=$(getprop ro.build.version.sdk); " +
                "echo ABI=$(getprop ro.product.cpu.abi); " +
                "echo USB=$(lsusb 2>/dev/null | head -n 5 | tr '\\n' ';')",
        ).map { res -> parseHardwareFacts(res.stdout) }

    companion object {
        private const val MAX_SPARKLINE_SAMPLES = 60

        fun parseNetDevTotals(raw: String): Pair<Long, Long> {
            var rx = 0L
            var tx = 0L
            raw.lineSequence().forEach { line ->
                if (!line.contains(":") || line.trim().startsWith("lo:")) return@forEach
                val cols = line.substringAfter(":").trim().split(Regex("\\s+"))
                rx += cols.getOrNull(0)?.toLongOrNull() ?: 0L
                tx += cols.getOrNull(8)?.toLongOrNull() ?: 0L
            }
            return rx to tx
        }

        private fun estimateCpuPercent(procStatLine: String): Float {
            val vals = procStatLine.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toDoubleOrNull() }
            if (vals.size < 4) return 0f
            val idle = vals[3]
            val total = vals.sum().coerceAtLeast(1.0)
            return (((total - idle) / total) * 100.0).toFloat().coerceIn(0f, 100f)
        }

        fun parseHardwareFacts(raw: String): TvHardwareFacts {
            val map = raw.lineSequence()
                .filter { it.contains("=") }
                .associate { it.substringBefore("=").trim() to it.substringAfter("=").trim() }
            val usb = map["USB"].orEmpty().split(";").map { it.trim() }.filter { it.isNotEmpty() }
            return TvHardwareFacts(
                manufacturer = map["MFR"].orEmpty(),
                model = map["MDL"].orEmpty(),
                deviceCode = map["DEV"].orEmpty(),
                androidVersion = map["REL"].orEmpty(),
                sdkInt = map["SDK"]?.toIntOrNull() ?: 0,
                abi = map["ABI"].orEmpty(),
                connectedPeripherals = usb,
            )
        }
    }
}
