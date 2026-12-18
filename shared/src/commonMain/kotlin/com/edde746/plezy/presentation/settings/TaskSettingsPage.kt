package com.edde746.plezy.presentation.settings

import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.servers.childScope
import com.edde746.plezy.settings.AppSettings
import dev.edde746.trackers.TrackerService
import com.edde746.plezy.strings.T
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/** Fork: Task sections reuse the original stores and row IDs, preserving old routes and setting writes. */
internal class TaskSettingsPage(
    private val sources: List<SettingsPageStore>,
    private val settings: DeviceSettingsRepository,
    private val section: String?,
    parent: CoroutineScope,
    seerr: Flow<Boolean>,
    liveTv: Flow<Boolean>,
    trackers: Flow<Set<String>>,
    private val target: String? = null,
    private val facts: StateFlow<SettingsFacts>? = null,
) : SettingsPageStore {
    private val scope = parent.childScope()
    private val outgoing = Channel<SettingsEvent>(Channel.BUFFERED)
    override val events = outgoing.receiveAsFlow()
    private val mutable = MutableStateFlow(SettingsPageUiState(T.settings.title, emptyList(), loading = true))
    override val state = mutable.asStateFlow()
    private val filter = MutableStateFlow("" to false)
    override fun search(query: String, changed: Boolean) { filter.value = query to changed }
    private val prerequisites = combine(seerr.distinctUntilChanged(), liveTv.distinctUntilChanged(), trackers.distinctUntilChanged()) { a, b, c -> Triple(a, b, c) }
    private val observed = AppSettings.all
    private val extraSettings = listOf(AppSettings.advancedSettings, AppSettings.enableTraktWatchedSync) + TrackerService.entries.map { AppSettings.scrobble(it) }
    private val extras = combine(extraSettings.map { settings.observe(it) }) { extraSettings.map { it.key }.zip(it.toList()).toMap() }
    private val values = combine(sources.filterIsInstance<RowPageStore>().map { it.storedValues } + extras) { maps ->
        maps.fold(emptyMap<String, Any?>()) { values, next -> values + next }
    }.distinctUntilChanged()
    private val owners = MutableStateFlow(emptyMap<String, SettingsPageStore>())
    init {
        sources.forEach { source -> scope.launch { source.events.collect { outgoing.send(it) } } }
        scope.launch {
            combine(combine(sources.map { it.state }) { it.toList() }, values, prerequisites, filter, facts ?: flowOf(null)) { states, stored, connected, filter, currentFacts ->
                val advanced = stored[AppSettings.advancedSettings.key] == true
                owners.value = sources.zip(states).flatMap { (source, state) -> state.groups.flatMap { it.rows }.map { it.id to source } }.toMap()
                // Fork: watch-history toggles; the services they need are set up in Connections.
                val integrations: List<SettingRow> = listOf(
                    SettingToggleRow(AppSettings.enableTraktWatchedSync.key, T.trakt.watchedSync, T.trakt.watchedSyncDescription, stored[AppSettings.enableTraktWatchedSync.key] == true),
                ) + TrackerService.entries.map { service ->
                    SettingToggleRow(AppSettings.scrobble(service).key, "${com.edde746.plezy.presentation.trackers.TrackerServicesStore.name(service)} · ${T.services.scrobble}", T.services.scrobbleDescription, stored[AppSettings.scrobble(service).key] == true)
                }
                val grouped = (states.flatMap { it.groups }.flatMap { group -> group.rows.map { it to group.id } } + integrations.map { it to "integrations" })
                    .filter { (row, _) -> row.id !in OLD_LINKS }
                    .groupBy { (row, group) -> taskSection(row.id, group) }
                val info = grouped.flatMap { (task, entries) -> entries.map { (row, _) ->
                    val key = settingKey(row.id)
                    val setting = observed.firstOrNull { it.key == key }
                    val prerequisite = settingBlocker(row.id, stored, connected.first, connected.second, connected.third, tv = currentFacts?.tv == true, lowEndHardware = currentFacts?.lowEndHardware ?: false)
                        ?: if (row.id == "sidebar_library_pins" && row is SettingChecklistRow && row.options.isEmpty()) {
                            Triple(T.settingsSections.libraryBlock, "server", T.connections.addConnection)
                        } else null
                    val blocked = prerequisite?.let { blocker ->
                        if (row.id == "display_switch_delay") {
                            val match = listOf("match_content_frame_rate", "match_refresh_rate", "match_dynamic_range").firstOrNull { it in owners.value }
                            match?.let { Triple(blocker.first, "video#$it", blocker.third) }
                        } else blocker
                    }
                    row.id to SettingInspector(settingArea(row.id, task), description = settingDescription(row.id),
                        profile = row.id in setOf("services", "add_connection", "profiles", "account_preferences", "logout", "manage_libraries", "seerr_account"),
                        modified = if (row.id == "theme") listOf(AppSettings.themeMode, AppSettings.base16Scheme, AppSettings.base16Accent).any { stored[it.key] != it.default }
                            else setting != null && settingModified(row.id, stored[key], setting.default, currentFacts),
                        advanced = advancedSetting(row.id), reason = blocked?.first,
                        dependency = blocked?.second, dependencyTitle = blocked?.third)
                } }.toMap()
                val searching = section == "search"
                val terms = if (searching) searchTerms(filter.first) else emptyList()
                val entries = if (searching || section == "quick") grouped.values.flatten() else grouped[section].orEmpty()
                val groups = if (section == null) listOf(SettingsGroup("sections", null, (listOf("search" to T.settingsSections.search) + taskSections()).map { (id, title) ->
                    SettingLinkRow("section/$id", title, grouped[id].orEmpty().count { (row, _) -> (advanced || !advancedSetting(row.id)) && info[row.id]?.reason != null && info[row.id]?.dependency in setOf("seerr", "tracker", "server") && (row !is SettingToggleRow || (row.checked && info[row.id]?.modified == true)) }.takeIf { it > 0 }?.let { if (it == 1) T.settingsSections.needsSetupOne else T.settingsSections.needSetup(it.toString()) }, null)
                })) else entries.groupBy { it.second }.map { (id, entries) ->
                    SettingsGroup(id, states.flatMap { it.groups }.firstOrNull { it.id == id }?.header, entries.map { it.first }.filter { row ->
                        (advanced || !advancedSetting(row.id) || searching || section == "quick" || row.id == target) &&
                            (!filter.second || info[row.id]?.modified == true) &&
                            (!searching || ((filter.first.isNotBlank() || filter.second) && settingsMatches(row, terms)))
                    }, footer = states.flatMap { it.groups }.firstOrNull { it.id == id }?.footer)
                }.filter { it.rows.isNotEmpty() }
                // Keep settings grouped, but don't lead with a passing mention in a description.
                val results = if (!searching || terms.isNullOrEmpty()) groups else {
                    fun rank(row: SettingRow): Int {
                        val title = row.title.lowercase()
                        return when {
                            title == filter.first.trim().lowercase() -> 0
                            terms.all { it in title } || row.id.startsWith(terms.joinToString("_") + "_") -> 1
                            terms.all { it in row.id } -> 2
                            else -> 3
                        }
                    }
                    groups.map { it.copy(rows = it.rows.sortedBy(::rank)) }.sortedBy { rank(it.rows.first()) }
                }
                SettingsPageUiState(if (searching) T.settingsSections.search else taskSections().firstOrNull { it.first == section }?.second ?: T.settings.title, results,
                    loading = states.any { it.loading }, inspector = info,
                    empty = if (section != null && groups.isEmpty() && !states.any { it.loading }) {
                        if (searching && filter.first.isBlank() && !filter.second) SettingsEmptyState(T.settingsSections.searchHint, null, SettingIcon.EXPLORE)
                        else SettingsEmptyState(T.messages.noResultsFound, null, SettingIcon.TUNE)
                    } else null)
            }.collect { mutable.value = it }
        }
    }
    /** Fork: A failed reset or integration write reports the same error as the source row stores. */
    private fun write(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                outgoing.send(SettingsEvent.Message(T.settings.saveFailed, error = true))
            }
        }
    }

    private fun owner(id: String) = checkNotNull(owners.value[id]) { "No settings handler for $id" }
    override fun activate(id: String) {
        if (id.startsWith("reset/")) {
            val row = id.removePrefix("reset/")
            write {
                if (row == "theme") listOf(AppSettings.themeMode, AppSettings.base16Scheme, AppSettings.base16Accent).forEach { settings.reset(it) }
                else if (row.startsWith("size/")) {
                    settings.update(AppSettings.surfaceCardSizes) { it - row.removePrefix("size/") }
                } else {
                    val scoped = listOf(AppSettings.playbackSpeedScope, AppSettings.shaderPresetScope, AppSettings.boxFitScope, AppSettings.videoZoomScope, AppSettings.syncOffsetScope).firstOrNull { it.key == row }
                    if (scoped != null) com.edde746.plezy.settings.ScopedPlayerPrefs.setScope(settings, scoped, scoped.default)
                    else observed.firstOrNull { it.key == settingKey(row) }?.let { settings.reset(it) }
                }
            }
        } else if (id == "seerr_account") outgoing.trySend(SettingsEvent.OpenExternal(ExternalTarget.SERVICES))
        else if (id.startsWith("section/")) outgoing.trySend(SettingsEvent.Open(SettingsPageId.GENERAL, id)) else owner(id).activate(id)
    }
    override fun toggle(id: String, checked: Boolean) {
        val setting = if (id == AppSettings.enableTraktWatchedSync.key) AppSettings.enableTraktWatchedSync else TrackerService.entries.firstOrNull { AppSettings.scrobble(it).key == id }?.let { AppSettings.scrobble(it) }
        if (setting != null) write { settings.set(setting, checked) } else owner(id).toggle(id, checked)
    }
    override fun choose(id: String, optionId: String) = owner(id).choose(id, optionId)
    override fun setNumber(id: String, text: String) = owner(id).setNumber(id, text)
    override fun checkNumber(id: String, text: String) = owner(id).checkNumber(id, text)
    override fun setSlider(id: String, value: Double) = owner(id).setSlider(id, value)
    override fun setChecked(id: String, checkedIds: List<String>) = owner(id).setChecked(id, checkedIds)
    override fun submitText(id: String, text: String) = owner(id).submitText(id, text)
    override fun checkText(id: String, text: String) = owner(id).checkText(id, text)
    override fun resetText(id: String) = owner(id).resetText(id)
    override fun setColor(id: String, hex: String) = owner(id).setColor(id, hex)
    override fun remove(id: String) = owner(id).remove(id)
    override fun confirm(id: String) = owner(id).confirm(id)
    override fun exported(saved: Boolean, error: String?) = sources.first().exported(saved, error)
    override fun imported(bytes: ByteArray?) = sources.first().imported(bytes)
    override fun resumed() { sources.forEach { it.resumed() } }
    override fun release() { sources.forEach { it.release() }; scope.cancel(); outgoing.close() }
    companion object {
        private val OLD_LINKS = setOf("general", "appearance", "playback", "video_playback", "advanced_settings")
    }
}

