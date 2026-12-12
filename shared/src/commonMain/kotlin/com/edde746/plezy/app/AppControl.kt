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
 * - `GET /status`: build identity, screen, back stack, active profile and what plays.
 * - `POST /play {"query"}`: plays a title by name, as a voice request does (ranking and the Seerr fallback included).
 * - `POST /search {"query"}`: the libraries' matches.
 * - `POST /player {"command", "seconds"?, "percent"?}`: pause, play, toggle, stop, next, previous, seek_to, seek_by,
 *   volume.
 * - `POST /navigate {"to"}`: home, libraries, live_tv, downloads, explore, search, settings, requests, back.
 * Every endpoint is a [ControlRoute] in [routes]: `GET /schema` lists them, and the router checks each one's
 * [ControlGate] against the app lock before its handler runs, as the UI's LockRoutes do. Groups live in their own files.
 *
 * - `GET /connections`: service, URL and configured flag only; never credentials.
 * - `POST /connections {"service", "url", "apiKey"}`: configures Sonarr, Radarr or Seerr for the active profile.
 * - `GET /settings`: every setting a settings file carries, with its value and default.
 * - `POST /settings {"key", "value"}`: sets one of those.
 */
internal class AppControl(internal val app: AppSession) {
    internal val json = Json { encodeDefaults = true }

    private val settings = SettingsControl(this)
    private val lock = LockControl(this)
    private val sync = SyncControl(this)
    private val backup = BackupControl(this)
    private val connections = ConnectionsControl(this)
    private val mediaManager = MediaManagerControl(this)
    private val content = ContentControl(this)
    private val navigation = NavigationControl(this)
    private val diagnostics = DiagnosticsControl(this)
    private val updates = UpdatesControl(this)
    private val theme = ThemeControl(this)
    private val webUiSecurity = WebUiSecurityControl(this)
    private val schema = SchemaControl(this, settings) { routes }

    /** Every endpoint, in the order `/schema` lists them. */
    internal val routes: List<ControlRoute> by lazy {
        coreRoutes() + schema.routes() + theme.routes() + settings.routes() + webUiSecurity.routes() + lock.routes() + sync.routes() + backup.routes() +
            connections.routes() + mediaManager.routes() + content.routes() + navigation.routes() + diagnostics.routes() + updates.routes()
    }

    private fun coreRoutes() = listOf(
        ControlRoute("GET", "/status", "Build identity, screen, back stack, active profile and what plays") { ok(status()) },
        ControlRoute("GET", "/peers", "CouchGoblin peers discovered on this LAN") { ok(peers()) },
        ControlRoute("POST", "/play", "Plays a title by name, as a voice request does", body = "{query}") { play(it) },
        ControlRoute("POST", "/search", "The libraries' matches for a query", body = "{query}") { search(it) },
        ControlRoute(
            "POST", "/player", "Controls the playing video",
            body = "{command: pause|play|toggle|stop|next|previous|seek_to|seek_by|volume, seconds?, percent?}",
        ) { player(it) },
    )

    suspend fun handle(request: ControlRequest): ControlResponse = withContext(Dispatchers.Main.immediate) {
        val body = request.body?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
        if (request.body != null && body == null) return@withContext ControlResponse.error(400, "Body must be a JSON object")
        val path = request.path.trimEnd('/').ifEmpty { "/" }
        val route = routes.firstOrNull { it.method == request.method && it.path == path }
            ?: return@withContext ControlResponse.error(404, "No endpoint ${request.method} ${request.path}")
        if (route.gate != ControlGate.None) {
            app.servers.libraryLocks.ensureInitialized()
            if (controlGateBlocks(route.gate, app.servers.libraryLocks.snapshot(), body)) return@withContext forbidden(route.gate.forBody(body))
        }
        route.handler(body)
    }

    /** The lock's state now, for handlers that gate per item (a library, a navigation target). Never prompts. */
    internal suspend fun lockState(): com.edde746.plezy.servers.LibraryLockState {
        app.servers.libraryLocks.ensureInitialized()
        return app.servers.libraryLocks.snapshot()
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
            "version" to app.graph.buildInfo.version,
            "commit" to app.graph.buildInfo.commit,
            "buildDate" to app.graph.buildInfo.buildDate,
            "flavor" to app.graph.buildInfo.flavor.name.lowercase(),
            "device" to deviceName,
            "port" to app.settingsRemoteInfo()?.port,
            "url" to app.settingsRemoteInfo()?.let { "http://${it.host}:${it.port}/" },
            "screen" to routeName(navigator.current),
            "backStack" to JsonArray(navigator.backStack.value.map { JsonPrimitive(routeName(it)) }),
            "profile" to app.servers.profiles.active.value?.displayName,
            "playing" to (playing ?: JsonNull),
        )
    }

    private fun peers(): JsonObject = obj(
        "peers" to app.controlPeers().mapNotNull { peer ->
            val host = peer.hosts.firstOrNull() ?: return@mapNotNull null
            obj(
                "name" to (peer.txt["name"] ?: peer.instance),
                "host" to host,
                // Control peers that do not advertise an override retain the documented default.
                "port" to (peer.txt["controlPort"]?.toIntOrNull() ?: com.edde746.plezy.control.ControlServer.PORT),
                "webUiEnabled" to (peer.txt["webUi"] == "1" || peer.txt["webUiEnabled"] == "true"),
            )
        },
    )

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

}

private fun ControlGate.forBody(body: kotlinx.serialization.json.JsonObject?): ControlGate =
    (this as? ControlGate.Dynamic)?.resolve?.invoke(body) ?: this
