package com.edde746.plezy.presentation.settings

import com.edde746.plezy.backend.AudioQualityPreset
import com.edde746.plezy.backend.TranscodeQualityPreset
import com.edde746.plezy.catalog.seerr.StreamingServices
import com.edde746.plezy.data.settings.DolbyVisionConversion
import com.edde746.plezy.data.settings.SkipMode
import com.edde746.plezy.model.EpisodePosterMode
import com.edde746.plezy.model.SpecialsOrdering
import dev.edde746.mpv.engine.AudioChannels
import com.edde746.plezy.playback.DownmixStyle
import dev.edde746.mpv.engine.ShaderPreset
import dev.edde746.mpv.engine.VideoFit
import com.edde746.plezy.presentation.navigation.NavigationTabs
import com.edde746.plezy.presentation.navigation.SidebarShortcut
import com.edde746.plezy.presentation.player.PlayerOptions
import com.edde746.plezy.presentation.trackers.TrackerServicesStore
import com.edde746.plezy.settings.AppSetting
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.ContinueWatchingAction
import com.edde746.plezy.settings.DeinterlaceMode
import com.edde746.plezy.settings.EnumValuesSerializer
import com.edde746.plezy.settings.EpisodeAction
import com.edde746.plezy.settings.GridSpacing
import com.edde746.plezy.settings.HdrSdrConversion
import com.edde746.plezy.settings.HdrToneMapping
import com.edde746.plezy.settings.PlayerSettingScope
import com.edde746.plezy.settings.SettingsSections
import com.edde746.plezy.settings.SidebarPosition
import com.edde746.plezy.settings.StartupSection
import com.edde746.plezy.settings.SubAssOverride
import com.edde746.plezy.settings.SubtitleRenderResolution
import com.edde746.plezy.settings.ThemeMode
import com.edde746.plezy.settings.TrackerLibraryFilterMode
import com.edde746.plezy.settings.VideoFitIndexSerializer
import com.edde746.plezy.settings.ViewMode
import com.edde746.plezy.settings.VisualEffects
import com.edde746.plezy.settings.TvKeyboardMode
import com.edde746.plezy.settings.camelName
import com.edde746.plezy.strings.T
import dev.edde746.trackers.TrackerService
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/**
 * Web-facing metadata lives beside the TV settings model. It is deliberately total for portable settings: additions
 * get a readable TV-style fallback until the row supplies a more specific title/caption.
 */
data class WebSettingMetadata(
    val title: String,
    val description: String?,
    val section: String,
    val order: Int,
    val control: String,
    val step: Double? = null,
    val nullable: Boolean = false,
    val nullLabel: String? = null,
)

/** One labelled choice option exposed to the web UI (string or integer wire value). */
data class WebSettingOption(
    val value: JsonElement,
    val label: String,
    val subtitle: String? = null,
    val unavailable: Boolean = false,
)

object SettingsMetadataRegistry {
    /** Discrete slider steps: only small bounded ranges where a slider makes sense (volume, percentages, visual scales). */
    private val sliderSteps: Map<String, Double> = mapOf(
        AppSettings.volume.key to 5.0,
        AppSettings.maxVolume.key to 5.0,
        AppSettings.musicVolume.key to 1.0,
        AppSettings.downmixCenterBoost.key to 1.0,
        AppSettings.subtitleFontSize.key to 2.0,
        AppSettings.subtitleBorderSize.key to 1.0,
        AppSettings.subtitlePosition.key to 5.0,
        AppSettings.subtitleBackgroundOpacity.key to 5.0,
        AppSettings.homeFocusInfoSize.key to 5.0,
        AppSettings.homeFocusInfoTitleSize.key to 10.0,
        AppSettings.textScaleTitles.key to 10.0,
        AppSettings.textScaleHeaders.key to 10.0,
        AppSettings.textScaleMetadata.key to 10.0,
        AppSettings.textScaleSettings.key to 10.0,
        AppSettings.textScaleSidebar.key to 10.0,
        AppSettings.textScaleDescriptions.key to 10.0,
        AppSettings.textScaleCards.key to 10.0,
        AppSettings.libraryDensity.key to 1.0,
        AppSettings.homeCardSize.key to 1.0,
        AppSettings.defaultVideoZoom.key to 0.05,
        AppSettings.automotiveUiScale.key to 0.05,
    )

    private val colorKeys: Set<String> = setOf(
        AppSettings.subtitleTextColor.key,
        AppSettings.subtitleBorderColor.key,
        AppSettings.subtitleBackgroundColor.key,
    )

    private val discreteIntSelectKeys: Set<String> = setOf(
        AppSettings.homePreviewDelay.key,
        AppSettings.ambientScreensaverMinutes.key,
    )

    private val choiceStringSelectKeys: Set<String> = setOf(
        AppSettings.appLocale.key,
        AppSettings.backgroundTexture.key,
        AppSettings.base16Accent.key,
        AppSettings.base16Scheme.key,
        AppSettings.globalShaderPreset.key,
        AppSettings.tvKeyboard.key,
        AppSettings.tvKeyboardSize.key,
    )

