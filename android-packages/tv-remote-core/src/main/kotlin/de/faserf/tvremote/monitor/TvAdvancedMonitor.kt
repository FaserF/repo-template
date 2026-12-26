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
    private var lastCpuBusy: Double? = null
    private var lastCpuTotal: Double? = null

    suspend fun poll(transport: TvTransport): Result<TvVitals> {
        val base = transport.readVitals().getOrElse { return Result.failure(it) }
        val statLine = transport.shell("grep '^cpu ' /proc/stat").getOrNull()?.stdout.orEmpty()
        val sample = parseCpuCounters(statLine)
        val cpuPct = if (sample != null) {
            val pct = computeCpuDeltaPercent(lastCpuBusy, lastCpuTotal, sample.first, sample.second)
            lastCpuBusy = sample.first
            lastCpuTotal = sample.second
            pct
        } else {
            base.cpuPercent
        }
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
                "echo USB=$(lsusb 2>/dev/null | head -n 5 | tr '\\n' ';'); " +
                "echo '---BT---'; dumpsys bluetooth_manager 2>/dev/null | sed -n '/Bonded devices:/,/^\\s*\$/p' | head -n 12; " +
                "echo '---VOL---'; sm list-volumes public 2>/dev/null | head -n 8; " +
                "echo '---HDMI---'; dumpsys hdmi_control 2>/dev/null | grep -E 'mActiveSource|osd_name|device_type' | head -n 6; " +
                "echo '---AUDIO---'; dumpsys audio 2>/dev/null | grep -E 'Devices:|mFixedVolumeDevices' | head -n 6",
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

        fun parseCpuCounters(procStatLine: String): Pair<Double, Double>? {
            val vals = procStatLine.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toDoubleOrNull() }
            if (vals.size < 4) return null
            val idle = vals[3] + (vals.getOrNull(4) ?: 0.0)
            val total = vals.sum()
            return (total - idle) to total
        }

        /** True 2-sample `/proc/stat` delta CPU percentage (returns 0f on first sample). */
        fun computeCpuDeltaPercent(
            prevBusy: Double?,
            prevTotal: Double?,
            curBusy: Double,
            curTotal: Double,
        ): Float {
            if (prevBusy == null || prevTotal == null) return 0f
            val dTotal = curTotal - prevTotal
            val dBusy = curBusy - prevBusy
            if (dTotal <= 0.0) return 0f
            return ((dBusy / dTotal) * 100.0).toFloat().coerceIn(0f, 100f)
        }

        fun parseHardwareFacts(raw: String): TvHardwareFacts {
            val headerPart = raw.substringBefore("---BT---")
            val btPart = raw.substringAfter("---BT---", "").substringBefore("---VOL---")
            val volPart = raw.substringAfter("---VOL---", "").substringBefore("---HDMI---")
            val hdmiPart = raw.substringAfter("---HDMI---", "").substringBefore("---AUDIO---")
            val map = headerPart.lineSequence()
                .filter { it.contains("=") }
                .associate { it.substringBefore("=").trim() to it.substringAfter("=").trim() }
            val peripherals = mutableListOf<String>()
            peripherals.addAll(map["USB"].orEmpty().split(";").map { it.trim() }.filter { it.isNotEmpty() })
            Regex("""^\s*[0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5}\s+\[[^\]]*]\s+(.+)$""", RegexOption.MULTILINE)
                .findAll(btPart).forEach { peripherals.add("BT: ${it.groupValues[1].trim()}") }
            volPart.lineSequence().map { it.trim() }.filter { it.startsWith("public") }.forEach {
                peripherals.add("USB Storage: ${it.substringAfterLast(" ")}")
            }
            if (hdmiPart.contains("mActiveSource", ignoreCase = true)) peripherals.add("HDMI-CEC Active")
            return TvHardwareFacts(
                manufacturer = map["MFR"].orEmpty(),
                model = map["MDL"].orEmpty(),
                deviceCode = map["DEV"].orEmpty(),
                androidVersion = map["REL"].orEmpty(),
                sdkInt = map["SDK"]?.toIntOrNull() ?: 0,
                abi = map["ABI"].orEmpty(),
                connectedPeripherals = peripherals.distinct(),
            )
        }
    }
}
