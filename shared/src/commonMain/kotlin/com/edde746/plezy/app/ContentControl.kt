package com.edde746.plezy.app

import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.servers.LockGate
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * Fork: content: profiles, libraries, on deck, item details, watched state. Locked-out libraries stay out of sight.
 * Owner: job B.
 */
internal class ContentControl(private val control: AppControl) {
    private val app get() = control.app
    private val json get() = control.json

    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("GET", "/profiles", "Profiles and their protection state") { profiles() },
        ControlRoute("POST", "/profiles/switch", "Switches profile without opening a PIN prompt", body = "{id, pin?}") { switchProfile(it) },
        ControlRoute("GET", "/libraries", "Visible libraries in saved order") { libraries() },
        ControlRoute("POST", "/libraries", "Updates hidden libraries or saved order", body = "{hidden?, order?}", gate = ControlGate.Settings(null)) { updateLibraries(it) },
        ControlRoute("GET", "/on-deck", "Continue Watching items") { onDeck() },
        ControlRoute("POST", "/item", "Fetches an item by global key", body = "{key}") { item(it, false) },
        ControlRoute("POST", "/item/watched", "Marks an item watched or unwatched", body = "{key, watched}") { item(it, true) },
    )

    private fun profiles(): ControlResponse = ok(obj("profiles" to app.profiles.profiles.value.map { profile ->
        obj("id" to profile.id, "name" to profile.displayName, "active" to (app.profiles.active.value?.id == profile.id), "protected" to profile.isPinProtected)
    }))

    /** Fork: one remote profile-PIN check at a time, so parallel guesses can't race past the persisted lockout. */
    private val pinChecks = kotlinx.coroutines.sync.Mutex()

    private suspend fun switchProfile(body: JsonObject?): ControlResponse = pinChecks.withLock { switchProfileNow(body) }

    private suspend fun switchProfileNow(body: JsonObject?): ControlResponse {
        val id = body?.string("id") ?: return ControlResponse.error(400, "id is required")
        val target = app.profiles.profiles.value.firstOrNull { it.id == id } ?: return ControlResponse.error(404, "Profile not found")
        if (!target.isPinProtected) {
            return when (app.profiles.switchProfile(target) { _, _ -> null }) {
                com.edde746.plezy.profiles.ProfileSwitchResult.SWITCHED -> profiles()
                else -> ControlResponse.error(409, "Could not switch profile")
            }
        }
        val pin = body.string("pin") ?: return ControlResponse.error(400, "pin is required")
        val key = "remote_control.profile_pin_attempts.$id"
        val guard = profileGuard(key)
        val now = app.graph.clock.now().toEpochMilliseconds()
        val remaining = guard.remainingMillis(now)
        if (remaining > 0) return ControlResponse(429, obj("error" to "Too many incorrect PIN attempts", "retryAfterSeconds" to ((remaining + 999) / 1000)).toString())
        // Local profile verification is deliberately done here before calling the regular switch path: the supplied
        // lambda can never prompt a TV dialog. Plex Home pins are checked by Plex through that same one-shot lambda.
        if (target is com.edde746.plezy.profiles.LocalProfile && !com.edde746.plezy.profiles.verifyProfilePin(target, pin)) {
            saveProfileGuard(key, guard.recordFailure(now))
            return ControlResponse(403, obj("error" to "Incorrect PIN").toString())
        }
        var supplied = false
        val result = app.profiles.switchProfile(target) { _, _ -> if (supplied) null else pin.also { supplied = true } }
        return if (result == com.edde746.plezy.profiles.ProfileSwitchResult.SWITCHED) {
            saveProfileGuard(key, guard.reset())
            profiles()
        } else {
            saveProfileGuard(key, guard.recordFailure(now))
            ControlResponse(403, obj("error" to "Incorrect PIN").toString())
        }
    }

    private suspend fun profileGuard(key: String): com.edde746.plezy.servers.PinAttemptGuard {
        val attempts = try {
            app.graph.secrets.get(key)?.decodeToString()?.let { raw -> control.json.parseToJsonElement(raw).jsonObject }.let { value ->
                com.edde746.plezy.servers.PinAttempts(value?.int("failures") ?: 0, value?.get("lockedUntilMillis")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.longOrNull } ?: 0)
            }
        } catch (_: Exception) { com.edde746.plezy.servers.PinAttempts() }
        return com.edde746.plezy.servers.PinAttemptGuard(attempts)
    }

    private suspend fun saveProfileGuard(key: String, attempts: com.edde746.plezy.servers.PinAttempts) {
        app.graph.secrets.put(key, obj("failures" to attempts.failures, "lockedUntilMillis" to attempts.lockedUntilMillis).toString().encodeToByteArray())
    }

    private suspend fun libraries(): ControlResponse {
        app.servers.hiddenLibraries.ensureInitialized()
        val locked = control.lockState().lockedOutKeys
        val hidden = app.servers.hiddenLibraries.chosenKeys
        return ok(obj("libraries" to app.servers.libraries.state.value.libraries.filterNot { it.globalKey in locked }.map { library ->
            obj("key" to library.globalKey, "title" to library.title, "server" to library.serverName, "type" to library.kind.name.lowercase(), "hidden" to (library.globalKey in hidden), "requiresPin" to (library.globalKey in control.lockState().config.lockedKeys))
        }))
    }

    private suspend fun updateLibraries(body: JsonObject?): ControlResponse {
        app.servers.hiddenLibraries.ensureInitialized()
        // Fork: validate the whole body before the first write, so a bad field changes nothing.
        val hidden = body?.get("hidden")?.let { element ->
            val values = element as? JsonObject ?: return ControlResponse.error(400, "hidden must be an object")
            values.mapValues { (_, value) ->
                (value as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
                    ?: return ControlResponse.error(400, "hidden values must be booleans")
            }
        }
        val libraries = app.servers.libraries.state.value.libraries
        val order = body?.get("order")?.let { element ->
            val order = (element as? JsonArray)?.let { body.strings("order") } ?: return ControlResponse.error(400, "order must be a list of library keys")
            val known = libraries.map { it.globalKey }
            if (order.any { it !in known } || order.distinct().size != order.size) return ControlResponse.error(400, "Invalid library order")
            order
        }
        hidden?.forEach { (key, hide) -> app.servers.hiddenLibraries.setLibraryHidden(key, hide) }
        order?.let { keys ->
            app.servers.libraries.updateLibraryOrder(keys.mapNotNull { key -> libraries.firstOrNull { it.globalKey == key } } + libraries.filterNot { it.globalKey in keys })
        }
        return libraries()
    }

    private suspend fun onDeck(): ControlResponse {
        val locked = control.lockState().lockedOutKeys
        val items = app.continueWatching.value?.items.orEmpty().filterNot { com.edde746.plezy.presentation.navigation.excludedFromPlay(it.libraryGlobalKey, emptySet(), locked) }
        return ok(obj("items" to items.take(MAX_LIST_ITEMS).map(::itemJson), "truncated" to (items.size > MAX_LIST_ITEMS)))
    }

    private suspend fun item(body: JsonObject?, write: Boolean): ControlResponse {
        val key = body?.string("key") ?: return ControlResponse.error(400, "key is required")
        val (server, id) = com.edde746.plezy.model.parseGlobalKey(key) ?: return ControlResponse.error(404, "Item not found")
        val found = app.servers.manager.client(server)?.fetchItem(id) ?: return ControlResponse.error(404, "Item not found")
        if (com.edde746.plezy.presentation.navigation.excludedFromPlay(found.libraryGlobalKey, emptySet(), control.lockState().lockedOutKeys)) return ControlResponse.error(404, "Item not found")
        if (write) {
            val watched = body.bool("watched") ?: return ControlResponse.error(400, "watched is required")
            app.servers.watchActions.setWatched(found, watched)
            return ok(obj("key" to found.globalKey, "watched" to watched))
        }
        return ok(obj("item" to itemJson(found)))
    }

    private fun itemJson(item: com.edde746.plezy.model.MediaItem) = obj("key" to item.globalKey, "title" to item.title, "kind" to item.kind.name.lowercase(), "year" to item.year, "summary" to item.summary, "library" to item.libraryGlobalKey, "watched" to ((item.viewCount ?: 0) > 0))

}