    private val orderedChecklistKeys: Set<String> = setOf(
        AppSettings.streamingServices.key,
        AppSettings.sidebarShortcuts.key,
    )

    private val readOnlyStructuredKeys: Set<String> = setOf(
        AppSettings.customThemePalette.key,
        AppSettings.surfaceCardSizes.key,
        AppSettings.keyboardHotkeys.key,
    )

    fun metadata(setting: AppSetting<*>, order: Int): WebSettingMetadata {
        val key = setting.key
        val copy = copyFor(key)
        val title = copy?.first ?: humanizeKey(key)
        val section = when (SettingsSections.page(key)) {
            SettingsPageId.APPEARANCE -> "Appearance"
            SettingsPageId.VIDEO_PLAYBACK -> "Video playback"
            SettingsPageId.SUBTITLE_STYLING -> "Subtitle styling"
            else -> "General"
        }
        val descriptor = setting.serializer.descriptor
        val nullable = descriptor.isNullable
        val kind = descriptor.kind
        val control = when {
            key in colorKeys -> "color"
            key in orderedChecklistKeys -> "orderedChecklist"
            key.startsWith("tracker_library_filter_ids_") -> "checklist"
            key in readOnlyStructuredKeys -> "readonly"
            key in discreteIntSelectKeys -> "select"
            key in choiceStringSelectKeys -> "select"
            setting.serializer === VideoFitIndexSerializer -> "select"
            setting.serializer is EnumValuesSerializer -> "select"
            setting.default is Enum<*> || kind == SerialKind.ENUM -> "select"
            kind == PrimitiveKind.BOOLEAN -> if (nullable) "tristate" else "switch"
            key in sliderSteps -> "range"
            kind in INT_KINDS || kind in FLOAT_KINDS -> "number"
            kind == StructureKind.MAP || kind == StructureKind.CLASS -> "readonly"
            else -> "text"
        }
        val step = when (control) {
            "range" -> sliderSteps[key]
            "number" -> when {
                kind in INT_KINDS -> 1.0
                key == AppSettings.defaultPlaybackSpeed.key -> 0.05
                else -> null
            }
            else -> null
        }
        val nullLabel = if (nullable) nullLabelFor(key) else null
        return WebSettingMetadata(
            title = title,
            description = copy?.second,
            section = section,
            order = order,
            control = control,
            step = step,
            nullable = nullable,
            nullLabel = nullLabel,
        )
    }

    /** Static labelled options for select and static checklist settings; null for dynamic or free-form settings. */
    fun staticOptions(setting: AppSetting<*>): List<WebSettingOption>? {
        val key = setting.key
        return when {
            key == AppSettings.streamingServices.key ->
                StreamingServices.ALL.map { WebSettingOption(JsonPrimitive(it.id.toString()), it.name) }
            key == AppSettings.sidebarShortcuts.key ->
                SidebarShortcut.entries.map { WebSettingOption(JsonPrimitive(it.name), shortcutLabel(it)) }
            key == AppSettings.homePreviewDelay.key ->
                listOf(2, 3, 5).map { WebSettingOption(JsonPrimitive(it), T.settings.secondsUnit(it)) }
            key == AppSettings.ambientScreensaverMinutes.key ->
                listOf(0, 5, 10, 15, 30).map {
                    WebSettingOption(JsonPrimitive(it), if (it == 0) T.common.off else T.ambient.minutes(it.toString()))
                }
            setting.serializer === VideoFitIndexSerializer ->
                VideoFit.entries.map { WebSettingOption(JsonPrimitive(it.ordinal), PlayerOptions.fitLabel(it)) }
            key == AppSettings.appLocale.key ->
                LANGUAGE_CHOICES.map { (locale, name) -> WebSettingOption(JsonPrimitive(locale.storedName), name) }
            key == AppSettings.backgroundTexture.key -> listOf(
                WebSettingOption(JsonPrimitive("none"), T.themeGallery.none),
                WebSettingOption(JsonPrimitive("dots"), T.themeGallery.dots),
                WebSettingOption(JsonPrimitive("grid"), T.themeGallery.grid),
                WebSettingOption(JsonPrimitive("scanlines"), T.themeGallery.scanlines),
            )
            key == AppSettings.base16Accent.key -> (8..15).map { slot ->
                val id = "base0${slot.toString(16).uppercase()}"
                WebSettingOption(JsonPrimitive(id), id)
            }
            key == AppSettings.globalShaderPreset.key ->
                ShaderPreset.builtIn.map { WebSettingOption(JsonPrimitive(it.id), PlayerOptions.shaderLabel(it)) }
            key == AppSettings.tvKeyboardSize.key -> listOf(
                WebSettingOption(JsonPrimitive("COMPACT"), T.settings.tvKeyboardCompact),
                WebSettingOption(JsonPrimitive("STANDARD"), T.settings.tvKeyboardStandard),
                WebSettingOption(JsonPrimitive("LARGE"), T.settings.tvKeyboardLarge),
            )
            key == AppSettings.tvKeyboard.key -> listOf(
                WebSettingOption(JsonPrimitive("IN_APP"), "In-app"),
                WebSettingOption(JsonPrimitive("SYSTEM"), "System"),
            )
            key == AppSettings.downloadsInSidebar.key -> listOf(
                WebSettingOption(JsonPrimitive("false"), T.settingsSections.downloadsAlways),
                WebSettingOption(JsonPrimitive("true"), T.settingsSections.downloadsHideEmpty),
            )
            setting.serializer is EnumValuesSerializer ->
                (setting.serializer as EnumValuesSerializer).storedNames.map { name ->
                    WebSettingOption(JsonPrimitive(name), enumOptionLabel(key, name))
                }
            setting.serializer.descriptor.kind == SerialKind.ENUM -> {
                val descriptor = setting.serializer.descriptor
                (0 until descriptor.elementsCount).map { index ->
                    val name = descriptor.getElementName(index)
                    WebSettingOption(JsonPrimitive(name), enumOptionLabel(key, name))
                }
            }
            else -> null
        }
    }

