package com.edde746.plezy.app

import kotlinx.coroutines.IO
import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.log.Log
import com.edde746.plezy.log.LogBuffer
import com.edde746.plezy.log.LogRedaction
import com.edde746.plezy.log.PersistentLog
import com.edde746.plezy.log.ThreadCensus
import com.edde746.plezy.log.ThreadDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * Fork: diagnostics: app version, server health, live thread census, recent redacted logs, and crash/exit history.
 */
internal class DiagnosticsControl(private val control: AppControl) {
    private val app get() = control.app

    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("GET", "/diagnostics", "App, thread census, and server-health diagnostics") { diagnostics() },
        ControlRoute(
            "POST",
            "/logs",
            "Recent redacted application logs",
            body = "{lines?, level?, query?, source?}",
            gate = ControlGate.Settings(null),
        ) { logs(it) },
        ControlRoute(
            "GET",
            "/crashes",
            "Recent process exits and uncaught crash records",
            gate = ControlGate.Settings(null),
        ) { crashes() },
    )

    private suspend fun diagnostics(): ControlResponse {
        val platform = app.controlPlatform
        val health = app.servers.manager.healthReport()
        val census = withContext(Dispatchers.IO) { ThreadDiagnostics.capture(limit = DIAGNOSTICS_THREAD_GROUPS) }
        return ok(
            obj(
                "appVersion" to app.graph.appVersion,
                "platform" to platform.device.platform,
                "device" to platform.device.deviceModel,
                "threads" to censusJson(census),
                "servers" to health.map { server ->
                    obj(
                        "name" to server.name,
                        "kind" to server.kind.name.lowercase(),
                        "reachable" to (server.status == com.edde746.plezy.backend.HealthStatus.ONLINE),
                        "latencyMs" to server.best,
                        "error" to if (server.status == com.edde746.plezy.backend.HealthStatus.ONLINE) null else server.status.name.lowercase(),
                    )
                },
            ),
        )
    }

    private fun redact(text: String) = LogRedaction.run { redactShapes(redactLiterals(text)) }

    private fun censusJson(census: ThreadCensus): JsonObject = obj(
        "total" to census.total,
        "groups" to census.groups.map { g -> obj("name" to redact(g.name), "count" to g.count) },
    )

    private suspend fun logs(body: JsonObject?): ControlResponse {
        val limit = (body?.int("lines") ?: DEFAULT_LOG_LINES).coerceIn(1, MAX_LOG_LINES)
        val source = (body?.string("source")?.trim()?.lowercase()?.ifEmpty { null }) ?: SOURCE_LIVE
        if (source != SOURCE_LIVE && source != SOURCE_PERSISTED) {
            return ControlResponse.error(400, "source must be 'live' or 'persisted'")
        }
        val minLevel = when (val raw = body?.string("level")?.trim()?.uppercase()?.ifEmpty { null }) {
            null, "ALL" -> null
            "DEBUG" -> Log.Level.DEBUG
            "INFO" -> Log.Level.INFO
            "WARN", "WARNING" -> Log.Level.WARN
            "ERROR" -> Log.Level.ERROR
            else -> return ControlResponse.error(400, "Unknown level: $raw")
        }
        val query = body?.string("query")?.trim()?.ifEmpty { null }

        val entries = when (source) {
            SOURCE_LIVE -> LogBuffer.snapshot()
            SOURCE_PERSISTED -> withContext(Dispatchers.IO) { PersistentLog.store?.readEntries().orEmpty() }
            else -> emptyList()
        }

        val matched = ArrayList<JsonObject>()
        for (entry in entries) {
            if (minLevel != null && entry.level < minLevel) continue
            // Redacted when written; again here against values registered since, and BEFORE query matching so a query
            // can never probe for secrets.
            val safeMessage = redact(entry.message)
            val safeError = entry.error?.let(::redact)
            if (query != null) {
                val hit = entry.tag.contains(query, ignoreCase = true) ||
                    safeMessage.contains(query, ignoreCase = true) ||
                    (safeError != null && safeError.contains(query, ignoreCase = true))
                if (!hit) continue
            }
            matched.add(
                obj(
                    "epochMillis" to entry.epochMillis,
                    "level" to entry.level.name,
                    "tag" to entry.tag,
                    "message" to safeMessage,
                    "error" to safeError,
                ),
            )
        }
        val total = matched.size
        val lines = if (total > limit) matched.subList(total - limit, total) else matched
        return ok(
            obj(
                "source" to source,
                "total" to total,
                "truncated" to (total > lines.size),
                "lines" to lines,
            ),
        )
    }

    private suspend fun crashes(): ControlResponse {
        val platform = app.controlPlatform
        val (exits, records) = withContext(Dispatchers.IO) {
            platform.recentExits() to PersistentLog.store?.readCrashRecords(limit = MAX_CRASH_RECORDS).orEmpty()
        }
        return ok(
            obj(
                "exits" to exits.map { exit ->
                    obj(
                        "reason" to exit.reason,
                        "status" to exit.status,
                        "importance" to exit.importance,
                        "timestamp" to exit.timestamp,
                        "description" to exit.description?.let(::redact),
                        "pssKb" to exit.pssKb,
                        "rssKb" to exit.rssKb,
                    )
                },
                "crashes" to records.map { crash ->
                    obj(
                        "timestamp" to crash.timestamp,
                        "thread" to redact(crash.thread),
                        "message" to redact(crash.message),
                        "stackTrace" to redact(crash.stackTrace),
                        "threadCensus" to crash.threadCensus?.let(::censusJson),
                    )
                },
            ),
        )
    }

    private companion object {
        const val DIAGNOSTICS_THREAD_GROUPS = 15
        const val DEFAULT_LOG_LINES = 200
        const val MAX_LOG_LINES = 500
        const val MAX_CRASH_RECORDS = 10
        const val SOURCE_LIVE = "live"
        const val SOURCE_PERSISTED = "persisted"
    }
}