/** Fork: Stable task IDs; labels are translated independently of legacy settings routes. */
fun taskSections(): List<Pair<String, String>> = listOf(
    "appearance" to T.settings.appearance, "home" to T.settingsSections.home, "playback" to T.settingsSections.playback,
    "video" to T.settingsSections.video, "audio" to T.settingsSections.audio,
    "libraries" to T.settingsSections.libraries, "connections" to T.settingsSections.connections, "requests" to T.settingsSections.requests,
    "remote" to T.settingsSections.remote, "profiles" to T.settingsSections.profiles,
    "system" to T.settingsSections.system,
)

/** Fork: Classifies every legacy row; new unclassified rows remain available in System. */
fun taskSection(id: String, group: String): String = when {
    id == "friends_activity" -> "home"
    // Fork: new display controls are found by task, independent of their legacy group.
    id == "library_quick_filters" -> "libraries"
    id == "show_original_titles" -> "home"
    group.startsWith("sizes") -> "appearance"
    // Fork: every external connection in one place; what uses a connection stays with the behaviour it changes.
    id in setOf("add_connection", "account_preferences", "services", "server_health", "download_clients_enabled", "tautulli_activity_enabled") -> "connections"
    group == "integrations" -> "playback"
    id in setOf("media_manager_sidebar", "search_seerr", "seerr_requests", "streaming_services", "home_ready_to_watch", "show_explore_tab") -> "requests"
    id in setOf("edit_sidebar", "theme", "base16_accent", "background_texture", "corner_glow", "focus_glow", "app_icon", "visual_effects", "library_density", "grid_spacing", "home_card_size", "home_focus_info_title_size", "text_scale_sidebar", "text_scale_descriptions", "text_scale_cards") -> "appearance"
    id.startsWith("remote_control") || id == "voice_play" || group in setOf("controls", "casting", "remoteControl") -> "remote"
    id == "require_profile_selection_on_open" || group in setOf("connections", "logout", "downloads") -> "profiles"
    group in setOf("audio", "subtitles") || id == "music_quality_preset" -> "audio"
    group == "video" || id in setOf("enable_hardware_decoding", "hardware_decoding", "refused_video_codecs") -> "video"
    id == "manage_libraries" || group in setOf("library", "live_tv") -> "libraries"
    group in setOf("display", "home", "navigation", "text_layout", "language", "startup", "window") -> "home"
    group in setOf("player", "quality", "seek", "auto_play", "behavior", "gestures", "remember") -> "playback"
    else -> "system"
}