    private fun nullLabelFor(key: String): String = when (key) {
        AppSettings.cellularQualityPreset.key -> T.settings.cellularQualitySameAsDefault
        AppSettings.backgroundTexture.key, AppSettings.base16Accent.key -> T.settingsSections.themeDefault
        AppSettings.appLocale.key -> "Auto (System default)"
        AppSettings.subtitleSearchLanguage.key -> "Auto"
        else -> "Auto (Device default)"
    }

    private fun shortcutLabel(shortcut: SidebarShortcut): String = when (shortcut) {
        SidebarShortcut.CALENDAR -> T.arr.calendarTitle
        SidebarShortcut.MEDIA_MANAGER -> T.arr.mediaManager
        SidebarShortcut.REQUESTS -> T.seerr.requestsTitle
        SidebarShortcut.SERVER_HEALTH -> T.serverHealth.title
    }

    private fun enumOptionLabel(key: String, stored: String): String = when (key) {
        AppSettings.startupSection.key ->
            StartupSection.entries.firstOrNull { camelName(it) == stored }?.let { NavigationTabs.startupOf(it).label }
        AppSettings.visualEffects.key -> when (stored) {
            "auto" -> T.settings.visualEffectsAuto
            "full" -> T.settings.visualEffectsFull
            "reduced" -> T.settings.visualEffectsReduced
            else -> null
        }
        AppSettings.tvKeyboard.key -> TvKeyboardMode.entries.firstOrNull { it.name == stored }?.let {
            if (it == TvKeyboardMode.IN_APP) "In-app" else "System"
        }
        AppSettings.themeMode.key ->
            ThemeMode.entries.firstOrNull { it.name.lowercase() == stored }?.let(::themeLabel)
        AppSettings.viewMode.key -> when (stored) {
            "grid" -> T.settings.gridView
            "list" -> T.settings.listView
            else -> null
        }
        AppSettings.gridSpacing.key -> when (stored) {
            "tight" -> T.settings.gridSpacingTight
            "normal" -> T.settings.gridSpacingNormal
            "spacious" -> T.settings.gridSpacingSpacious
            else -> null
        }
        AppSettings.sidebarPosition.key -> when (stored) {
            "top" -> T.settings.sidebarPositionTop
            "center" -> T.settings.sidebarPositionCenter
            else -> null
        }
        AppSettings.episodePosterMode.key ->
            EpisodePosterMode.entries.firstOrNull { camelName(it) == stored }?.let {
                when (it) {
                    EpisodePosterMode.SERIES_POSTER -> T.settings.seriesPoster
                    EpisodePosterMode.SEASON_POSTER -> T.settings.seasonPoster
                    EpisodePosterMode.EPISODE_THUMBNAIL -> T.settings.episodeThumbnail
                }
            }
        AppSettings.continueWatchingAction.key -> when (stored) {
            "play" -> T.settings.continueWatchingPlay
            "details" -> T.settings.continueWatchingDetails
            else -> null
        }
        AppSettings.episodeAction.key -> when (stored) {
            "play" -> T.settings.episodePlay
            "details" -> T.settings.episodeDetails
            else -> null
        }
        AppSettings.hdrToneMapping.key -> when (stored) {
            "compositor" -> T.videoSettings.hdrToneMappingCompositor
            "player" -> T.videoSettings.hdrToneMappingPlayer
            else -> null
        }
        AppSettings.skipIntroMode.key, AppSettings.skipCreditsMode.key -> when (stored) {
            "off" -> T.settings.skipMarkerModeOff
            "button" -> T.settings.skipMarkerModeButton
            "auto" -> T.settings.skipMarkerModeAuto
            else -> null
        }
        AppSettings.dvConversionMode.key -> when (stored) {
            "auto" -> T.settings.dvConversionAuto
            "disabled" -> T.settings.dvConversionNative
            "dv81" -> T.settings.dvConversionDv81
            "hevcStrip" -> T.settings.dvConversionHevcStrip
            else -> null
        }
        AppSettings.hdrSdrConversion.key -> when (stored) {
            "auto" -> T.settings.hdrSdrConversionAuto
            "device" -> T.settings.hdrSdrConversionDevice
            "player" -> T.settings.hdrSdrConversionPlayer
            else -> null
        }
        AppSettings.defaultQualityPreset.key, AppSettings.cellularQualityPreset.key ->
            TranscodeQualityPreset.entries.firstOrNull { it.name.lowercase() == stored }?.let(::qualityLabel)
        AppSettings.musicQualityPreset.key ->
            AudioQualityPreset.entries.firstOrNull { it.name.lowercase() == stored }?.let(::musicQualityLabel)
        AppSettings.deinterlaceMode.key -> when (stored) {
            "off" -> T.settings.deinterlaceOff
            "video" -> T.settings.deinterlaceVideo
            "film" -> T.settings.deinterlaceFilm
            else -> null
        }
        AppSettings.specialsOrdering.key ->
            SpecialsOrdering.entries.firstOrNull { it.id == stored }?.let {
                when (it) {
                    SpecialsOrdering.RESPECT_SERVER -> T.settings.specialsOrderingServer
                    SpecialsOrdering.AIR_DATE -> T.settings.specialsOrderingAirDate
                    SpecialsOrdering.SPECIALS_LAST -> T.settings.specialsOrderingLast
                }
            }
        AppSettings.playbackSpeedScope.key, AppSettings.shaderPresetScope.key, AppSettings.boxFitScope.key,
        AppSettings.videoZoomScope.key, AppSettings.syncOffsetScope.key,
        -> PlayerSettingScope.entries.firstOrNull { it.name.lowercase() == stored }?.let(::scopeLabel)
        AppSettings.downmixStyle.key -> when (stored) {
            "standard" -> T.ambient.standard
            "dialogue_boost" -> T.ambient.dialogueBoost
            "surround_encoded" -> T.ambient.surroundEncoded
            else -> null
        }
        AppSettings.audioChannelLimit.key ->
            AudioChannels.entries.firstOrNull { camelName(it) == stored }?.let {
                when (it) {
                    AudioChannels.ORIGINAL -> T.settings.audioChannelLimitOriginal
                    AudioChannels.SURROUND_51 -> T.settings.audioChannelLimitSurround51
                    AudioChannels.STEREO -> T.settings.audioChannelLimitStereo
                }
            }
        AppSettings.subAssOverride.key -> when (stored) {
            "no" -> T.subtitlingStyling.overrideNo
            "yes" -> T.subtitlingStyling.overrideYes
            "scale" -> T.subtitlingStyling.overrideScale
            "force" -> T.subtitlingStyling.overrideForce
            "strip" -> T.subtitlingStyling.overrideStrip
            else -> null
        }
        AppSettings.subtitleRenderResolution.key -> when (stored) {
            "screen" -> T.subtitlingStyling.renderResolutionScreen
            "video" -> T.subtitlingStyling.renderResolutionVideo
            "threeQuarter" -> "¾"
            "half" -> "½"
            "third" -> "⅓"
            "quarter" -> "¼"
            else -> null
        }
        else -> if (key.startsWith("tracker_library_filter_mode_")) {
            when (stored) {
                "blacklist" -> T.services.libraryFilter.modeBlacklist
                "whitelist" -> T.services.libraryFilter.modeWhitelist
                else -> null
            }
        } else null
    } ?: humanizeIdentifier(stored)

