package com.edde746.plezy.app

import com.edde746.plezy.control.ControlRequest
import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.input.PlayerCommand
import com.edde746.plezy.links.DeepLink
import com.edde746.plezy.links.PlayTarget
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.navigation.TopLevelDestination
import com.edde746.plezy.presentation.navigation.routeName
import com.edde746.plezy.settings.AppSetting
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.servers.LibraryLockState
import com.edde746.plezy.servers.LockGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Fork: the remote-control API's endpoints over [app]. Every handler runs on the main thread (the navigator, the
 * stores and the player are main-thread only). Never answers with a token, cookie or session field.
 *
 * - `GET /status`: the screen, the back stack, the active profile and what plays.
 * - `POST /play {"query"}`: plays a title by name, as a voice request does (ranking and the Seerr fallback included).
 * - `POST /search {"query"}`: the libraries' matches.
 * - `POST /player {"command", "seconds"?, "percent"?}`: pause, play, toggle, stop, next, previous, seek_to, seek_by,
 *   volume.
 * - `POST /navigate {"to"}`: home, libraries, live_tv, downloads, explore, search, settings, requests, back.
 * - `GET /connections`: service, URL and configured flag only; never credentials.
 * - `POST /connections {"service", "url", "apiKey"}`: configures Sonarr, Radarr or Seerr for the active profile.
 * - `GET /settings`: every setting a settings file carries, with its value and default.
 * - `POST /settings {"key", "value"}`: sets one of those.
 * - `GET /backup`: a settings-only backup snapshot; never secrets.
 */
internal class AppControl(private val app: AppSession) {
    private val json = Json { encodeDefaults = true }

    suspend fun handle(request: ControlRequest): ControlResponse = withContext(Dispatchers.Main.immediate) {
        val body = request.body?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
        if (request.body != null && body == null) return@withContext ControlResponse.error(400, "Body must be a JSON object")
        when (request.method to request.path.trimEnd('/')) {
            "GET" to "/status" -> ok(status())
            "POST" to "/play" -> play(body)
            "POST" to "/search" -> search(body)
            "POST" to "/player" -> player(body)
            "POST" to "/navigate" -> navigate(body)
            "GET" to "/connections" -> ifLocked(request) { secureConnectionOperation { connections() } }
            "POST" to "/connections" -> ifLocked(request) { secureConnectionOperation { setConnection(body) } }
            "GET" to "/settings" -> ifLocked(request) { ok(settings()) }
            "POST" to "/settings" -> ifLocked(request, body?.string("key")) { setSetting(body) }
            "GET" to "/backup" -> ifLocked(request) { backup() }
            else -> ControlResponse.error(404, "No endpoint ${request.method} ${request.path}")
        }
    }