/** Fork: A single global level affects task sections; saved advanced values always continue to apply. */
fun advancedSetting(id: String): Boolean = id in setOf(
    "background_texture", "mpv_config", "hardware_decoding", "hdr_tone_mapping", "dv_conversion_mode", "deinterlace_mode",
    "downmix_center_boost", "audio_downmix_normalize", "max_volume", "refused_video_codecs",
    "force_skip_marker_fallback", "intro_pattern", "credits_pattern", "watch_together_relay",
    "debug_logging", "show_playback_info", "auto_hide_playback_info", "force_tv_mode", "voice_play",
    "sidebar_position", "text_scale_sidebar", "text_scale_descriptions", "text_scale_cards",
) || id.endsWith("_scope")

/** Fork: Row aliases retain their historic focus IDs while looking up the actual stored default. */
fun settingKey(id: String): String = if (id.startsWith("size/")) AppSettings.surfaceCardSizes.key else when (id) {
    "language" -> "app_locale"
    "cast_allow" -> "allow_casting"
    "watch_together_relay" -> "watch_party_relay_url"
    "hardware_decoding" -> "enable_hardware_decoding"
    "debug_logging" -> "enable_debug_logging"
    "theme" -> "theme_mode"
    "video_player_navigation" -> "video_player_navigation_enabled"
    else -> id
}