    private fun copyFor(key: String): Pair<String, String?>? {
        tvCopy[key]?.let { return it }
        for (service in TrackerService.entries) {
            val name = TrackerServicesStore.name(service)
            when (key) {
                AppSettings.scrobble(service).key -> return "$name · ${T.services.scrobble}" to T.services.scrobbleDescription
                AppSettings.trackerFilterMode(service).key -> return "$name · ${T.services.libraryFilter.mode}" to null
                AppSettings.trackerFilterIds(service).key -> return "$name · ${T.services.libraryFilter.libraries}" to T.services.libraryFilter.title
            }
        }
        return null
    }

    private fun humanizeKey(key: String): String =
        key.split('_').filter { it.isNotBlank() }.joinToString(" ") { word ->
            when (word.lowercase()) {
                "tv" -> "TV"
                "ui" -> "UI"
                "hdr" -> "HDR"
                "sdr" -> "SDR"
                "dv" -> "Dolby Vision"
                "pip" -> "PiP"
                "ass" -> "ASS"
                "rpc" -> "RPC"
                "wifi" -> "Wi-Fi"
                "mpv" -> "mpv"
                "id", "ids" -> word.uppercase()
                else -> word.replaceFirstChar(Char::uppercase)
            }
        }

    private fun humanizeIdentifier(raw: String): String =
        raw.replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .replace('_', ' ')
            .replaceFirstChar(Char::uppercase)

