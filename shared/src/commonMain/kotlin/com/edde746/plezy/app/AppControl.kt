package com.edde746.plezy.app

import com.edde746.plezy.control.ControlRequest
import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.input.PlayerCommand
import com.edde746.plezy.links.DeepLink
import com.edde746.plezy.links.PlayTarget
import com.edde746.plezy.model.SearchHit
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.navigation.TopLevelDestination
import com.edde746.plezy.presentation.navigation.routeName
import com.edde746.plezy.settings.AppSetting
import com.edde746.plezy.settings.AppSettings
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
 * - `GET /settings`: every setting a settings file carries, with its value and default.
 * - `POST /settings {"key", "value"}`: sets one of those.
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
            "GET" to "/settings" -> ok(settings())
            "POST" to "/settings" -> setSetting(body)
            else -> ControlResponse.error(404, "No endpoint ${request.method} ${request.path}")
        }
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
        val hits = app.servers.aggregation.searchAcrossServers(query, limit = 20).hits.filterIsInstance<SearchHit.Media>().map { it.item }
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
