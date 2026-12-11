package com.edde746.plezy.app

import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.servers.LOCK_IDLE_CHOICES
import com.edde746.plezy.servers.LockGate
import com.edde746.plezy.servers.RemoteUnlockResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull

/** Fork: non-interactive PIN Lock controls. PIN material and attempt counters never leave the store. */
internal class LockControl(private val control: AppControl) {
    private val app get() = control.app
    private val locks get() = app.servers.libraryLocks

    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("GET", "/lock", "PIN Lock status and protected features") { ok(status()) },
        ControlRoute("POST", "/lock/lock", "Relocks CouchGoblin now") { locks.relock(); ok(status()) },
        ControlRoute("POST", "/lock/unlock", "Unlocks with a PIN without opening a TV prompt", "{pin}") { unlock(it) },
        ControlRoute("POST", "/lock/gates", "Changes lock feature gates", "{gates:{NAME:boolean}}", ControlGate.Unlocked) { gates(it) },
        ControlRoute("POST", "/lock/libraries", "Changes libraries requiring the PIN", "{libraries:{key:boolean}}", ControlGate.Unlocked) { libraries(it) },
        ControlRoute("POST", "/lock/idle", "Sets the automatic relock timeout", "{minutes}", ControlGate.Unlocked) { idle(it) },
    )

    private suspend fun status(): JsonObject {
        val state = control.lockState()
        val owner = state.config.ownerProfileId?.let { id -> app.servers.profiles.profiles.value.firstOrNull { it.id == id } }
        val fields = linkedMapOf<String, Any?>(
            "setUp" to state.config.isSetUp,
            "locked" to state.isLocked,
            "unlocked" to state.unlocked,
            "owner" to owner?.let { obj("profileId" to it.id, "name" to it.displayName) },
            "activeIsOwner" to (state.activeProfileId != null && state.activeProfileId == state.config.ownerProfileId),
            "idleMinutes" to state.config.idleMinutes,
            "idleChoices" to LOCK_IDLE_CHOICES,
            "gates" to LockGate.entries.map { gate ->
                obj("name" to gate.name, "on" to state.config.gateOn(gate), "alwaysOn" to gate.alwaysOn, "defaultOn" to gate.defaultOn, "section" to gate.section)
            },
            "lockoutSeconds" to locks.lockoutSeconds(),
        )
        if (state.unlocked || !state.config.isSetUp) fields["protectedLibraries"] = state.config.lockedKeys.sorted().map { obj("key" to it) }
        return obj(*fields.map { it.key to it.value }.toTypedArray())
    }

    private suspend fun unlock(body: JsonObject?): ControlResponse {
        val pin = body?.string("pin") ?: return ControlResponse.error(400, "pin is required")
        return when (val result = locks.unlockWithPin(pin)) {
            RemoteUnlockResult.Unlocked -> ok(status())
            is RemoteUnlockResult.Incorrect -> ControlResponse(403, obj("error" to "Incorrect PIN", "attemptsLeft" to result.attemptsLeft).toString())
            is RemoteUnlockResult.LockedOut -> ControlResponse(429, obj("error" to "Too many incorrect PIN attempts", "retryAfterSeconds" to result.retryAfterSeconds).toString())
            RemoteUnlockResult.NotOwner -> ControlResponse(409, obj("error" to "not_owner").toString())
            RemoteUnlockResult.NotSetUp -> ControlResponse(409, obj("error" to "not_set_up").toString())
            RemoteUnlockResult.NotEligible -> ControlResponse(409, obj("error" to "not_eligible").toString())
        }
    }

    private suspend fun gates(body: JsonObject?): ControlResponse {
        val changes = body?.get("gates") as? JsonObject ?: return ControlResponse.error(400, "gates is required")
        val parsed = linkedMapOf<LockGate, Boolean>()
        for ((name, value) in changes) {
            val gate = LockGate.entries.firstOrNull { it.name == name } ?: return ControlResponse.error(400, "Unknown gate")
            if (gate.alwaysOn) return ControlResponse.error(400, "This gate is always on")
            val on = (value as? kotlinx.serialization.json.JsonPrimitive)?.booleanOrNull ?: return ControlResponse.error(400, "Gate values must be boolean")
            parsed[gate] = on
        }
        if (parsed.any { !locks.setGate(it.key, it.value) }) return ControlResponse.error(403, "Locked: unlock CouchGoblin first")
        return ok(status())
    }

    private suspend fun libraries(body: JsonObject?): ControlResponse {
        val changes = body?.get("libraries") as? JsonObject ?: return ControlResponse.error(400, "libraries is required")
        val parsed = changes.mapValues { (_, value) ->
            (value as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
                ?: return ControlResponse.error(400, "Library values must be boolean")
        }
        // The route's Unlocked gate already holds; false here means "already so".
        for ((key, locked) in parsed) locks.setLocked(key, locked)
        return ok(status())
    }

    private suspend fun idle(body: JsonObject?): ControlResponse {
        val minutes = body?.int("minutes") ?: return ControlResponse.error(400, "minutes is required")
        if (minutes !in LOCK_IDLE_CHOICES) return ControlResponse.error(400, "Unsupported idle timeout")
        if (!locks.setIdleMinutes(minutes)) return ControlResponse.error(403, "Locked: unlock CouchGoblin first")
        return ok(status())
    }
}
