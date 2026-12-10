package com.edde746.plezy.monitoring

import com.edde746.plezy.arr.normalizeArrUrl
import com.edde746.plezy.log.LogRedaction
import com.edde746.plezy.secrets.SecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.*

/** Fork: optional, profile-scoped download and streaming services share the Arr secure-storage contract. */
enum class ServiceCredentials { API_KEY, USER_PASSWORD, PASSWORD_ONLY }

enum class MonitorService(val id: String, val title: String, val credentials: ServiceCredentials) {
    SABNZBD("sabnzbd", "SABnzbd", ServiceCredentials.API_KEY),
    NZBGET("nzbget", "NZBGet", ServiceCredentials.USER_PASSWORD),
    TRANSMISSION("transmission", "Transmission", ServiceCredentials.USER_PASSWORD),
    QBITTORRENT("qbittorrent", "qBittorrent", ServiceCredentials.USER_PASSWORD),
    DELUGE("deluge", "Deluge", ServiceCredentials.PASSWORD_ONLY),
    RTORRENT("rtorrent", "rTorrent / ruTorrent", ServiceCredentials.USER_PASSWORD),
    TAUTULLI("tautulli", "Tautulli", ServiceCredentials.API_KEY);
    companion object { val downloadClients = listOf(SABNZBD, TRANSMISSION, NZBGET, QBITTORRENT, DELUGE, RTORRENT) }
}

/** Fork: no saved credential is exposed through observable UI state or a generated toString. */
class ServiceConnection(url: String, apiKey: String = "", username: String = "", password: String = "") {
    val url = normalizeArrUrl(url)
    val apiKey = credential(apiKey.trim())
    val username = credential(username.trim()).also { require(':' !in it) }
    val password = credential(password)
    fun validate(service: MonitorService): ServiceConnection = apply {
        when (service.credentials) {
            ServiceCredentials.API_KEY -> require(apiKey.isNotEmpty())
            ServiceCredentials.USER_PASSWORD -> {
                require(username.isNotEmpty() || password.isEmpty())
                if (service == MonitorService.QBITTORRENT) require(username.isNotEmpty() && password.isNotEmpty())
            }
            ServiceCredentials.PASSWORD_ONLY -> require(username.isEmpty() && password.isNotEmpty())
        }
    }
    override fun toString() = "ServiceConnection([redacted])"
    private fun credential(value: String): String = value.also {
        require(it.length <= 512 && it.none(Char::isISOControl))
        if (it.isNotEmpty()) LogRedaction.registerCustomValue(it)
    }
}

/** Fork: connection URLs and credentials stay together in one secret, isolated from settings exports. */
class ServiceConnections(private val secrets: SecretStore, private val profileId: String) {
    private fun key(service: MonitorService) = "monitor.$profileId.${service.id}"
    companion object {
        private val revision = MutableStateFlow(0L)
        val changes: StateFlow<Long> = revision
    }
    suspend fun get(service: MonitorService): ServiceConnection? = secrets.get(key(service))?.let {
        val value = Json.parseToJsonElement(it.decodeToString()).jsonObject
        ServiceConnection(value.text("url").orEmpty(), value.text("apiKey").orEmpty(), value.text("username").orEmpty(), value.text("password").orEmpty()).validate(service)
    }
    suspend fun put(service: MonitorService, connection: ServiceConnection) {
        connection.validate(service)
        val value = buildJsonObject {
            put("url", connection.url); put("apiKey", connection.apiKey)
            put("username", connection.username); put("password", connection.password)
        }
        secrets.put(key(service), value.toString().encodeToByteArray())
        revision.value++
    }
    suspend fun delete(service: MonitorService) { secrets.delete(key(service)); revision.value++ }
}

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
internal fun JsonObject.nonnegative(key: String): Long = number(key)?.coerceIn(0.0, Long.MAX_VALUE.toDouble())?.toLong() ?: 0L