/** Fork: Resolvable prerequisites explain inactive values without rewriting them or hiding the row. */
internal fun settingBlocker(id: String, values: Map<String, Any?>, seerr: Boolean, liveTv: Boolean, trackers: Set<String> = emptySet(), tv: Boolean = false, lowEndHardware: Boolean = false): Triple<String, String, String>? {
    fun need(reason: String, target: String, title: String) = Triple(reason, target, title)
    return when {
        // Fork: saved opt-in remains visible but cannot run under the effective reduced artwork tier.
        id in setOf("home_trailer_previews", "home_preview_delay", "home_trailer_preview_sound") &&
            (values[AppSettings.visualEffects.key] == com.edde746.plezy.settings.VisualEffects.REDUCED ||
                lowEndHardware && values[AppSettings.visualEffects.key] != com.edde746.plezy.settings.VisualEffects.FULL) ->
            need(T.settings.homePreviewReducedBlock, "appearance#visual_effects", T.settings.visualEffects)
        id in setOf("home_trailer_previews", "home_preview_delay", "home_trailer_preview_sound") && values[AppSettings.homeFocusInfo.key] != true ->
            need(T.settings.homePreviewPanelBlock, "home#home_focus_info", T.settings.homeFocusInfo)
        id == AppSettings.enableTraktWatchedSync.key && "trakt" !in trackers -> need(T.settingsSections.traktBlock, "tracker", "Trakt")
        id.startsWith("enable_") && id.endsWith("_scrobble") && id.removePrefix("enable_").removeSuffix("_scrobble") !in trackers -> need(T.settingsSections.trackerBlock, "tracker", T.settings.services)
        id in setOf("search_seerr", "seerr_requests", "home_ready_to_watch") && !seerr -> need(T.settingsSections.seerrBlock, "seerr", "Seerr")
        id == "seerr_requests" && values[AppSettings.showExploreTab.key] != true -> need(T.settingsSections.exploreBlock, "requests#show_explore_tab", T.settings.showExploreTab)
        // Fork: nullable passthrough defaults on for TV; resolve it using the task page's device facts.
        id == "night_mode" && AppSettings.audioPassthroughOn(values[AppSettings.audioPassthrough.key] as Boolean?, tv) -> need(T.ambient.passthroughBlock, "audio#audio_passthrough", T.settings.audioPassthrough)
        id == "downmix_style" && values[AppSettings.audioChannelLimit.key] != dev.edde746.mpv.engine.AudioChannels.STEREO -> need(T.settingsSections.channelsBlock, "audio#audio_channel_limit", T.settings.audioChannelLimit)
        id == "downmix_center_boost" && values[AppSettings.downmixStyle.key] in setOf(com.edde746.plezy.playback.DownmixStyle.STANDARD, com.edde746.plezy.playback.DownmixStyle.SURROUND_ENCODED) -> need(T.ambient.styleBlock, "audio#downmix_style", T.ambient.downmixStyle)
        id == "audio_passthrough" && values[AppSettings.audioNormalization.key] == true -> need(T.settingsSections.normalizationBlock, "audio#audio_normalization", T.videoSettings.audioNormalization)
        id == "audio_passthrough" && values[AppSettings.audioChannelLimit.key] != dev.edde746.mpv.engine.AudioChannels.ORIGINAL -> need(T.settingsSections.channelsBlock, "audio#audio_channel_limit", T.settings.audioChannelLimit)
        id == "downmix_center_boost" && values[AppSettings.audioChannelLimit.key] != dev.edde746.mpv.engine.AudioChannels.STEREO -> need(T.settingsSections.channelsBlock, "audio#audio_channel_limit", T.settings.audioChannelLimit)
        id == "audio_downmix_normalize" && values[AppSettings.audioChannelLimit.key] == dev.edde746.mpv.engine.AudioChannels.ORIGINAL -> need(T.settingsSections.channelsBlock, "audio#audio_channel_limit", T.settings.audioChannelLimit)
        id == "display_switch_delay" && listOf(AppSettings.matchContentFrameRate, AppSettings.matchContentResolution, AppSettings.matchRefreshRate, AppSettings.matchDynamicRange).none { values[it.key] == true } -> need(T.settingsSections.matchingBlock, "video#match_content_frame_rate", T.settings.videoAndDisplay)
        id == "dv_conversion_mode" && values[AppSettings.disableDolbyVision.key] == true -> need(T.settingsSections.dvBlock, "video#disable_dolby_vision", T.settings.disableDolbyVision)
        id.startsWith("home_focus_info_") && values[AppSettings.homeFocusInfo.key] != true -> need(T.settingsSections.panelBlock, "home#home_focus_info", T.settings.homeFocusInfo)
        id == "sidebar_library_pins" && values[AppSettings.sidebarLibraries.key] != true -> need(T.settingsSections.sidebarBlock, "home#sidebar_libraries", T.settings.sidebarLibraries)
        id == "live_tv_default_favorites" && !liveTv -> need(T.settingsSections.liveTvBlock, "server", T.connections.addConnection)
        else -> null
    }
}

