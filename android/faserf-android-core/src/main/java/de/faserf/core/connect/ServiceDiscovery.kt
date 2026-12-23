package de.faserf.core.connect

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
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

/**
 * Pure parser for MQTT discovery JSON announcements and mDNS TXT attributes.
 */
object DiscoveryParser {
    const val MDNS_MEDIA_HUB = "_faserf-media._tcp."
    const val MDNS_REVERA_HUB = "_revera-hub._tcp."
    const val MDNS_HERMES = "_faserf-hermes._tcp."

    fun parseAnnouncementJson(payload: String): DiscoveredService? = runCatching {
        val o = JSONObject(payload)
        val baseUrl = o.optString("base_url").trim().trimEnd('/')
        if (baseUrl.isBlank()) return null
        val caps = o.optJSONArray("capabilities").toStringList()
        val auth = o.optJSONArray("auth_modes").toStringList()
        DiscoveredService(
            service = o.optString("service", "unknown"),
            instanceId = o.optString("instance_id", baseUrl),
            version = o.optString("version", "0.0.0"),
            baseUrl = baseUrl,
            capabilities = caps,
            authModes = auth,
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
        val explicitBase = attrs["base_url"]?.trim()?.trimEnd('/').orEmpty()
        val baseUrl = explicitBase.ifBlank {
            if (hostAddress.isBlank() || port <= 0) return null
            "http://$hostAddress:$port"
        }
        val service = attrs["service"]?.ifBlank { logicalService } ?: logicalService
        val instanceId = attrs["instance_id"]?.ifBlank { "$serviceName:$port" } ?: "$serviceName:$port"
        val version = attrs["version"].orEmpty().ifBlank { "1.0.0" }
        val caps = attrs["capabilities"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val auth = attrs["auth_modes"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        return DiscoveredService(
            service = service,
            instanceId = instanceId,
            version = version,
            baseUrl = baseUrl,
            capabilities = caps,
            authModes = auth,
            bootstrapApi = attrs["bootstrap_api"].orEmpty(),
            backupApi = attrs["backup_api"].orEmpty(),
        )
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val s = optString(i).trim()
                if (s.isNotEmpty()) add(s)
            }
        }
    }
}

/**
 * Unified mDNS (`NsdManager`) + optional MQTT discovery registry for FaserF Media Hub
 * (both `_faserf-media._tcp.` and legacy `_revera-hub._tcp.`) and Hermes Agent.
 */
class ServiceDiscovery(
    private val context: Context,
    private val onAutoSelect: ((DiscoveredService) -> Unit)? = null,
) {
    private val _services = MutableStateFlow<Map<String, DiscoveredService>>(emptyMap())
    val services: StateFlow<Map<String, DiscoveredService>> = _services.asStateFlow()

    private val nsd by lazy { context.getSystemService(Context.NSD_SERVICE) as? NsdManager }
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()

    fun start() {
        stop()
        startMdns(DiscoveryParser.MDNS_MEDIA_HUB, "media_hub")
        startMdns(DiscoveryParser.MDNS_REVERA_HUB, "media_hub")
        startMdns(DiscoveryParser.MDNS_HERMES, "hermes")
    }

    fun ingestMqttAnnouncement(topic: String, payload: String): DiscoveredService? {
        if (topic.endsWith("/pair_request")) return null
        val parsed = DiscoveryParser.parseAnnouncementJson(payload) ?: return null
        record(parsed)
        return parsed
    }

    private fun record(svc: DiscoveredService) {
        val key = "${svc.service}:${svc.instanceId}"
        _services.value = _services.value + (key to svc)
        onAutoSelect?.invoke(svc)
    }

    private fun startMdns(serviceType: String, logicalService: String) {
        val manager = nsd ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { manager.stopServiceDiscovery(this) }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(service: NsdServiceInfo) {
                runCatching {
                    manager.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val host = info.host?.hostAddress ?: return
                            val attrs = info.attributes?.mapValues { (_, v) ->
                                v?.let { String(it, Charsets.UTF_8) }.orEmpty()
                            }.orEmpty()
                            val parsed = DiscoveryParser.parseTxtRecord(
                                logicalService = logicalService,
                                serviceName = info.serviceName.orEmpty(),
                                hostAddress = host,
                                port = info.port,
                                attrs = attrs,
                            ) ?: return
                            record(parsed)
                        }
                    })
                }
            }
        }
        listeners.add(listener)
        runCatching { manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun stop() {
        val manager = nsd ?: return
        listeners.forEach { runCatching { manager.stopServiceDiscovery(it) } }
        listeners.clear()
    }
}