    /** The remote must never trigger a TV PIN prompt; it only observes the lock's current state. */
    private suspend fun ifLocked(request: ControlRequest, settingKey: String? = null, block: suspend () -> ControlResponse): ControlResponse {
        app.servers.libraryLocks.ensureInitialized()
        val state = app.servers.libraryLocks.snapshot()
        return if (controlEndpointBlocked(request.method, request.path, state, settingKey)) {
            ControlResponse.error(403, "Locked: unlock CouchGoblin to change ${if (request.path.trimEnd('/') == "/connections") "connections" else "settings"}")
        } else {
            block()
        }
    }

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
            obj("service" to service.id, "url" to connection?.url, "configured" to (connection != null))
        } + app.seerr.session.value.let { session ->
            obj("service" to "seerr", "url" to session?.baseUrl, "configured" to (session != null))
        }
        return ok(obj("connections" to JsonArray(entries)))
    }

    private suspend fun setConnection(body: JsonObject?): ControlResponse {
        val profile = app.profiles.active.value?.id ?: return ControlResponse.error(409, "No active profile")
        val service = body?.string("service") ?: return ControlResponse.error(400, "service is required")
        if (service !in listOf("sonarr", "radarr", "seerr")) return ControlResponse.error(400, "Unknown service")
        val url = body.string("url") ?: return ControlResponse.error(400, "url is required")
        val key = body.string("apiKey") ?: return ControlResponse.error(400, "apiKey is required")
        val connection = try { com.edde746.plezy.arr.ArrConnection(url, key) }
        catch (_: IllegalArgumentException) { return ControlResponse.error(400, "Invalid URL or API key") }
        if (service == "seerr") {
            val session = try { app.seerr.auth.signInWithApiKey(connection.url, connection.apiKey) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { return ControlResponse.error(400, "Could not authenticate Seerr connection") }
            if (app.profiles.active.value?.id != profile) return ControlResponse.error(409, "Active profile changed")
            app.seerr.adoptSession(session)
        } else {
            val kind = com.edde746.plezy.arr.ArrService.entries.first { it.id == service }
            com.edde746.plezy.arr.ArrConnections(app.graph.secrets, profile).put(kind, connection)
        }
        return ok(obj("service" to service, "url" to connection.url, "configured" to true))
    }

    /** The device's name as Settings gives it; null while unset. */
    private var deviceName: String? = null

    private suspend fun status(): JsonObject {
        deviceName = app.graph.data.deviceSettings.observe(AppSettings.remoteControlName).first().ifBlank { null }
        return statusNow()
    }

    private fun statusNow(): JsonObject {
        val navigator = app.navigator
        val active = app.playbacks.active.value
        val playing = active?.let {
            val ui = it.store.state.value
            val engine = it.session.engineState.value
            obj(
                "title" to ui.title,
                "subtitle" to ui.subtitle,
                "paused" to ui.paused,
                "positionSeconds" to engine.positionSeconds.toInt(),
                "durationSeconds" to engine.durationSeconds.toInt(),
            )
        }
        return obj(
            "device" to deviceName,
            "screen" to routeName(navigator.current),
            "backStack" to JsonArray(navigator.backStack.value.map { JsonPrimitive(routeName(it)) }),
            "profile" to app.servers.profiles.active.value?.displayName,
            "playing" to (playing ?: JsonNull),
        )
    }

    private fun play(body: JsonObject?): ControlResponse {
        val query = body?.string("query")?.trim()?.takeIf { it.isNotEmpty() } ?: return ControlResponse.error(400, "query is required")
        app.links.open(DeepLink.Play(PlayTarget.Query(query)).toUrl())
        return ok(obj("accepted" to true, "query" to query))
    }

    private suspend fun search(body: JsonObject?): ControlResponse {
        val query = body?.string("query")?.trim()?.takeIf { it.isNotEmpty() } ?: return ControlResponse.error(400, "query is required")
        val hits = com.edde746.plezy.links.voiceSearchTitles(app.servers, query)
        return ok(
            obj(
                "results" to JsonArray(
                    hits.map { item ->
                        obj("title" to item.title, "show" to item.grandparentTitle, "year" to item.year, "kind" to item.kind.name.lowercase())
                    },
                ),
            ),
        )
    }

    private fun player(body: JsonObject?): ControlResponse {
        val store = app.playbacks.active.value?.store ?: return ControlResponse.error(409, "Nothing is playing")
        val command = when (body?.string("command")) {
            "pause" -> PlayerCommand.Pause
            "play" -> PlayerCommand.Play
            "toggle" -> PlayerCommand.TogglePause
            "stop" -> PlayerCommand.Close
            "next" -> PlayerCommand.NextEpisode
            "previous" -> PlayerCommand.PreviousEpisode
            "seek_to" -> body.double("seconds")?.let { PlayerCommand.SeekTo(it) }
            "seek_by" -> body.double("seconds")?.let { PlayerCommand.SeekBy(it) }
            "volume" -> body.double("percent")?.let { PlayerCommand.SetVolume(it.coerceIn(0.0, 100.0)) }
            else -> null
        } ?: return ControlResponse.error(400, "Unknown command or missing argument")
        store.dispatch(command)
        return ok(obj("ok" to true))
    }

    private fun navigate(body: JsonObject?): ControlResponse {
        val navigator = app.navigator
        when (body?.string("to")) {
            "back" -> navigator.back()
            "home" -> navigator.pick(TopLevelDestination.HOME)
            "libraries" -> navigator.pick(TopLevelDestination.LIBRARIES)
            "live_tv" -> navigator.pick(TopLevelDestination.LIVE_TV)
            "downloads" -> navigator.pick(TopLevelDestination.DOWNLOADS)
            "explore" -> navigator.pick(TopLevelDestination.EXPLORE)
            "search" -> navigator.pick(TopLevelDestination.SEARCH)
            "settings" -> navigator.navigate(Route.Settings)
            "requests" -> navigator.navigate(Route.SeerrRequests)
            else -> return ControlResponse.error(400, "Unknown destination")
        }
        return ok(obj("screen" to routeName(navigator.current)))
    }

    /** The settings a settings file carries: user choices, never credentials or runtime state. */
    private val controllable: List<AppSetting<*>> by lazy { AppSettings.all.filter { it.policy.export } }

    private suspend fun settings(): JsonObject = obj(
        "settings" to JsonArray(
            controllable.map { setting ->
                @Suppress("UNCHECKED_CAST")
                val typed = setting as AppSetting<Any?>
                val value = app.graph.data.deviceSettings.observe(typed).first()
                obj("key" to typed.key, "value" to json.encodeToJsonElement(typed.serializer, value), "default" to json.encodeToJsonElement(typed.serializer, typed.default))
            },
        ),
    )

    private suspend fun backup(): ControlResponse = try {
        ControlResponse(200, app.backupSnapshotSource.settingsOnly().decodeToString())
    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (_: Exception) { ControlResponse.error(500, "Could not create backup") }

    private suspend fun setSetting(body: JsonObject?): ControlResponse {
        val key = body?.string("key") ?: return ControlResponse.error(400, "key is required")
        val raw = body["value"] ?: return ControlResponse.error(400, "value is required")
        @Suppress("UNCHECKED_CAST")
        val setting = controllable.firstOrNull { it.key == key } as AppSetting<Any?>? ?: return ControlResponse.error(404, "No setting $key")
        val value = try {
            setting.normalize(json.decodeFromJsonElement(setting.serializer, raw))
        } catch (e: Exception) {
            return ControlResponse.error(400, "Bad value for $key: ${e.message}")
        }
        app.graph.data.deviceSettings.set(setting, value)
        return ok(obj("key" to key, "value" to json.encodeToJsonElement(setting.serializer, value)))
    }

    private fun ok(body: JsonObject) = ControlResponse(200, body.toString())

    private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.double(name: String): Double? = (this[name] as? JsonPrimitive)?.doubleOrNull

    private fun obj(vararg fields: Pair<String, Any?>): JsonObject = JsonObject(
        fields.associate { (k, v) ->
            k to when (v) {
                null -> JsonNull
                is JsonElement -> v
                is String -> JsonPrimitive(v)
                is Number -> JsonPrimitive(v)
                is Boolean -> JsonPrimitive(v)
                else -> JsonPrimitive(v.toString())
            }
        },
    )
}

/** Pure lock rule for remote endpoints, kept separate from PIN prompting and storage access. */
internal fun controlEndpointBlocked(method: String, path: String, state: LibraryLockState, settingKey: String? = null): Boolean = when (method to path.trimEnd('/')) {
    "GET" to "/connections", "POST" to "/connections" -> state.blocksSettings(LockGate.SETTINGS_CONNECTIONS)
    "GET" to "/settings" -> state.blocksSettings(null)
    "POST" to "/settings" -> state.blocksSettings(null) ||
        (settingKey?.startsWith("library_lock") == true && state.blocks(LockGate.SETTINGS_PROFILES_AND_LOCK))
    "GET" to "/backup" -> state.blocks(LockGate.SETTINGS_PROFILES_AND_LOCK)
    else -> false
}