private val searchFillers = setOf(
    "a", "an", "the", "to", "of", "in", "on", "at", "for", "with", "from", "by",
    "my", "me", "i", "it", "is", "are", "be", "this", "that", "and", "or",
    "too", "very", "really", "so", "just",
    "make", "stop", "turn", "off", "disable", "enable", "hide", "show",
    "change", "set", "adjust", "fix", "remove", "want", "need",
    "can", "do", "does", "how", "why", "please", "no", "not", "dont", "don", "t",
)

// Parse once per keystroke, not once per setting. Null denotes punctuation alone.
private fun searchTerms(query: String): List<String>? {
    if (query.isBlank()) return emptyList()
    val raw = query.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
        .split(' ').filter(String::isNotEmpty)
    if (raw.isEmpty()) return null
    return raw.filterNot { it in searchFillers }.ifEmpty { raw }
}

internal fun settingsMatches(row: SettingRow, query: String): Boolean = settingsMatches(row, searchTerms(query))

private fun settingsMatches(row: SettingRow, tokens: List<String>?): Boolean {
    if (tokens == null) return false
    if (tokens.isEmpty()) return true
    val id = row.id
    val aliases = buildList {
        if ("match" in id || id == "display_switch_delay") add("judder stutter refresh fps black screen delay")
        if ("audio" in id || "downmix" in id || id == "night_mode" || id == "max_volume") {
            add("audio sound surround stereo receiver volume dialogue normalize")
        }
        if (id in setOf("night_mode", "downmix_style", "downmix_center_boost", "audio_normalization")) {
            add("voice voices speech quiet soft low loud boost late night")
        }
        if ("subtitle" in id || id == "sub_ass_override") add("captions subtitle subtitles cc text font style styling")
        if ("seerr" in id || id == "home_ready_to_watch" || id == "services") {
            add("request radarr sonarr overseerr jellyseerr downloads")
        }
        if ("theme_music" in id) {
            add("theme music song soundtrack background audio sound volume mute")
        } else if ("theme" in id || "glow" in id || "texture" in id || id == "base16_accent") {
            add("appearance colour color theme pattern halo accent")
        }
        if ("sidebar" in id) add("navigation shortcuts pins libraries menu rail")
        if ("trailer" in id || id == "home_preview_delay") {
            add("trailer trailers preview previews autoplay video home")
        }
        if (id == "home_trailer_preview_sound") add("audio sound volume mute")
        if (id.startsWith("size/") && id.endsWith(".poster")) {
            add("card cards poster posters artwork size scale bigger larger smaller")
        }
        if (id.startsWith("size/") && id.endsWith(".landscape")) {
            add("card cards landscape thumbnail artwork size scale bigger larger smaller")
        }
        if (id == "size/library.density" || id == "library_density") {
            add("card cards poster posters grid density size scale bigger larger smaller")
        }
        if (id == "size/grid.gap" || id == "grid_spacing") {
            add("card cards grid gap spacing space tighter roomier")
        }
        if (id == "home_card_size") {
            add("home card cards poster posters size scale bigger larger smaller")
        }
        if (id.startsWith("text_scale_") || id == "home_focus_info_title_size") {
            add("text font size scale bigger larger smaller")
        }
        if (id == "home_focus_info_size") add("panel size scale bigger larger smaller")
        // Fork: make YouTube tab and Piped/Invidious instance settings easy to find via Settings search.
        if ("youtube" in id) add("youtube piped invidious smarttube video trending")
    }.joinToString(" ")
    val description = when (row) {
        is SettingToggleRow -> row.subtitle
        is SettingLinkRow -> listOfNotNull(row.subtitle, row.caption).joinToString(" ")
        is SettingChoiceRow -> listOfNotNull(row.subtitle, row.caption).joinToString(" ")
        is SettingChecklistRow -> listOfNotNull(row.subtitle, row.caption).joinToString(" ")
        is SettingTextRow -> row.caption
        is SettingValueRow -> row.subtitle
        is SettingOptionRow -> row.subtitle
        else -> null
    }
    val idWords = id.replace('_', ' ').replace('/', ' ').replace('.', ' ')
    val haystack = "${row.title} $idWords ${description.orEmpty()} ${settingDescription(id).orEmpty()} $aliases".lowercase()
    return tokens.all { it in haystack }
}

