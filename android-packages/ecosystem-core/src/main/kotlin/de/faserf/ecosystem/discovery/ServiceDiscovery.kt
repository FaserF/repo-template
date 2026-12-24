package de.faserf.ecosystem.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class DiscoveredService(
    val service: String,
    val instanceId: String,
    val version: String,
    val baseUrl: String,
    val capabilities: List<String> = emptyList(),
    val authModes: List<String> = emptyList(),
    val bootstrapApi: String = "",
    val backupApi: String = "",
)

object DiscoveryParser {
    const val MDNS_MEDIA_HUB = "_faserf-media._tcp."
    const val MDNS_HERMES = "_faserf-hermes._tcp."

    fun parseAnnouncementJson(payload: String): DiscoveredService? = runCatching {
        val o = JSONObject(payload)
        val baseUrl = o.optString("base_url").trim().trimEnd('/')
        if (baseUrl.isBlank()) return null
        DiscoveredService(
            service = o.optString("service", "unknown"),
            instanceId = o.optString("instance_id", baseUrl),
            version = o.optString("version", "0.0.0"),
            baseUrl = baseUrl,
            capabilities = o.optJSONArray("capabilities").toStringList(),
            authModes = o.optJSONArray("auth_modes").toStringList(),
            bootstrapApi = o.optString("bootstrap_api"),
            backupApi = o.optString("backup_api"),
        )
    }.getOrNull()

    fun parseTxtRecord(
        logicalService: String,
        serviceName: String,
        hostAddress: String,
        port: Int,
        attrs: Map<String, String>,
    ): DiscoveredService? {
        val baseUrl = attrs["base_url"]?.trim()?.trimEnd('/').orEmpty().ifBlank {
            if (hostAddress.isBlank() || port <= 0) return null
            "http://$hostAddress:$port"
        }
        return DiscoveredService(
            service = attrs["service"]?.ifBlank { logicalService } ?: logicalService,
            instanceId = attrs["instance_id"]?.ifBlank { "$serviceName:$port" } ?: "$serviceName:$port",
            version = attrs["version"].orEmpty().ifBlank { "1.0.0" },
            baseUrl = baseUrl,
            capabilities = attrs["capabilities"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            authModes = attrs["auth_modes"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            bootstrapApi = attrs["bootstrap_api"].orEmpty(),
            backupApi = attrs["backup_api"].orEmpty(),
        )
    }

    private fun JSONArray?.toStringList(): List<String> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).trim().ifEmpty { null } }
}

class ServiceDiscovery(
    private val context: Context,
    private val autoStopTimeoutMs: Long = AUTO_STOP_TIMEOUT_MS,
    private val onAutoSelect: ((DiscoveredService) -> Unit)? = null,
) {
    private val _services = MutableStateFlow<Map<String, DiscoveredService>>(emptyMap())
    val services: StateFlow<Map<String, DiscoveredService>> = _services.asStateFlow()
    private val nsd by lazy { context.getSystemService(Context.NSD_SERVICE) as? NsdManager }
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val autoStopRunnable = Runnable { stop() }

    fun start() {
        stop()
        startMdns(DiscoveryParser.MDNS_MEDIA_HUB, "media_hub")
        startMdns(DiscoveryParser.MDNS_HERMES, "hermes")
        if (autoStopTimeoutMs > 0L) {
            mainHandler.postDelayed(autoStopRunnable, autoStopTimeoutMs)
        }
    }

    fun ingestMqttAnnouncement(topic: String, payload: String): DiscoveredService? {
        if (topic.endsWith("/pair_request")) return null
        val parsed = DiscoveryParser.parseAnnouncementJson(payload) ?: return null
        record(parsed)
        return parsed
    }

    private fun record(svc: DiscoveredService) {
        _services.value = _services.value + ("${svc.service}:${svc.instanceId}" to svc)
        onAutoSelect?.invoke(svc)
    }

    private fun startMdns(serviceType: String, logicalService: String) {
        val manager = nsd ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { runCatching { manager.stopServiceDiscovery(this) } }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(service: NsdServiceInfo) {
                runCatching {
                    manager.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val host = info.host?.hostAddress ?: return
                            val attrs = info.attributes?.mapValues { (_, v) -> v?.let { String(it, Charsets.UTF_8) }.orEmpty() }.orEmpty()
                            DiscoveryParser.parseTxtRecord(logicalService, info.serviceName.orEmpty(), host, info.port, attrs)?.let(::record)
                        }
                    })
                }
            }
        }
        listeners.add(listener)
        runCatching { manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun stop() {
        runCatching { mainHandler.removeCallbacks(autoStopRunnable) }
        val manager = nsd ?: return
        listeners.forEach { runCatching { manager.stopServiceDiscovery(it) } }
        listeners.clear()
    }

    companion object {
        const val AUTO_STOP_TIMEOUT_MS = 15_000L
    }
}
