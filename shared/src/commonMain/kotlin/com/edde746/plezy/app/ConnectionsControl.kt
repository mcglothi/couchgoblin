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
        ControlRoute("POST", "/connections/test", "Tests a stored connection or a non-persisted draft", body = "{service, draft?: {url, apiKey?, username?, password?}}", gate = ControlGate.Settings(LockGate.SETTINGS_CONNECTIONS)) { secureConnectionOperation { testConnection(it) } },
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
        val url = body.string("url")?.trim()?.takeIf { it.isNotEmpty() } ?: return ControlResponse.error(400, "url is required")
        if (service == "seerr") {
            val previous = app.seerr.session.value
            val key = body.string("apiKey").orEmpty().ifBlank { previous?.takeIf { it.method == com.edde746.plezy.seerr.SeerrAuthMethod.API_KEY }?.secret.orEmpty() }
            if (key.isBlank()) return ControlResponse.error(400, "apiKey is required")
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
            val store = com.edde746.plezy.monitoring.ServiceConnections(app.graph.secrets, profile)
            val old = store.get(monitor)
            val connection = try {
                com.edde746.plezy.monitoring.ServiceConnection(url,
                    body.string("apiKey").orEmpty().ifBlank { old?.apiKey.orEmpty() },
                    body.string("username").orEmpty().ifBlank { old?.username.orEmpty() },
                    body.string("password").orEmpty().ifBlank { old?.password.orEmpty() }).validate(monitor)
            } catch (_: IllegalArgumentException) { return ControlResponse.error(400, "Invalid service connection") }
            store.put(monitor, connection)
            return ok(connectionEntry(monitor.id, monitor.title, if (monitor == com.edde746.plezy.monitoring.MonitorService.TAUTULLI) "stats" else "download", connection.url, true, credentialsName(monitor.credentials)))
        } else {
            val kind = com.edde746.plezy.arr.ArrService.entries.first { it.id == service }
            val key = body.string("apiKey").orEmpty().ifBlank { com.edde746.plezy.arr.ArrConnections(app.graph.secrets, profile).get(kind)?.apiKey.orEmpty() }
            if (key.isBlank()) return ControlResponse.error(400, "apiKey is required")
            val connection = try { com.edde746.plezy.arr.ArrConnection(url, key) }
            catch (_: IllegalArgumentException) { return ControlResponse.error(400, "Invalid URL or API key") }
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
        val draft = body["draft"] as? JsonObject
        val result = try {
            when {
                service == "seerr" -> {
                    if (draft == null) app.seerr.client.value?.let { it.getPublicSettings(); true } ?: false
                    else {
                        val saved = app.seerr.session.value
                        val key = draft.string("apiKey").orEmpty().ifBlank { saved?.takeIf { it.method == com.edde746.plezy.seerr.SeerrAuthMethod.API_KEY }?.secret.orEmpty() }
                        val url = draft.string("url")?.trim().orEmpty()
                        if (url.isBlank() || key.isBlank()) false else { app.seerr.auth.signInWithApiKey(url, key); true }
                    }
                }
                else -> com.edde746.plezy.arr.ArrService.entries.firstOrNull { it.id == service }?.let { kind ->
                    val saved = com.edde746.plezy.arr.ArrConnections(app.graph.secrets, profile).get(kind)
                    val connection = draftConnection(draft, saved) { url, key, _, _ -> com.edde746.plezy.arr.ArrConnection(url, key) }
                    connection?.let { com.edde746.plezy.arr.ArrClient(app.graph.http, it, kind).queue(); true } ?: false
                } ?: com.edde746.plezy.monitoring.MonitorService.entries.firstOrNull { it.id == service }?.let { monitor ->
                    val saved = com.edde746.plezy.monitoring.ServiceConnections(app.graph.secrets, profile).get(monitor)
                    val connection = draftConnection(draft, saved) { url, key, user, password -> com.edde746.plezy.monitoring.ServiceConnection(url, key, user, password).validate(monitor) } ?: return@let false
                    if (monitor == com.edde746.plezy.monitoring.MonitorService.TAUTULLI) com.edde746.plezy.monitoring.TautulliClient(app.graph.http, connection).use { it.test() }
                    else com.edde746.plezy.monitoring.DownloadClient(app.graph.http, connection, monitor).use { it.test() }
                    true
                } ?: return ControlResponse.error(400, "Unknown service")
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { return ok(obj("service" to service, "ok" to false, "error" to connectionError(e, service, draft?.string("url")))) }
        return ok(obj("service" to service, "ok" to result, "error" to if (result) null else "No stored connection or complete draft"))
    }

    private fun <T> draftConnection(draft: JsonObject?, saved: T?, make: (String, String, String, String) -> T): T? {
        if (draft == null) return saved
        val url = draft.string("url")?.trim().orEmpty()
        if (url.isBlank()) return null
        return when (saved) {
            is com.edde746.plezy.arr.ArrConnection -> make(url, draft.string("apiKey").orEmpty().ifBlank { saved.apiKey }, "", "")
            is com.edde746.plezy.monitoring.ServiceConnection -> make(url, draft.string("apiKey").orEmpty().ifBlank { saved.apiKey }, draft.string("username").orEmpty().ifBlank { saved.username }, draft.string("password").orEmpty().ifBlank { saved.password })
            else -> make(url, draft.string("apiKey").orEmpty(), draft.string("username").orEmpty(), draft.string("password").orEmpty())
        }
    }

    private fun connectionError(error: Exception, service: String, url: String?): String {
        val monitor = com.edde746.plezy.monitoring.MonitorService.entries.firstOrNull { it.id == service }
        if (monitor != null) return com.edde746.plezy.monitoring.serviceError(error, url ?: "http://service", monitor)
        val text = error.message.orEmpty()
        return when {
            text.contains("401") || text.contains("403") -> "Wrong API key or forbidden"
            text.contains("404") -> "Wrong URL path or base"
            text.contains("SSL", true) || text.contains("TLS", true) || text.contains("handshake", true) -> "Secure connection failed — try http://"
            else -> "Service is unreachable or returned an unexpected response"
        }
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