/** Fork: The inspector names the affected surface independently of the section containing the control. */
private fun settingArea(id: String, section: String): String = when {
    id in setOf("theme", "base16_accent", "background_texture", "corner_glow", "visual_effects") -> T.settingsSections.wholeApp
    "sidebar" in id -> T.settings.navigation
    id == "show_youtube_tab" || id == "youtube_instance_url" -> T.settings.navigation
    id == "search_seerr" -> T.settingsSections.searchResults
    id == "seerr_requests" -> T.settingsSections.exploreRequests
    id.startsWith("home_") || id in setOf("continue_watching_action", "use_global_hubs", "show_server_name_on_hubs", "friends_activity") -> T.settings.homeScreen
    id in setOf("library_density", "grid_spacing", "view_mode", "text_scale_cards") -> T.settings.libraryAndCards
    "audio" in id || "downmix" in id || id == "max_volume" -> T.settings.audio
    "live_tv" in id -> T.settings.liveTv
    else -> taskSections().first { it.first == section }.second
}

/** Fork: Rows without a caption still explain the location and consequence of their value. */
private fun settingDescription(id: String): String? = when (id) {
    "download_clients_enabled" -> T.monitoring.enabledDescription
    "tautulli_activity_enabled" -> T.monitoring.streamingEnabledDescription
    "friends_activity" -> T.settings.friendsActivityDescription
    "merge_duplicate_copies" -> T.settings.mergeDuplicateCopiesDescription
    "home_because_you_watched" -> T.smartHome.becauseDescription
    "home_top_rated" -> T.smartHome.topRatedDescription
    "home_more_from_person" -> T.smartHome.personDescription
    "home_finish_collection" -> T.smartHome.collectionDescription
    "show_original_titles" -> T.smartHome.originalDescription
    "library_quick_filters" -> T.smartHome.quickDescription
    "theme" -> T.settingsSections.themeDescription
    "base16_accent" -> T.settingsSections.accentDescription
    "background_texture" -> T.settingsSections.patternDescription
    "home_card_size" -> T.settingsSections.homeCardDescription
    "library_density" -> T.settingsSections.densityDescription
    "grid_spacing" -> T.settingsSections.spacingDescription
    "text_scale_sidebar", "text_scale_cards", "text_scale_descriptions" -> T.settingsSections.textDescription
    "home_trailer_previews" -> T.settings.homeTrailerPreviewsDescription
    "home_preview_delay" -> T.settings.homePreviewDelayDescription
    "home_trailer_preview_sound" -> T.settings.homeTrailerPreviewSoundDescription
    "theme_music" -> T.settings.themeMusicDescription
    "home_focus_info_size" -> T.settingsSections.panelSizeDescription
    "home_focus_info_title_size" -> T.settingsSections.panelTitleDescription
    "display_switch_delay" -> T.settingsSections.displayDelayDescription
    "audio_channel_limit" -> T.settings.audioChannelLimitDescription
    "edit_sidebar" -> T.settings.editSidebarDescription
    "night_mode" -> T.ambient.nightModeDescription
    "downmix_style" -> T.ambient.downmixDescription
    "ambient_screensaver_minutes" -> T.ambient.screensaverDescription
    "downmix_center_boost" -> T.settingsSections.centerBoostDescription
    // Fork: YouTube tab and instance URL inspector descriptions.
    "show_youtube_tab" -> T.youtube.tabDescription
    "youtube_instance_url" -> T.youtube.instanceDescription
    else -> null
}

