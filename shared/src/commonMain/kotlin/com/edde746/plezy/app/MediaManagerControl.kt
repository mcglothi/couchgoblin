package com.edde746.plezy.app

import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.servers.LockGate
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.datetime.daysUntil

/**
 * Fork: Media Manager: the calendar, the Arr queues and the download clients' queues; pause/resume/remove.
 * Owner: job B.
 */
internal class MediaManagerControl(private val control: AppControl) {
    private val app get() = control.app
    private val json get() = control.json

    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("POST", "/calendar", "Calendar events for an ISO date range", body = "{from, to, services?, kinds?, missingOnly?}", gate = ControlGate.Feature(LockGate.CALENDAR)) { calendar(it) },
        ControlRoute("GET", "/arr/queue", "Current Sonarr and Radarr queues", gate = ControlGate.Feature(LockGate.MEDIA_MANAGER)) { queue() },
        ControlRoute("POST", "/arr/queue/remove", "Removes an Arr queue item", body = "{service, id, deleteData, blocklist?}", gate = ControlGate.All(listOf(ControlGate.Feature(LockGate.MEDIA_MANAGER), ControlGate.Feature(LockGate.DELETE_MEDIA)))) { removeQueue(it) },
        ControlRoute("GET", "/downloads/clients", "Download-client queues and Tautulli activity", gate = ControlGate.Feature(LockGate.MEDIA_MANAGER)) { downloads() },
        ControlRoute("POST", "/downloads/pause", "Pauses or resumes a client or one item", body = "{service, id?, paused}", gate = ControlGate.Feature(LockGate.MEDIA_MANAGER)) { pause(it) },
        ControlRoute("POST", "/downloads/remove", "Removes a download item", body = "{service, id, deleteData}", gate = ControlGate.All(listOf(ControlGate.Feature(LockGate.MEDIA_MANAGER), ControlGate.Feature(LockGate.DELETE_MEDIA)))) { removeDownload(it) },
    )

    private suspend fun calendar(body: JsonObject?): ControlResponse {
        val from = body?.string("from")?.let { runCatching { kotlinx.datetime.LocalDate.parse(it) }.getOrNull() } ?: return ControlResponse.error(400, "from must be yyyy-mm-dd")
        val to = body.string("to")?.let { runCatching { kotlinx.datetime.LocalDate.parse(it) }.getOrNull() } ?: return ControlResponse.error(400, "to must be yyyy-mm-dd")
        if (from >= to || from.daysUntil(to) > 62) return ControlResponse.error(400, "date range must be 1 to 62 days")
        val services = body.strings("services")?.mapNotNull { id -> com.edde746.plezy.arr.ArrService.entries.firstOrNull { it.id == id } } ?: com.edde746.plezy.arr.ArrService.entries.toList()
        val kinds = body.strings("kinds")?.mapNotNull { raw -> com.edde746.plezy.arr.CalendarEventKind.entries.firstOrNull { it.name == raw.uppercase() } }?.toSet()
        val missing = body.bool("missingOnly") == true
        val profile = app.profiles.active.value?.id ?: return ControlResponse.error(409, "No active profile")
        val connections = com.edde746.plezy.arr.ArrConnections(app.graph.secrets, profile)
        val events = services.flatMap { service ->
            val connection = try { connections.get(service) } catch (_: Exception) { null }
            if (connection == null) emptyList() else try { com.edde746.plezy.arr.ArrClient(app.graph.http, connection, service).calendar(from, to) } catch (_: Exception) { emptyList() }
        }.filter { (kinds == null || it.kind in kinds) && (!missing || !it.hasFile) }
        return ok(obj("truncated" to (events.size > MAX_LIST_ITEMS), "events" to events.sortedWith(compareBy<com.edde746.plezy.arr.CalendarEvent> { it.date }.thenBy { it.title }).take(MAX_LIST_ITEMS).map {
            obj("id" to it.id, "service" to it.service.id, "kind" to it.kind.name.lowercase(), "title" to it.title, "subtitle" to it.subtitle, "date" to it.date.toString(), "hasFile" to it.hasFile, "seriesOrMovieId" to it.seriesOrMovieId)
        }))
    }

    private suspend fun queue(): ControlResponse {
        val profile = app.profiles.active.value?.id ?: return ControlResponse.error(409, "No active profile")
        val connections = com.edde746.plezy.arr.ArrConnections(app.graph.secrets, profile)
        val queues = com.edde746.plezy.arr.ArrService.entries.map { service ->
            val connection = try { connections.get(service) } catch (_: Exception) { null }
            val items = if (connection == null) emptyList() else try { com.edde746.plezy.arr.ArrClient(app.graph.http, connection, service).queue() } catch (_: Exception) { emptyList() }
            obj("service" to service.id, "truncated" to (items.size > MAX_LIST_ITEMS), "items" to items.take(MAX_LIST_ITEMS).map { obj("id" to it.id, "title" to it.title, "progress" to it.progress, "status" to it.status, "timeLeft" to it.timeLeft) })
        }
        return ok(obj("queues" to queues))
    }

    private suspend fun removeQueue(body: JsonObject?): ControlResponse {
        val service = body?.string("service")?.let { id -> com.edde746.plezy.arr.ArrService.entries.firstOrNull { it.id == id } } ?: return ControlResponse.error(400, "Unknown service")
        val id = body.int("id") ?: return ControlResponse.error(400, "id is required")
        val deleteData = body.bool("deleteData") ?: return ControlResponse.error(400, "deleteData is required")
        val profile = app.profiles.active.value?.id ?: return ControlResponse.error(409, "No active profile")
        val connection = com.edde746.plezy.arr.ArrConnections(app.graph.secrets, profile).get(service) ?: return ControlResponse.error(404, "Service is not configured")
        return try { com.edde746.plezy.arr.ArrClient(app.graph.http, connection, service).removeQueueItem(id, deleteData, body.bool("blocklist") == true); queue() }
        catch (_: Exception) { ControlResponse.error(502, "Could not remove queue item") }
    }

    private suspend fun downloads(): ControlResponse {
        val profile = app.profiles.active.value?.id ?: return ControlResponse.error(409, "No active profile")
        val connections = com.edde746.plezy.monitoring.ServiceConnections(app.graph.secrets, profile)
        val clients = com.edde746.plezy.monitoring.MonitorService.entries.map { service -> downloadClientEntry(service, connections) }
        return ok(obj("clients" to clients))
    }

    private suspend fun pause(body: JsonObject?): ControlResponse {
        val service = body?.string("service")?.let { id -> com.edde746.plezy.monitoring.MonitorService.downloadClients.firstOrNull { it.id == id } } ?: return ControlResponse.error(400, "Unknown download client")
        val paused = body.bool("paused") ?: return ControlResponse.error(400, "paused is required")
        val profile = app.profiles.active.value?.id ?: return ControlResponse.error(409, "No active profile")
        val connections = com.edde746.plezy.monitoring.ServiceConnections(app.graph.secrets, profile)
        val connection = connections.get(service) ?: return ControlResponse.error(404, "Service is not configured")
        return try { com.edde746.plezy.monitoring.DownloadClient(app.graph.http, connection, service).use { it.setPaused(body.string("id"), paused) }; ok(obj("client" to downloadClientEntry(service, connections))) }
        catch (_: Exception) { ControlResponse.error(502, "Could not change download state") }
    }

    private suspend fun removeDownload(body: JsonObject?): ControlResponse {
        val service = body?.string("service")?.let { id -> com.edde746.plezy.monitoring.MonitorService.downloadClients.firstOrNull { it.id == id } } ?: return ControlResponse.error(400, "Unknown download client")
        val id = body.string("id") ?: return ControlResponse.error(400, "id is required")
        val deleteData = body.bool("deleteData") ?: return ControlResponse.error(400, "deleteData is required")
        val profile = app.profiles.active.value?.id ?: return ControlResponse.error(409, "No active profile")
        val connections = com.edde746.plezy.monitoring.ServiceConnections(app.graph.secrets, profile)
        val connection = connections.get(service) ?: return ControlResponse.error(404, "Service is not configured")
        return try { com.edde746.plezy.monitoring.DownloadClient(app.graph.http, connection, service).use { it.remove(id, deleteData) }; ok(obj("client" to downloadClientEntry(service, connections))) }
        catch (_: Exception) { ControlResponse.error(502, "Could not remove download") }
    }

    private suspend fun downloadClientEntry(service: com.edde746.plezy.monitoring.MonitorService, connections: com.edde746.plezy.monitoring.ServiceConnections): JsonObject {
        val connection = try { connections.get(service) } catch (_: Exception) { null } ?: return obj("service" to service.id, "connected" to false, "items" to emptyList<String>())
        if (service == com.edde746.plezy.monitoring.MonitorService.TAUTULLI) return try {
            com.edde746.plezy.monitoring.TautulliClient(app.graph.http, connection).use { client ->
                val activity = client.activity()
                obj("service" to service.id, "connected" to true, "items" to activity.sessions.take(MAX_LIST_ITEMS).map { obj("id" to it.id, "name" to it.title, "status" to it.decision) })
            }
        } catch (_: Exception) { obj("service" to service.id, "connected" to true, "error" to "Connection test failed", "items" to emptyList<String>()) }
        return try { com.edde746.plezy.monitoring.DownloadClient(app.graph.http, connection, service).use { client ->
            val queue = client.queue()
            obj("service" to service.id, "connected" to true, "paused" to queue.paused, "capabilities" to obj("itemPause" to client.capabilities.itemPause, "globalPause" to client.capabilities.globalPause, "remove" to client.capabilities.remove, "removeWithData" to client.capabilities.removeWithData), "truncated" to (queue.items.size > MAX_LIST_ITEMS), "items" to queue.items.take(MAX_LIST_ITEMS).map { obj("id" to it.id, "name" to it.name, "progress" to it.progress, "paused" to it.paused, "status" to it.status, "eta" to it.eta) })
        } } catch (_: Exception) { obj("service" to service.id, "connected" to true, "error" to "Connection test failed", "items" to emptyList<String>()) }
    }

}
