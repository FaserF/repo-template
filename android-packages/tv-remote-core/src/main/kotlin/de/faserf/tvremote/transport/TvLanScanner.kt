// SPDX-License-Identifier: MIT
package de.faserf.tvremote.transport

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import de.faserf.ecosystem.logging.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

data class DiscoveredTvEndpoint(
    val name: String,
    val host: String,
    val adbPort: Int? = null,
    val pairingPort: Int? = null,
    val companionPort: Int? = null,
    val isLoopback: Boolean = host == AdbDirectTransport.LOOPBACK_HOST,
    val source: String = "mdns",
)

/**
 * Discovers TVs on the local LAN using a 10-second mDNS scan (`_adb-tls-connect._tcp`,
 * `_adb-tls-pairing._tcp`, `_faserf-tv._tcp`), local `/24` TCP `:5555` probe, and
 * optional `127.0.0.1:5555` "This TV" loopback self-management mode on Android TV.
 */
class TvLanScanner(private val context: Context) {
    private val _endpoints = MutableStateFlow<List<DiscoveredTvEndpoint>>(emptyList())
    val endpoints: StateFlow<List<DiscoveredTvEndpoint>> = _endpoints.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val nsd by lazy { context.getSystemService(Context.NSD_SERVICE) as? NsdManager }
    private val activeListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val map = linkedMapOf<String, DiscoveredTvEndpoint>()

    suspend fun scan(includeLoopback: Boolean = false, durationMs: Long = 10_000L): List<DiscoveredTvEndpoint> =
        withContext(Dispatchers.IO) {
            stopMdns()
            map.clear()
            _isScanning.value = true
            try {
                if (includeLoopback) {
                    val reachable = probeTcp(AdbDirectTransport.LOOPBACK_HOST, 5555, 250)
                    upsert(
                        DiscoveredTvEndpoint(
                            name = if (reachable) "This TV (Loopback)" else "This TV (Enable ADB on 5555)",
                            host = AdbDirectTransport.LOOPBACK_HOST,
                            adbPort = if (reachable) 5555 else null,
                            isLoopback = true,
                            source = "loopback",
                        ),
                    )
                }
                startMdns(MDNS_ADB_CONNECT)
                startMdns(MDNS_ADB_PAIRING)
                startMdns(CompanionWsTransport.MDNS_SERVICE_TYPE)

                val subnetPrefixes = detectLocalIpv4SubnetPrefixes()
                subnetPrefixes.forEach { prefix -> probeSubnet5555(prefix) }
                delay(durationMs.coerceAtLeast(1_000L))
                map.values.toList()
            } finally {
                stopMdns()
                _isScanning.value = false
            }
        }

    /** Continuously rescans LAN & hotspot interfaces every [intervalMs] until cancelled. */
    suspend fun startPeriodicRescan(
        includeLoopback: Boolean = false,
        intervalMs: Long = 10_000L,
    ) {
        while (true) {
            scan(includeLoopback = includeLoopback, durationMs = intervalMs.coerceAtLeast(3_000L))
            delay(500L)
        }
    }

    /** Resolves a fresh `_adb-tls-pairing._tcp` port for [host] before 6-digit pairing. */
    suspend fun resolveFreshPairingPort(host: String, timeoutMs: Long = 4_000L): Int? =
        withContext(Dispatchers.IO) {
            map[host]?.pairingPort?.let { return@withContext it }
            startMdns(MDNS_ADB_PAIRING)
            val deadline = System.currentTimeMillis() + timeoutMs
            try {
                while (System.currentTimeMillis() < deadline) {
                    val found = map[host]?.pairingPort
                    if (found != null) return@withContext found
                    delay(200L)
                }
                null
            } finally {
                stopMdns()
            }
        }

    /** Follows standby port changes on Android 11+ wireless debugging after TV wake. */
    suspend fun followStandbyPort(host: String, lastKnownPort: Int, timeoutMs: Long = 3_500L): Int? =
        withContext(Dispatchers.IO) {
            if (probeTcp(host, lastKnownPort, 300)) return@withContext lastKnownPort
            if (probeTcp(host, 5555, 300)) return@withContext 5555
            startMdns(MDNS_ADB_CONNECT)
            val deadline = System.currentTimeMillis() + timeoutMs
            try {
                while (System.currentTimeMillis() < deadline) {
                    val discovered = map[host]?.adbPort
                    if (discovered != null && probeTcp(host, discovered, 300)) return@withContext discovered
                    delay(250L)
                }
                null
            } finally {
                stopMdns()
            }
        }