    /** Titles and captions matching the TV settings pages' exact [T] references. */
    private val tvCopy: Map<String, Pair<String, String?>> get() = mapOf(
        // General & Hub
        AppSettings.appLocale.key to (T.settings.language to null),
        AppSettings.startupSection.key to (T.settings.startupSection to null),
        AppSettings.requireProfileSelectionOnOpen.key to (T.settings.requireProfileSelectionOnOpen to T.settings.requireProfileSelectionOnOpenDescription),
        AppSettings.forceTvMode.key to (T.settings.forceTvMode to T.settings.forceTvModeDescription),
        AppSettings.tvKeyboardSize.key to (T.settings.tvKeyboardSize to T.settings.tvKeyboardSizeDescription),
        AppSettings.tvKeyboard.key to ("TV keyboard" to "Choose the keyboard opened by TV text fields."),
        AppSettings.startInFullscreen.key to (T.settings.startInFullscreen to T.settings.startInFullscreenDescription),
        AppSettings.remoteControl.key to (T.settings.remoteControl to T.settings.remoteControlDescription),
        AppSettings.webUiEnabled.key to (T.settings.webConfiguration to T.settings.webConfigurationDescription),
        AppSettings.webUiLock.key to (T.settings.webConfigurationLock to null),
        AppSettings.remoteControlPort.key to (T.settings.remoteControlPort to T.settings.remoteControlPortDescription),
        AppSettings.remoteControlName.key to (T.settings.remoteControlName to null),
        AppSettings.enableDebugLogging.key to (T.settings.debugLogging to T.settings.debugLoggingDescription),
        AppSettings.autoCheckUpdatesOnStartup.key to (T.settings.autoCheckUpdatesOnStartup to T.settings.autoCheckUpdatesOnStartupDescription),
        AppSettings.enableDiscordRpc.key to (T.settings.discordRichPresence to T.settings.discordRichPresenceDescription),
        AppSettings.allowCasting.key to (T.cast.settings.allow to T.cast.settings.allowDescription),
        AppSettings.downloadClientsEnabled.key to (T.monitoring.enabled to T.monitoring.enabledDescription),
        AppSettings.tautulliActivityEnabled.key to (T.monitoring.streamingEnabled to T.monitoring.streamingEnabledDescription),
        AppSettings.downloadOnWifiOnly.key to (T.settings.downloadOnWifiOnly to T.settings.downloadOnWifiOnlyDescription),
        AppSettings.autoRemoveWatchedDownloads.key to (T.settings.autoRemoveWatchedDownloads to T.settings.autoRemoveWatchedDownloadsDescription),
        AppSettings.enableTraktWatchedSync.key to (T.trakt.watchedSync to T.trakt.watchedSyncDescription),
        AppSettings.voicePlay.key to (T.settings.voicePlay to T.settings.voicePlayDescription),

        // Appearance
        AppSettings.themeMode.key to (T.settings.theme to T.settingsSections.themeDescription),
        AppSettings.base16Scheme.key to (T.themeGallery.title to T.settingsSections.themeDescription),
        AppSettings.base16Accent.key to (T.themeGallery.accent to T.settingsSections.accentDescription),
        AppSettings.backgroundTexture.key to (T.settingsSections.pattern to T.settingsSections.patternDescription),
        AppSettings.cornerGlow.key to (T.themeGallery.glow to T.settingsSections.cornerGlowDescription),
        AppSettings.focusGlow.key to (T.settingsSections.focusGlow to T.settingsSections.focusGlowDescription),
        AppSettings.customThemePalette.key to (T.themeEditor.custom to null),
        AppSettings.visualEffects.key to (T.settings.visualEffects to null),
        AppSettings.viewMode.key to (T.settings.viewMode to null),
        AppSettings.libraryDensity.key to (T.settings.libraryDensity to T.settingsSections.densityDescription),
        AppSettings.gridSpacing.key to (T.settings.gridSpacing to T.settingsSections.spacingDescription),
        AppSettings.mergeDuplicateCopies.key to (T.settings.mergeDuplicateCopies to T.settings.mergeDuplicateCopiesDescription),
        AppSettings.episodePosterMode.key to (T.settings.episodePosterMode to null),
        AppSettings.showEpisodeNumberOnCards.key to (T.settings.showEpisodeNumberOnCards to T.settings.showEpisodeNumberOnCardsDescription),
        AppSettings.showSeasonPostersOnTabs.key to (T.settings.showSeasonPostersOnTabs to T.settings.showSeasonPostersOnTabsDescription),
        AppSettings.hideSpoilers.key to (T.settings.hideSpoilers to T.settings.hideSpoilersDescription),
        AppSettings.showWatchedIndicators.key to (T.settings.showWatchedIndicators to T.settings.showWatchedIndicatorsDescription),
        AppSettings.fullScreenDescriptions.key to (T.settings.fullScreenDescriptions to T.settings.fullScreenDescriptionsDescription),
        AppSettings.searchSeerr.key to (T.settings.searchSeerr to T.settings.searchSeerrDescription),
        AppSettings.seerrRequests.key to (T.settings.seerrRequests to T.settings.seerrRequestsDescription),
        AppSettings.streamingServices.key to (T.settings.streamingServices to T.settings.streamingServicesDescription),
        AppSettings.homeReadyToWatch.key to (T.settings.homeReadyToWatch to T.settings.homeReadyToWatchDescription),
        AppSettings.showOriginalTitles.key to (T.smartHome.originalTitles to T.smartHome.originalDescription),
        AppSettings.libraryQuickFilters.key to (T.smartHome.quickFilters to T.smartHome.quickDescription),
        AppSettings.tvFullCardLayout.key to (T.settings.tvFullCardLayout to T.settings.tvFullCardLayoutDescription),
        AppSettings.homeBecauseYouWatched.key to (T.smartHome.becauseSetting to T.smartHome.becauseDescription),
        AppSettings.homeTopRated.key to (T.smartHome.topRated to T.smartHome.topRatedDescription),
        AppSettings.homeMoreFromPerson.key to (T.smartHome.personSetting to T.smartHome.personDescription),
        // Fork: expose Free on Plex in settings search and metadata.
        AppSettings.homeFreePlex.key to (T.freePlex.setting to T.freePlex.description),
        AppSettings.homeFinishCollection.key to (T.smartHome.finishCollection to T.smartHome.collectionDescription),
        AppSettings.continueWatchingAction.key to (T.settings.continueWatchingAction to null),
        AppSettings.episodeAction.key to (T.settings.episodeAction to null),
        // Fork: expose Friends' activity in settings search and metadata.
        AppSettings.friendsActivity.key to (T.settings.friendsActivity to T.settings.friendsActivityDescription),
        AppSettings.useGlobalHubs.key to (T.settings.useGlobalHubs to T.settings.useGlobalHubsDescription),
        AppSettings.showServerNameOnHubs.key to (T.settings.showServerNameOnHubs to T.settings.showServerNameOnHubsDescription),
        AppSettings.homeBackdrop.key to (T.settings.homeBackdrop to T.settings.homeBackdropDescription),
        AppSettings.homeFocusInfo.key to (T.settings.homeFocusInfo to T.settings.homeFocusInfoDescription),
        AppSettings.homeTrailerPreviewSound.key to (T.settings.homeTrailerPreviewSound to T.settings.homeTrailerPreviewSoundDescription),
        AppSettings.homeTrailerPreviews.key to (T.settings.homeTrailerPreviews to T.settings.homeTrailerPreviewsDescription),
        AppSettings.homePreviewDelay.key to (T.settings.homePreviewDelay to T.settings.homePreviewDelayDescription),
        AppSettings.themeMusic.key to (T.settings.themeMusic to T.settings.themeMusicDescription),
        AppSettings.themeMusicVolume.key to (T.settings.themeMusicVolume to null),
        AppSettings.homeShortcuts.key to (T.settings.homeShortcuts to T.settings.homeShortcutsDescription),
        AppSettings.homeFocusInfoSize.key to (T.settings.homeFocusInfoSize to T.settingsSections.panelSizeDescription),
        AppSettings.homeFocusInfoTitleSize.key to (T.settings.homeFocusInfoTitleSize to T.settingsSections.panelTitleDescription),
        AppSettings.homeFocusInfoArtwork.key to (T.settings.homeFocusInfoArtwork to T.settings.homeFocusInfoArtworkDescription),
        AppSettings.homeCardSize.key to (T.settings.homeCardSize to T.settingsSections.homeCardDescription),
        AppSettings.downloadsInSidebar.key to (T.settingsSections.downloadsInSidebar to null),
        AppSettings.showExploreTab.key to (T.settings.showExploreTab to T.settings.showExploreTabDescription),
        // Fork: YouTube sidebar tab and public API instance URL.
        AppSettings.showYouTubeTab.key to (T.youtube.tabSetting to T.youtube.tabDescription),
        AppSettings.youTubeInstanceUrl.key to (T.youtube.instanceSetting to T.youtube.instanceDescription),
        AppSettings.alwaysKeepSidebarOpen.key to (T.settings.alwaysKeepSidebarOpen to T.settings.alwaysKeepSidebarOpenDescription),
        AppSettings.sidebarLibraries.key to (T.settings.sidebarLibraries to T.settings.sidebarLibrariesDescription),
        AppSettings.sidebarLibraryPins.key to (T.settings.sidebarLibraryPins to T.settings.sidebarLibraryPinsDescription),
        AppSettings.sidebarShortcuts.key to (T.settings.sidebarShortcuts to T.settings.sidebarShortcutsDescription),
        AppSettings.groupLibrariesByServer.key to (T.settings.groupLibrariesByServer to T.settings.groupLibrariesByServerDescription),
        AppSettings.showNavBarLabels.key to (T.settings.showNavBarLabels to T.settings.showNavBarLabelsDescription),
        AppSettings.showUnwatchedCount.key to (T.settings.showUnwatchedCount to T.settings.showUnwatchedCountDescription),
        AppSettings.sidebarPosition.key to (T.settings.sidebarPosition to null),
        AppSettings.textScaleSidebar.key to (T.settings.textScaleSidebar to T.settingsSections.textDescription),
        AppSettings.textScaleDescriptions.key to (T.settings.textScaleDescriptions to T.settingsSections.textDescription),
        AppSettings.textScaleCards.key to (T.settings.textScaleCards to T.settingsSections.textDescription),
        AppSettings.textScaleTitles.key to (T.sizes.titles to T.settingsSections.textDescription),
        AppSettings.textScaleHeaders.key to (T.sizes.headers to T.settingsSections.textDescription),
        AppSettings.textScaleMetadata.key to (T.sizes.metadata to T.settingsSections.textDescription),
        AppSettings.textScaleSettings.key to (T.sizes.settings to T.settingsSections.textDescription),
        AppSettings.collectionsOwnSection.key to (T.libraries.collectionsOwnSection to null),
        AppSettings.advancedSettings.key to (T.settings.advancedSettings to T.settings.advancedSettingsDescription),
        AppSettings.liveTvDefaultFavorites.key to (T.settings.liveTvDefaultFavorites to T.settings.liveTvDefaultFavoritesDescription),
        AppSettings.keyboardHotkeys.key to (T.settings.videoPlayerControls to T.settings.keyboardShortcutsDescription),

        // Video Playback & Audio
        AppSettings.enableHardwareDecoding.key to (T.settings.hardwareDecoding to T.settings.hardwareDecodingDescription),
        AppSettings.autoPip.key to (T.settings.autoPip to T.settings.autoPipDescription),
        AppSettings.matchContentFrameRate.key to (T.settings.matchContentFrameRate to T.settings.matchContentFrameRateDescription),
        AppSettings.matchContentResolution.key to (T.settings.matchContentResolution to T.settings.matchContentResolutionDescription),
        AppSettings.matchRefreshRate.key to (T.settings.matchRefreshRate to T.settings.matchRefreshRateDescription),
        AppSettings.matchDynamicRange.key to (T.settings.matchDynamicRange to T.settings.matchDynamicRangeDescription),
        AppSettings.displaySwitchDelay.key to (T.settings.displaySwitchDelay to T.settingsSections.displayDelayDescription),
        AppSettings.enableHdr.key to (T.videoSettings.hdr to null),
        AppSettings.hdrToneMapping.key to (T.videoSettings.hdrToneMapping to null),
        AppSettings.disableDolbyVision.key to (T.settings.disableDolbyVision to T.settings.disableDolbyVisionDescription),
        AppSettings.dvConversionMode.key to (T.settings.dvConversionMode to null),
        AppSettings.hdrSdrConversion.key to (T.settings.hdrSdrConversion to null),
        AppSettings.deinterlaceMode.key to (T.settings.deinterlace to null),
        AppSettings.audioPassthrough.key to (T.settings.audioPassthrough to T.settings.audioPassthroughDescription),
        AppSettings.nightMode.key to (T.ambient.nightMode to T.ambient.nightModeDescription),
        AppSettings.audioNormalization.key to (T.videoSettings.audioNormalization to T.settings.audioNormalizationDescription),
        AppSettings.audioChannelLimit.key to (T.settings.audioChannelLimit to T.settings.audioChannelLimitDescription),
        AppSettings.downmixStyle.key to (T.ambient.downmixStyle to T.ambient.downmixDescription),
        AppSettings.downmixCenterBoost.key to (T.settings.downmixCenterBoost to T.settingsSections.centerBoostDescription),
        AppSettings.audioDownmixNormalize.key to (T.settings.audioDownmixNormalize to T.settings.audioDownmixNormalizeDescription),
        AppSettings.maxVolume.key to (T.settings.maxVolume to T.settings.maxVolumeDescription),
        AppSettings.ambientScreensaverMinutes.key to (T.ambient.screensaver to T.ambient.screensaverDescription),
        AppSettings.defaultQualityPreset.key to (T.settings.defaultQualityTitle to null),
        AppSettings.cellularQualityPreset.key to (T.settings.cellularQualityTitle to null),
        AppSettings.directPlayCoveredQuality.key to (T.settings.directPlayCoveredQuality to T.settings.directPlayCoveredQualityDescription),
        AppSettings.musicQualityPreset.key to (T.settings.musicQualityTitle to null),
        AppSettings.seekTimeSmall.key to (T.settings.smallSkipDuration to null),
        AppSettings.seekTimeLarge.key to (T.settings.largeSkipDuration to null),
        AppSettings.rewindOnResume.key to (T.settings.rewindOnResume to null),
        AppSettings.sleepTimerDuration.key to (T.settings.defaultSleepTimer to null),
        AppSettings.audioSyncOffset.key to (T.videoSettings.audioSync to null),
        AppSettings.subtitleSyncOffset.key to (T.videoSettings.subtitleSync to null),
        AppSettings.stillWatchingEpisodes.key to ("Ask if still watching" to null),
        AppSettings.acceleratingSeek.key to ("Seek style" to null),
        AppSettings.autoPlayNextEpisode.key to (T.settings.autoPlayNextEpisode to T.settings.autoPlayNextEpisodeDescription),
        AppSettings.shuffleStartsFromBeginning.key to (T.settings.shuffleStartsFromBeginning to T.settings.shuffleStartsFromBeginningDescription),
        AppSettings.playNextCountdown.key to (T.settings.playNextCountdown to null),
        AppSettings.skipIntroMode.key to (T.settings.skipIntroMode to null),
        AppSettings.skipCreditsMode.key to (T.settings.skipCreditsMode to null),
        AppSettings.forceSkipMarkerFallback.key to (T.settings.forceSkipMarkerFallback to T.settings.forceSkipMarkerFallbackDescription),
        AppSettings.autoSkipDelay.key to (T.settings.autoSkipDelay to null),
        AppSettings.introPattern.key to (T.settings.introPattern to T.settings.introPatternDescription),
        AppSettings.creditsPattern.key to (T.settings.creditsPattern to T.settings.creditsPatternDescription),
        AppSettings.showPlaybackInfo.key to (T.player.info.show to T.settings.showPlaybackInfoDescription),
        AppSettings.autoHidePlaybackInfo.key to (T.settings.autoHidePlaybackInfo to T.settings.autoHidePlaybackInfoDescription),
        AppSettings.rememberTrackSelections.key to (T.settings.rememberTrackSelections to T.settings.rememberTrackSelectionsDescription),
        AppSettings.followServerTrackSelections.key to (T.settings.followServerTrackSelections to T.settings.followServerTrackSelectionsDescription),
        AppSettings.resumeMusicOnLaunch.key to (T.settings.resumeMusicOnLaunch to T.settings.resumeMusicOnLaunchDescription),
        AppSettings.showChapterMarkersOnTimeline.key to (T.settings.showChapterMarkersOnTimeline to T.settings.showChapterMarkersOnTimelineDescription),
        AppSettings.specialsOrdering.key to (T.settings.specialsOrdering to null),
        AppSettings.clickVideoTogglesPlayback.key to (T.settings.clickVideoTogglesPlayback to T.settings.clickVideoTogglesPlaybackDescription),
        AppSettings.exitFullscreenOnPlayerClose.key to (T.settings.exitFullscreenOnPlayerClose to T.settings.exitFullscreenOnPlayerCloseDescription),
        AppSettings.videoPlayerNavigationEnabled.key to (T.settings.videoPlayerNavigation to T.settings.videoPlayerNavigationDescription),
        AppSettings.gestureBrightnessSwipe.key to (T.settings.gestureBrightnessSwipe to T.settings.gestureBrightnessSwipeDescription),
        AppSettings.rememberBrightnessLevel.key to (T.settings.rememberBrightnessLevel to T.settings.rememberBrightnessLevelDescription),
        AppSettings.gestureVolumeSwipe.key to (T.settings.gestureVolumeSwipe to T.settings.gestureVolumeSwipeDescription),
        AppSettings.gesturePinchToZoom.key to (T.settings.gesturePinchToZoom to T.settings.gesturePinchToZoomDescription),
        AppSettings.defaultPlaybackSpeed.key to (T.videoSettings.playbackSpeed to null),
        AppSettings.defaultBoxFitMode.key to (T.settings.scopeAspectRatio to null),
        AppSettings.defaultVideoZoom.key to (T.videoSettings.zoom to null),
        AppSettings.globalShaderPreset.key to (T.player.options.shaders to null),
        AppSettings.playbackSpeedScope.key to (T.settings.scopePlaybackSpeed to null),
        AppSettings.shaderPresetScope.key to (T.settings.scopeShaderPreset to null),
        AppSettings.boxFitScope.key to (T.settings.scopeAspectRatio to null),
        AppSettings.videoZoomScope.key to (T.settings.scopeZoom to null),
        AppSettings.syncOffsetScope.key to (T.settings.scopeSyncOffsets to null),

        // Subtitle Styling
        AppSettings.subAssOverride.key to (T.subtitlingStyling.assOverride to null),
        AppSettings.subtitleRenderResolution.key to (T.subtitlingStyling.renderResolution to null),
        AppSettings.subtitleFontSize.key to (T.subtitlingStyling.fontSize to null),
        AppSettings.subtitleTextColor.key to (T.subtitlingStyling.textColor to null),
        AppSettings.subtitlePosition.key to (T.subtitlingStyling.position to null),
        AppSettings.subtitleUseMargins.key to (T.subtitlingStyling.useMargins to T.subtitlingStyling.useMarginsDescription),
        AppSettings.subtitleBold.key to (T.subtitlingStyling.bold to null),
        AppSettings.subtitleItalic.key to (T.subtitlingStyling.italic to null),
        AppSettings.subtitleBorderSize.key to (T.subtitlingStyling.borderSize to null),
        AppSettings.subtitleBorderColor.key to (T.subtitlingStyling.borderColor to null),
        AppSettings.subtitleBackgroundOpacity.key to (T.subtitlingStyling.backgroundOpacity to null),
        AppSettings.subtitleBackgroundColor.key to (T.subtitlingStyling.backgroundColor to null),
    )

    private val INT_KINDS = setOf(PrimitiveKind.BYTE, PrimitiveKind.SHORT, PrimitiveKind.INT, PrimitiveKind.LONG)
    private val FLOAT_KINDS = setOf(PrimitiveKind.FLOAT, PrimitiveKind.DOUBLE)
}
