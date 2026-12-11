package com.edde746.plezy.app

import com.edde746.plezy.control.ControlResponse
import kotlinx.serialization.json.JsonObject

/** Web-manager credential actions. ControlServer requires a live web session before either route reaches here. */
internal class WebUiSecurityControl(private val control: AppControl) {
    private val app get() = control.app

    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("POST", "/web-ui/password", "Sets the web UI password; currentPassword is required when one exists", "{password,currentPassword?}") { setPassword(it) },
        ControlRoute("POST", "/web-ui/sessions/revoke", "Signs every web browser out") { revokeSessions() },
    )

    private suspend fun setPassword(body: JsonObject?): ControlResponse {
        val password = body?.string("password")?.takeIf { it.isNotBlank() } ?: return ControlResponse.error(400, "password is required")
        if (!app.changeWebUiPassword(password, body.string("currentPassword"))) return ControlResponse.error(403, "Current password is incorrect")
        return ok(obj("ok" to true))
    }

    private suspend fun revokeSessions(): ControlResponse {
        app.revokeWebUiSessions()
        return ok(obj("ok" to true))
    }
}
