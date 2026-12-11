package com.edde746.plezy.app

import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.servers.LockGate
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Fork: diagnostics: app version, server health, recent redacted logs.
 * Owner: job B.
 */
internal class DiagnosticsControl(private val control: AppControl) {
    private val app get() = control.app
    private val json get() = control.json

    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("GET", "/diagnostics", "App and server-health diagnostics") { diagnostics() },
        ControlRoute("POST", "/logs", "Recent redacted application logs", body = "{lines?}", gate = ControlGate.Settings(null)) { logs(it) },
    )

    private suspend fun diagnostics(): ControlResponse {
        val platform = app.controlPlatform
        val health = app.servers.manager.healthReport()
        return ok(obj(
            "appVersion" to app.graph.appVersion,
            "platform" to platform.device.platform,
            "device" to platform.device.deviceModel,
            "servers" to health.map { server ->
                obj("name" to server.name, "kind" to server.kind.name.lowercase(), "reachable" to (server.status == com.edde746.plezy.backend.HealthStatus.ONLINE), "latencyMs" to server.best, "error" to if (server.status == com.edde746.plezy.backend.HealthStatus.ONLINE) null else server.status.name.lowercase())
            },
        ))
    }

    private fun redact(text: String) = com.edde746.plezy.log.LogRedaction.run { redactShapes(redactLiterals(text)) }

    private fun logs(body: JsonObject?): ControlResponse {
        val limit = (body?.int("lines") ?: 200).coerceIn(1, 500)
        val lines = com.edde746.plezy.log.LogBuffer.snapshot().takeLast(limit).map { entry ->
            // Redacted when written; again here, against values registered since (a token set after the line was logged).
            obj("epochMillis" to entry.epochMillis, "level" to entry.level.name, "tag" to entry.tag, "message" to redact(entry.message), "error" to entry.error?.let(::redact))
        }
        return ok(obj("lines" to lines))
    }

}
