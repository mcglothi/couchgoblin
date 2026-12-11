package com.edde746.plezy.app

import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.servers.LockGate
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Fork: service connections (Seerr, Sonarr, Radarr, every MonitorService), tests and the Seerr import. Credentials are write-only.
 * Owner: job B.
 */
internal class ConnectionsControl(private val control: AppControl) {
    private val app get() = control.app
    private val json get() = control.json

    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("GET", "/connections", "Each service's URL and configured flag; never credentials", gate = ControlGate.Settings(LockGate.SETTINGS_CONNECTIONS)) { secureConnectionOperation { connections() } },
        ControlRoute("POST", "/connections", "Configures a service for the active profile", body = "{service, url, apiKey?, username?, password?}", gate = ControlGate.Settings(LockGate.SETTINGS_CONNECTIONS)) { secureConnectionOperation { setConnection(it) } },
        ControlRoute("POST", "/connections/remove", "Removes a service connection from the active profile", body = "{service}", gate = ControlGate.Settings(LockGate.SETTINGS_CONNECTIONS)) { secureConnectionOperation { removeConnection(it) } },
        ControlRoute("POST", "/connections/test", "Tests a stored service connection", body = "{service}", gate = ControlGate.Settings(LockGate.SETTINGS_CONNECTIONS)) { secureConnectionOperation { testConnection(it) } },
        ControlRoute("POST", "/connections/seerr-import", "Imports Sonarr and Radarr connections from Seerr", gate = ControlGate.Settings(LockGate.SETTINGS_CONNECTIONS)) { secureConnectionOperation { importFromSeerr() } },
    )
    /** Fork: secure-store failures must not echo serialized connection data through the generic API error handler. */
    private suspend fun secureConnectionOperation(block: suspend () -> ControlResponse): ControlResponse = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (_: Exception) { ControlResponse.error(500, "Could not access secure connection storage") }

    /** Fork: connection credentials stay in the profile's secure store and never enter response JSON. */
    private suspend fun connections(): ControlResponse {
        val profile = app.profiles.active.value?.id ?: return ControlResponse.error(409, "No active profile")
        val arr = com.edde746.plezy.arr.ArrConnections(app.graph.secrets, profile)
        val entries = com.edde746.plezy.arr.ArrService.entries.map { service ->
            val connection = arr.get(service)
            connectionEntry(service.id, service.title, "arr", connection?.url, connection != null, "api_key")
        } + app.seerr.session.value.let { session ->
            connectionEntry("seerr", "Seerr", "seerr", session?.baseUrl, session != null, "api_key")
        } + com.edde746.plezy.monitoring.MonitorService.entries.map { service ->
            val connection = com.edde746.plezy.monitoring.ServiceConnections(app.graph.secrets, profile).get(service)
            connectionEntry(service.id, service.title, if (service == com.edde746.plezy.monitoring.MonitorService.TAUTULLI) "stats" else "download", connection?.url, connection != null, credentialsName(service.credentials))
        }
        return ok(obj("connections" to JsonArray(entries)))
    }

    private suspend fun setConnection(body: JsonObject?): ControlResponse {
        val profile = app.profiles.active.value?.id ?: return ControlResponse.error(409, "No active profile")
        val service = body?.string("service") ?: return ControlResponse.error(400, "service is required")
        val monitor = com.edde746.plezy.monitoring.MonitorService.entries.firstOrNull { it.id == service }
        if (service !in listOf("sonarr", "radarr", "seerr") && monitor == null) return ControlResponse.error(400, "Unknown service")
        val url = body.string("url") ?: return ControlResponse.error(400, "url is required")
        if (service == "seerr") {
            val key = body.string("apiKey") ?: return ControlResponse.error(400, "apiKey is required")
            val connection = try { com.edde746.plezy.arr.ArrConnection(url, key) }
            catch (_: IllegalArgumentException) { return ControlResponse.error(400, "Invalid URL or API key") }
            val session = try { app.seerr.auth.signInWithApiKey(connection.url, connection.apiKey) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { return ControlResponse.error(400, "Could not authenticate Seerr connection") }
            if (app.profiles.active.value?.id != profile) return ControlResponse.error(409, "Active profile changed")
            app.seerr.adoptSession(session)
            return ok(connectionEntry("seerr", "Seerr", "seerr", connection.url, true, "api_key"))
        }
        if (monitor != null) {
            val connection = try {
                com.edde746.plezy.monitoring.ServiceConnection(url, body.string("apiKey").orEmpty(), body.string("username").orEmpty(), body.string("password").orEmpty()).validate(monitor)
            } catch (_: IllegalArgumentException) { return ControlResponse.error(400, "Invalid service connection") }
            com.edde746.plezy.monitoring.ServiceConnections(app.graph.secrets, profile).put(monitor, connection)
            return ok(connectionEntry(monitor.id, monitor.title, if (monitor == com.edde746.plezy.monitoring.MonitorService.TAUTULLI) "stats" else "download", connection.url, true, credentialsName(monitor.credentials)))
        } else {
            val key = body.string("apiKey") ?: return ControlResponse.error(400, "apiKey is required")
            val connection = try { com.edde746.plezy.arr.ArrConnection(url, key) }
            catch (_: IllegalArgumentException) { return ControlResponse.error(400, "Invalid URL or API key") }
            val kind = com.edde746.plezy.arr.ArrService.entries.first { it.id == service }
            com.edde746.plezy.arr.ArrConnections(app.graph.secrets, profile).put(kind, connection)
            return ok(connectionEntry(kind.id, kind.title, "arr", connection.url, true, "api_key"))
        }
    }

    private suspend fun removeConnection(body: JsonObject?): ControlResponse {
        val profile = app.profiles.active.value?.id ?: return ControlResponse.error(409, "No active profile")
        val service = body?.string("service") ?: return ControlResponse.error(400, "service is required")
        com.edde746.plezy.arr.ArrService.entries.firstOrNull { it.id == service }?.let {
            com.edde746.plezy.arr.ArrConnections(app.graph.secrets, profile).delete(it)
            return ok(connectionEntry(it.id, it.title, "arr", null, false, "api_key"))
        }
        com.edde746.plezy.monitoring.MonitorService.entries.firstOrNull { it.id == service }?.let {
            com.edde746.plezy.monitoring.ServiceConnections(app.graph.secrets, profile).delete(it)
            return ok(connectionEntry(it.id, it.title, if (it == com.edde746.plezy.monitoring.MonitorService.TAUTULLI) "stats" else "download", null, false, credentialsName(it.credentials)))
        }
        if (service == "seerr") {
            app.seerr.disconnect()
            return ok(connectionEntry("seerr", "Seerr", "seerr", null, false, "api_key"))
        }
        return ControlResponse.error(400, "Unknown service")
    }

    private suspend fun testConnection(body: JsonObject?): ControlResponse {
        val profile = app.profiles.active.value?.id ?: return ControlResponse.error(409, "No active profile")
        val service = body?.string("service") ?: return ControlResponse.error(400, "service is required")
        val result = try {
            when {
                service == "seerr" -> app.seerr.client.value?.let { it.getArrSettings(sonarr = true); true } ?: false
                else -> com.edde746.plezy.arr.ArrService.entries.firstOrNull { it.id == service }?.let { kind ->
                    com.edde746.plezy.arr.ArrConnections(app.graph.secrets, profile).get(kind)?.let { com.edde746.plezy.arr.ArrClient(app.graph.http, it, kind).queue(); true } ?: false
                } ?: com.edde746.plezy.monitoring.MonitorService.entries.firstOrNull { it.id == service }?.let { monitor ->
                    val connection = com.edde746.plezy.monitoring.ServiceConnections(app.graph.secrets, profile).get(monitor) ?: return@let false
                    if (monitor == com.edde746.plezy.monitoring.MonitorService.TAUTULLI) com.edde746.plezy.monitoring.TautulliClient(app.graph.http, connection).use { it.activity() }
                    else com.edde746.plezy.monitoring.DownloadClient(app.graph.http, connection, monitor).use { it.queue() }
                    true
                } ?: return ControlResponse.error(400, "Unknown service")
            }
        } catch (_: Exception) { false }
        return ok(obj("service" to service, "ok" to result, "error" to if (result) null else "Connection test failed"))
    }

    private suspend fun importFromSeerr(): ControlResponse {
        val profile = app.profiles.active.value?.id ?: return ControlResponse.error(409, "No active profile")
        val client = app.seerr.client.value ?: return ControlResponse.error(409, "Seerr is not connected")
        val imported = buildMap {
            client.getArrSettings(sonarr = true).firstOrNull()?.let { (url, key) -> put(com.edde746.plezy.arr.ArrService.SONARR, com.edde746.plezy.arr.ArrConnection(url, key)) }
            client.getArrSettings(sonarr = false).firstOrNull()?.let { (url, key) -> put(com.edde746.plezy.arr.ArrService.RADARR, com.edde746.plezy.arr.ArrConnection(url, key)) }
        }
        val connections = com.edde746.plezy.arr.ArrConnections(app.graph.secrets, profile)
        imported.forEach { (service, connection) -> connections.put(service, connection) }
        return connections()
    }

    private fun credentialsName(credentials: com.edde746.plezy.monitoring.ServiceCredentials) = when (credentials) {
        com.edde746.plezy.monitoring.ServiceCredentials.API_KEY -> "api_key"
        com.edde746.plezy.monitoring.ServiceCredentials.USER_PASSWORD -> "user_password"
        com.edde746.plezy.monitoring.ServiceCredentials.PASSWORD_ONLY -> "password_only"
    }

    private fun connectionEntry(service: String, title: String, kind: String, url: String?, configured: Boolean, credentials: String) =
        obj("service" to service, "title" to title, "kind" to kind, "url" to url, "configured" to configured, "credentials" to credentials)

    }
