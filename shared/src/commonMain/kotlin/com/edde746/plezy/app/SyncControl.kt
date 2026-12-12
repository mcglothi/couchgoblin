package com.edde746.plezy.app

import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.presentation.settings.validateSettingsSyncConfig
import com.edde746.plezy.servers.LockGate
import com.edde746.plezy.settings.sync.MergePlan
import com.edde746.plezy.settings.sync.SyncConfig
import kotlinx.serialization.json.JsonObject
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlin.time.Clock

/** Fork: settings sync operations with short-lived, server-owned pull plans and write-only credentials. */
internal class SyncControl(private val control: AppControl) {
    private val app get() = control.app
    private val sync get() = app.settingsSync
    private val gate = ControlGate.Settings(LockGate.SETTINGS_PROFILES_AND_LOCK)
    private var prepared: PreparedPlan? = null

    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("GET", "/sync", "Settings sync configuration without its token", gate = gate) { ok(status()) },
        ControlRoute("POST", "/sync/config", "Saves settings sync repository configuration", "{provider,baseUrl?,owner,repo,branch?,pathPrefix?,token?}", gate) { config(it) },
        ControlRoute("POST", "/sync/token", "Stores a write-only settings sync token", "{token}", gate) { token(it) },
        ControlRoute("POST", "/sync/test", "Tests the saved settings sync connection", gate = gate) { test() },
        ControlRoute("POST", "/sync/preview", "Prepares a server-side settings sync pull plan", gate = gate) { preview() },
        ControlRoute("POST", "/sync/pull", "Applies a prepared pull plan", "{planId,keys?}", gate) { pull(it) },
        ControlRoute("POST", "/sync/push", "Pushes local settings changes", gate = gate) { push() },
        ControlRoute("POST", "/sync/disable", "Disables settings sync and deletes its token", gate = gate) { sync.disable(); prepared = null; ok(status()) },
    )

    private suspend fun status(): JsonObject {
        val config = runCatching { sync.config() }.getOrNull()
        return obj(
            "enabled" to sync.isEnabled(), "provider" to config?.provider, "baseUrl" to publicBaseUrl(config?.baseUrl),
            "owner" to config?.owner, "repo" to config?.repo, "branch" to config?.branch,
            "pathPrefix" to config?.pathPrefix, "hasToken" to sync.hasToken(),
        )
    }

    private suspend fun config(body: JsonObject?): ControlResponse {
        val provider = body?.string("provider")?.trim().orEmpty()
        val baseUrl = body?.string("baseUrl")?.trim().orEmpty()
        val owner = body?.string("owner")?.trim().orEmpty()
        val repo = body?.string("repo")?.trim().orEmpty()
        if (validateSettingsSyncConfig(provider, baseUrl, owner, repo) != null) return ControlResponse.error(400, "Invalid settings sync configuration")
        val config = SyncConfig(provider, baseUrl.ifBlank { null }, owner, repo, body?.string("branch")?.trim().orEmpty().ifBlank { "main" }, body?.string("pathPrefix")?.trim().orEmpty().ifBlank { "couchgoblin" })
        return try {
            body?.string("token")?.let(com.edde746.plezy.log.LogRedaction::registerToken)
            sync.configure(config, body?.string("token"))
            prepared = null
            ok(status())
        } catch (_: Exception) { ControlResponse.error(400, "Could not save settings sync configuration") }
    }

    private suspend fun token(body: JsonObject?): ControlResponse {
        val token = body?.string("token") ?: return ControlResponse.error(400, "token is required")
        com.edde746.plezy.log.LogRedaction.registerToken(token)
        return try { sync.setToken(token); ok(status()) }
        catch (_: Exception) { ControlResponse.error(400, "Could not save settings sync token") }
    }

    private suspend fun test(): ControlResponse = try {
        sync.testConnection()
        ok(obj("ok" to true))
    } catch (_: Exception) {
        ControlResponse.error(502, "Could not test settings sync connection")
    }

    private suspend fun preview(): ControlResponse = try {
        val plan = sync.preview()
        val id = CryptographyRandom.nextBytes(32).joinToString("") { byte ->
            val value = byte.toInt() and 0xff
            "0123456789abcdef"[value ushr 4].toString() + "0123456789abcdef"[value and 15]
        }
        prepared = PreparedPlan(id, Clock.System.now().toEpochMilliseconds() + PLAN_LIFETIME_MILLIS, plan)
        ok(obj(
            "planId" to id, "expiresInSeconds" to PLAN_LIFETIME_MILLIS / 1_000,
            "applies" to plan.applies.map { change -> obj("key" to change.key, "local" to change.from, "remote" to change.to) },
            "pushes" to plan.pushes.map { obj("key" to it.key) },
            "conflicts" to plan.conflicts.map { obj("key" to it.key) },
            "blocked" to plan.blocked.map { obj("key" to it.key, "reason" to it.reason) },
        ))
    } catch (_: Exception) {
        ControlResponse.error(502, "Could not prepare settings sync")
    }

    private suspend fun pull(body: JsonObject?): ControlResponse {
        val candidate = prepared
        if (candidate == null || body?.string("planId") != candidate.id || Clock.System.now().toEpochMilliseconds() > candidate.expiresAtMillis) {
            prepared = null
            return ControlResponse.error(410, "Settings sync plan expired")
        }
        val keys = if (body?.get("keys") == null || body["keys"] is kotlinx.serialization.json.JsonNull) null else {
            body.strings("keys")?.toSet() ?: return ControlResponse.error(400, "keys must be a list of setting keys")
        }
        val plan = if (keys == null) candidate.plan else candidate.plan.copy(applies = candidate.plan.applies.filter { it.key in keys })
        // Fork: a plan is used once; claim it before suspending, so a parallel pull of the same id gets 410.
        prepared = null
        return try {
            val result = sync.pull(plan)
            ok(obj("applied" to result.applied, "blocked" to result.blocked.map { obj("key" to it.key, "reason" to it.reason) }))
        } catch (_: Exception) {
            ControlResponse.error(502, "Could not apply settings sync plan")
        }
    }

    private suspend fun push(): ControlResponse = try {
        val result = sync.push()
        ok(obj("pushed" to result.pushed, "conflicts" to result.conflicts.map { obj("key" to it.key) }))
    } catch (_: Exception) {
        ControlResponse.error(502, "Could not push settings sync")
    }

    private data class PreparedPlan(val id: String, val expiresAtMillis: Long, val plan: MergePlan)
    private companion object { const val PLAN_LIFETIME_MILLIS = 10 * 60_000L }

    /** A malformed endpoint may contain URL user-info; never mirror it back through a control response. */
    private fun publicBaseUrl(value: String?): String? = value?.replace(Regex("://[^/@]*@"), "://")
}