    fun manualEndpoint(hostInput: String, adbPort: Int = 5555, companionPort: Int? = null): Result<DiscoveredTvEndpoint> {
        val cleaned = hostInput.trim()
        if (!isValidHost(cleaned)) {
            return Result.failure(IllegalArgumentException("Invalid IP or hostname: $cleaned"))
        }
        val ep = DiscoveredTvEndpoint(
            name = "Manual ($cleaned)",
            host = cleaned,
            adbPort = adbPort.takeIf { it in 1..65535 },
            companionPort = companionPort?.takeIf { it in 1..65535 },
            isLoopback = cleaned == AdbDirectTransport.LOOPBACK_HOST,
            source = "manual",
        )
        upsert(ep)
        return Result.success(ep)
    }

    private suspend fun probeSubnet5555(prefix: String) = coroutineScope {
        (1..254).chunked(32).forEach { batch ->
            batch.map { octet ->
                async(Dispatchers.IO) {
                    val ip = "$prefix.$octet"
                    if (probeTcp(ip, 5555, 180)) {
                        upsert(DiscoveredTvEndpoint(name = "TV ($ip)", host = ip, adbPort = 5555, source = "subnet"))
                    }
                }
            }.awaitAll()
        }
    }

    private fun startMdns(serviceType: String) {
        val mgr = nsd ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                FaserfLogger.w(TAG, "mDNS start failed for $serviceType code=$errorCode")
                runCatching { mgr.stopServiceDiscovery(this) }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                FaserfLogger.w(TAG, "mDNS stop failed for $serviceType code=$errorCode")
            }
            override fun onServiceFound(service: NsdServiceInfo) {
                runCatching {
                    @Suppress("DEPRECATION")
                    mgr.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            FaserfLogger.d(TAG, "mDNS resolve failed ${info.serviceName} code=$errorCode")
                        }
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val ip = info.host?.hostAddress ?: return
                            val name = info.serviceName.orEmpty().ifBlank { ip }
                            when {
                                serviceType.contains("_adb-tls-connect") ->
                                    upsert(DiscoveredTvEndpoint(name, ip, adbPort = info.port, source = "mdns-adb"))
                                serviceType.contains("_adb-tls-pairing") ->
                                    upsert(DiscoveredTvEndpoint(name, ip, pairingPort = info.port, source = "mdns-pair"))
                                serviceType.contains("_faserf-tv") ->
                                    upsert(DiscoveredTvEndpoint(name, ip, companionPort = info.port, source = "mdns-ws"))
                            }
                        }
                    })
                }.onFailure { err ->
                    FaserfLogger.w(TAG, "mDNS resolve threw: ${err.message}", err)
                }
            }
        }
        activeListeners.add(listener)
        runCatching { mgr.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { err -> FaserfLogger.w(TAG, "discoverServices failed: ${err.message}", err) }
    }

    private fun stopMdns() {
        val mgr = nsd ?: return
        activeListeners.forEach { listener ->
            runCatching { mgr.stopServiceDiscovery(listener) }.onFailure { err ->
                FaserfLogger.d(TAG, "stopServiceDiscovery note: ${err.message}")
            }
        }
        activeListeners.clear()
    }

    private fun upsert(entry: DiscoveredTvEndpoint) {
        synchronized(map) {
            val prev = map[entry.host]
            map[entry.host] = if (prev == null) entry else prev.copy(
                name = if (prev.name.startsWith("TV (") && !entry.name.startsWith("TV (")) entry.name else prev.name,
                adbPort = entry.adbPort ?: prev.adbPort,
                pairingPort = entry.pairingPort ?: prev.pairingPort,
                companionPort = entry.companionPort ?: prev.companionPort,
                isLoopback = prev.isLoopback || entry.isLoopback,
            )
            _endpoints.value = map.values.toList()
        }
    }

    private fun detectLocalIpv4SubnetPrefixes(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { iface ->
                iface.inetAddresses.toList()
                    .filterIsInstance<Inet4Address>()
                    .filter { !it.isLoopbackAddress }
                    .mapNotNull { it.hostAddress?.substringBeforeLast(".") }
            }
            .distinct()
    }.onFailure { err ->
        FaserfLogger.w(TAG, "Subnet prefix detection failed: ${err.message}", err)
    }.getOrDefault(emptyList())

    private fun probeTcp(host: String, port: Int, timeoutMs: Int): Boolean =
        runCatching {
            Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
            true
        }.getOrElse { false }

    companion object {
        private const val TAG = "TvLanScanner"
        const val MDNS_ADB_CONNECT = "_adb-tls-connect._tcp."
        const val MDNS_ADB_PAIRING = "_adb-tls-pairing._tcp."

        fun isValidHost(value: String): Boolean {
            if (value.isBlank() || value.length > 253) return false
            return value.matches(Regex("^[A-Za-z0-9._-]+$"))
        }
    }
}
