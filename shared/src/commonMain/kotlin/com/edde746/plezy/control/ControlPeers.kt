package com.edde746.plezy.control

import com.edde746.plezy.cast.CastService
import com.edde746.plezy.presentation.cast.CastDeviceKind

/**
 * Fork: another CouchGoblin device discovered on the LAN that exposes the remote-control API.
 * Never carries tokens or secrets.
 */
data class ControlPeer(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val platform: String? = null,
    val kind: CastDeviceKind? = null,
    val webUiEnabled: Boolean = false,
)

/**
 * Fork: merges DNS-SD services from `_couchgoblin._tcp` ([controlServices]) and `_plezy-cast._tcp` ([castServices])
 * into a deduplicated, sorted list of remote-control peers, excluding this device ([selfId] and [localAddresses]).
 * Services from `_plezy-cast._tcp` are included only when they explicitly advertise a valid `controlPort` TXT record.
 */
fun mergeControlPeers(
    controlServices: List<CastService>,
    castServices: List<CastService>,
    selfId: String? = null,
    localAddresses: Set<String> = emptySet(),
): List<ControlPeer> {
    val localKeys = localAddresses.mapTo(HashSet(), ::normalizeHostKey)
    val byId = LinkedHashMap<String, ControlPeer>()
    val seenEndpoint = HashSet<String>()

    fun add(service: CastService, explicitControlService: Boolean) {
        if (service.hosts.isEmpty()) return
        val txtId = service.txt["id"]?.trim()?.takeIf { it.isNotEmpty() }
        if (selfId != null && txtId == selfId) return
        if (localKeys.isNotEmpty() && service.hosts.all { normalizeHostKey(it) in localKeys }) return
        val port = service.txt["controlPort"]?.toIntOrNull()?.takeIf { it in 1..65535 }
            ?: (if (explicitControlService) service.port.takeIf { it in 1..65535 } else null)
            ?: return
        val host = service.hosts.firstOrNull { ':' !in it } ?: service.hosts.first()
        val endpointKey = "${normalizeHostKey(host)}:$port"
        val id = txtId ?: endpointKey
        if (id in byId || endpointKey in seenEndpoint) return
        val name = service.txt["controlName"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: service.txt["name"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: service.instance.trim().ifEmpty { host }
        val platform = service.txt["platform"]?.trim()?.takeIf { it.isNotEmpty() }
        val kind = service.txt["kind"]?.trim()?.let { raw -> CastDeviceKind.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } }
        val webUiEnabled = service.txt["webUi"] == "1" || service.txt["webUiEnabled"] == "true"
        byId[id] = ControlPeer(
            id = id,
            name = name,
            host = host,
            port = port,
            platform = platform,
            kind = kind,
            webUiEnabled = webUiEnabled,
        )
        seenEndpoint += endpointKey
    }

    // Prefer dedicated _couchgoblin._tcp advertisements over fallback _plezy-cast._tcp entries.
    controlServices.forEach { add(it, explicitControlService = true) }
    castServices.forEach { add(it, explicitControlService = false) }
    return byId.values.sortedWith(compareBy<ControlPeer>({ it.name.lowercase() }, { it.host }, { it.port }))
}

private fun normalizeHostKey(host: String): String =
    host.substringBefore('%').removePrefix("[").removeSuffix("]").lowercase()