/** Fork: Nullable settings compare their resolved device defaults, including explicitly saved TV defaults. */
internal fun settingModified(id: String, stored: Any?, default: Any?, facts: SettingsFacts?): Boolean {
    if (id.startsWith("size/")) return (stored as? Map<*, *>)?.get(id.removePrefix("size/"))?.let { it != 100 } ?: false
    if (facts == null) return stored != default
    return when (id) {
        "audio_passthrough" -> AppSettings.audioPassthroughOn(stored as Boolean?, facts.tv) != AppSettings.audioPassthroughOn(null, facts.tv)
        "video_player_navigation" -> AppSettings.videoPlayerNavigationOn(stored as Boolean?, facts.tv) != AppSettings.videoPlayerNavigationOn(null, facts.tv)
        "auto_pip" -> AppSettings.autoPipOn(stored as Boolean?, facts.supportsPip, facts.macos) != AppSettings.autoPipOn(null, facts.supportsPip, facts.macos)
        "text_scale_descriptions" -> AppSettings.descriptionScale(stored as Int?, facts.tv) != AppSettings.descriptionScale(null, facts.tv)
        "downloads_in_sidebar" -> (stored as Boolean? ?: facts.tv) != facts.tv
        // Fork: Friends' activity defaults on for TV and off elsewhere.
        "friends_activity" -> AppSettings.friendsActivityOn(stored as Boolean?, facts.tv) != AppSettings.friendsActivityOn(null, facts.tv)
        "grid_spacing" -> (stored ?: AppSettings.defaultGridSpacing(facts.tv)) != AppSettings.defaultGridSpacing(facts.tv)
        else -> stored != default
    }
}
