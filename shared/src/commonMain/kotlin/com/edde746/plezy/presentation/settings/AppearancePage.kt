package com.edde746.plezy.presentation.settings

import com.edde746.plezy.data.settings.DeviceSetting
import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.model.EpisodePosterMode
import com.edde746.plezy.presentation.theme.AppTheme
import com.edde746.plezy.presentation.theme.Palette
import com.edde746.plezy.presentation.navigation.SidebarShortcut
import com.edde746.plezy.presentation.navigation.SidebarLayout
import com.edde746.plezy.presentation.navigation.SidebarLayoutItem
import com.edde746.plezy.presentation.navigation.SidebarLayoutKind
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.ContinueWatchingAction
import com.edde746.plezy.settings.EpisodeAction
import com.edde746.plezy.settings.GridSpacing
import com.edde746.plezy.settings.SidebarPosition
import com.edde746.plezy.settings.ViewMode
import com.edde746.plezy.settings.VisualEffects
import com.edde746.plezy.settings.TvKeyboardMode
import com.edde746.plezy.settings.ThemeMusicVolume
import com.edde746.plezy.strings.T
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/**
 * Settings → Appearance: Display (Theme, the App icon slot, Visual Effects on Android), Library &
 * Cards, Home Screen, Navigation and Live TV, each row shown where it applies.
 */
internal class AppearancePage(
    settings: DeviceSettingsRepository,
    private val session: SettingsSession,
    private val facts: StateFlow<SettingsFacts>,
    parentScope: CoroutineScope,
) : RowPageStore(settings, parentScope, { T.settings.appearance }) {
    private var unlocked = false
    private var hasCatalog = false
    private var hasPlex = false
    private var libraryChoices: List<com.edde746.plezy.presentation.home.LibraryShortcutUi> = emptyList()
    private var availableSidebarShortcuts: Set<SidebarShortcut> = emptySet()

    init {
        follow(facts) {}
        follow(session.perks) { unlocked = it.unlocked }
        follow(session.hasCatalog) { hasCatalog = it }
        follow(session.plexConnected) { hasPlex = it }
        follow(session.sidebarLibraryChoices) { libraryChoices = it }
        follow(session.availableSidebarShortcuts) { availableSidebarShortcuts = it }
        start(
            listOf(
                AppSettings.ambientScreensaverMinutes, AppSettings.themeMode, AppSettings.base16Scheme, AppSettings.base16Installed, AppSettings.base16Accent, AppSettings.backgroundTexture, AppSettings.cornerGlow, AppSettings.customThemePalette, AppSettings.visualEffects, AppSettings.tvKeyboard, AppSettings.viewMode,
                AppSettings.libraryDensity, AppSettings.gridSpacing, AppSettings.episodePosterMode, AppSettings.showEpisodeNumberOnCards,
                AppSettings.showSeasonPostersOnTabs, AppSettings.hideSpoilers, AppSettings.showWatchedIndicators, AppSettings.tvFullCardLayout,
                AppSettings.focusGlow, AppSettings.friendsActivity, AppSettings.mergeDuplicateCopies, AppSettings.continueWatchingAction,
                AppSettings.episodeAction, AppSettings.useGlobalHubs, AppSettings.showServerNameOnHubs, AppSettings.showExploreTab,
                AppSettings.alwaysKeepSidebarOpen, AppSettings.groupLibrariesByServer, AppSettings.showNavBarLabels,
                AppSettings.showUnwatchedCount, AppSettings.liveTvDefaultFavorites,
                AppSettings.homeBackdrop, AppSettings.homeTrailerPreviews, AppSettings.homePreviewDelay, AppSettings.themeMusic, AppSettings.themeMusicVolume, AppSettings.homeFocusInfo, AppSettings.sidebarLibraries, AppSettings.sidebarLibraryPins, AppSettings.sidebarLayout, AppSettings.downloadsInSidebar, AppSettings.mediaManagerSidebar,
                AppSettings.homeFocusInfoSize, AppSettings.homeFocusInfoArtwork, AppSettings.homeShortcuts, AppSettings.fullScreenDescriptions, AppSettings.searchSeerr, AppSettings.seerrRequests, AppSettings.streamingServices, AppSettings.homeReadyToWatch,
                AppSettings.homeFocusInfoTitleSize, AppSettings.homeCardSize,
                AppSettings.homeBecauseYouWatched, AppSettings.homeTopRated, AppSettings.homeMoreFromPerson, AppSettings.homeFinishCollection, AppSettings.showOriginalTitles, AppSettings.libraryQuickFilters,
                AppSettings.advancedSettings, AppSettings.voicePlay, AppSettings.sidebarPosition, AppSettings.textScaleSidebar,
                AppSettings.textScaleDescriptions, AppSettings.textScaleCards, AppSettings.sidebarShortcuts, AppSettings.surfaceCardSizes,
                AppSettings.textScaleTitles, AppSettings.textScaleHeaders, AppSettings.textScaleMetadata, AppSettings.textScaleSettings,
            ),
        )
    }

    /** Fork: a text size slider for [setting], in tens of percent across [AppSettings.TEXT_SCALE_RANGE]. */
    private fun textScale(rows: Rows, id: String, setting: DeviceSetting<Int>, title: String, icon: SettingIcon): SettingSliderRow {
        val range = AppSettings.TEXT_SCALE_RANGE
        val current = value(setting)
        return rows.slider(
            id, title, current.toDouble(), range.first.toDouble(), range.last.toDouble(),
            steps = (range.last - range.first) / 10 - 1, valueLabel = "$current%",
            startLabel = T.settings.textScaleSmaller, endLabel = T.settings.textScaleLarger, icon = icon,
        ) { write(setting, (kotlin.math.round(it / 10.0) * 10).toInt()) }
    }

    override fun build(rows: Rows): List<SettingsGroup> {
        val facts = facts.value
        val tv = facts.tv
        // Android, Windows and Linux draw poster cards, which space grids by their width and focus with a ring: no
        // glow, and grid spacing only for the TV rails. The stored values stay.
        val posterCards = facts.android || facts.windows || facts.linux
        // Fork: the fork's rows act in the Compose UI only (Android, Windows, Linux, and the JVM app on a Mac), not
        // in the iPhone, iPad and Apple TV app.
        val compose = !facts.ios
        val custom = value(AppSettings.customThemePalette)?.let(Palette::of)
        val theme = AppTheme.resolve(value(AppSettings.themeMode), custom, unlocked, tv).mode
        val display = listOfNotNull(
            // Fork: ambience is opt-in, with durations suited to a TV remote.
            if (compose) rows.choice("ambient_screensaver_minutes", AppSettings.ambientScreensaverMinutes, T.ambient.screensaver,
                listOf(0, 5, 10, 15, 30).map { Choice(it, it.toString(), if (it == 0) T.common.off else T.ambient.minutes(it.toString())) }, SettingIcon.SCHEDULE) else null,
            rows.page(THEME, T.settings.theme, null, SettingIcon.PALETTE, SettingsPageId.THEME, valueLabel = if (theme == com.edde746.plezy.settings.ThemeMode.BASE16) {
                val id = value(AppSettings.base16Scheme)
                (value(AppSettings.base16Installed) + com.edde746.plezy.presentation.theme.base16.Base16Bundled.schemes).firstOrNull { it.id == id }?.name ?: id
            } else themeLabel(theme)),
            if (compose) rows.choice("base16_accent", AppSettings.base16Accent, T.themeGallery.accent,
                listOf(Choice<String?>(null, "default", T.settingsSections.themeDefault)) + (8..15).map { slot ->
                    val key = "base0${slot.toString(16).uppercase()}"
                    Choice<String?>(key, key, key)
                }, SettingIcon.PALETTE) else null,
            if (compose) rows.choice("background_texture", AppSettings.backgroundTexture, T.settingsSections.pattern,
                listOf(Choice<String?>(null, "default", T.settingsSections.themeDefault)) + listOf(
                    "none" to T.themeGallery.none, "dots" to T.themeGallery.dots, "grid" to T.themeGallery.grid, "scanlines" to T.themeGallery.scanlines
                ).map { (id, label) -> Choice<String?>(id, id, label) }, SettingIcon.GRID) else null,
            if (compose) rows.toggle("corner_glow", AppSettings.cornerGlow, T.themeGallery.glow, T.settingsSections.cornerGlowDescription, SettingIcon.PALETTE) else null,
            if (compose && !facts.handheld) rows.toggle("focus_glow", AppSettings.focusGlow, T.settingsSections.focusGlow, T.settingsSections.focusGlowDescription, SettingIcon.PALETTE) else null,
            if (facts.appIconsSupported) rows.slot(APP_ICON, SettingSlot.APP_ICON) else null,
            if (compose) {
                rows.choice(
                    VISUAL_EFFECTS,
                    AppSettings.visualEffects,
                    T.settings.visualEffects,
                    choices(VisualEffects.entries, ::visualEffectsLabel) {
                        when (it) {
                            VisualEffects.AUTO -> T.settings.visualEffectsAutoDescription
                            VisualEffects.FULL -> null
                            VisualEffects.REDUCED -> T.settings.visualEffectsReducedDescription
                        }
                    },
                    SettingIcon.BLUR,
                )
            } else {
                null
            },
            if (facts.tv && compose) rows.choice(
                "tv_keyboard", AppSettings.tvKeyboard, "TV keyboard",
                listOf(
                    Choice<TvKeyboardMode?>(TvKeyboardMode.IN_APP, "IN_APP", "In-app"),
                    Choice<TvKeyboardMode?>(TvKeyboardMode.SYSTEM, "SYSTEM", "System"),
                ),
                SettingIcon.KEYBOARD,
                caption = "Choose the keyboard opened by TV text fields.",
                shown = AppSettings.tvKeyboardMode(value(AppSettings.tvKeyboard), com.edde746.plezy.model.FormFactor.TV),
            ) else null,
        )
        val density = value(AppSettings.libraryDensity)
        val library = listOfNotNull(
            // Fork: use the existing Library & Cards settings group.
            rows.toggle("merge_duplicate_copies", AppSettings.mergeDuplicateCopies, T.settings.mergeDuplicateCopies, T.settings.mergeDuplicateCopiesDescription, SettingIcon.VIDEO_LIBRARY),
            rows.choice(
                VIEW_MODE, AppSettings.viewMode, T.settings.viewMode,
                choices(ViewMode.entries, { if (it == ViewMode.GRID) T.settings.gridView else T.settings.listView }),
                SettingIcon.GRID,
            ),
            // Fork: library density and grid spacing are percentage/dp sliders in Sizes.
            rows.choice(
                EPISODE_POSTER_MODE, AppSettings.episodePosterMode, T.settings.episodePosterMode,
                choices(EpisodePosterMode.entries, ::episodePosterLabel), SettingIcon.IMAGE_ASPECT,
            ),
            rows.toggle(SHOW_EPISODE_NUMBER, AppSettings.showEpisodeNumberOnCards, T.settings.showEpisodeNumberOnCards, T.settings.showEpisodeNumberOnCardsDescription, SettingIcon.NUMBERS),
            if (tv) null else rows.toggle(SHOW_SEASON_POSTERS, AppSettings.showSeasonPostersOnTabs, T.settings.showSeasonPostersOnTabs, T.settings.showSeasonPostersOnTabsDescription, SettingIcon.IMAGE),
            rows.toggle(HIDE_SPOILERS, AppSettings.hideSpoilers, T.settings.hideSpoilers, T.settings.hideSpoilersDescription, SettingIcon.VISIBILITY_OFF),
            rows.toggle(SHOW_WATCHED_INDICATORS, AppSettings.showWatchedIndicators, T.settings.showWatchedIndicators, T.settings.showWatchedIndicatorsDescription, SettingIcon.CHECK),
            // Fork: More opens a detail page's description full screen (Compose UI only).
            if (compose) rows.toggle(FULL_SCREEN_DESCRIPTIONS, AppSettings.fullScreenDescriptions, T.settings.fullScreenDescriptions, T.settings.fullScreenDescriptionsDescription, SettingIcon.ARTICLE) else null,
            if (compose) rows.toggle(SEARCH_SEERR, AppSettings.searchSeerr, T.settings.searchSeerr, T.settings.searchSeerrDescription, SettingIcon.EXPLORE) else null,
            if (compose) rows.toggle(SEERR_REQUESTS, AppSettings.seerrRequests, T.settings.seerrRequests, T.settings.seerrRequestsDescription, SettingIcon.DOWNLOAD) else null,
            if (compose) streamingServicesRow(rows) else null,
            if (compose) rows.toggle(HOME_READY_TO_WATCH, AppSettings.homeReadyToWatch, T.settings.homeReadyToWatch, T.settings.homeReadyToWatchDescription, SettingIcon.CHECK_CIRCLE) else null,
            // Fork: shared by the focus panel and detail hero; quick filters belong to Libraries.
            if (compose) rows.toggle("show_original_titles", AppSettings.showOriginalTitles, T.smartHome.originalTitles, T.smartHome.originalDescription, SettingIcon.ARTICLE) else null,
            if (tv && compose) rows.toggle("library_quick_filters", AppSettings.libraryQuickFilters, T.smartHome.quickFilters, T.smartHome.quickDescription, SettingIcon.GRID) else null,
            if (tv) rows.toggle(TV_FULL_CARDS, AppSettings.tvFullCardLayout, T.settings.tvFullCardLayout, T.settings.tvFullCardLayoutDescription, SettingIcon.GRID) else null,
        )
        val home = listOfNotNull(
            // Fork: independent smart shelves can be hidden without fetching disabled rows.
            rows.toggle("home_because_you_watched", AppSettings.homeBecauseYouWatched, T.smartHome.becauseSetting, T.smartHome.becauseDescription, SettingIcon.HOME),
            rows.toggle("home_top_rated", AppSettings.homeTopRated, T.smartHome.topRated, T.smartHome.topRatedDescription, SettingIcon.HOME),
            rows.toggle("home_more_from_person", AppSettings.homeMoreFromPerson, T.smartHome.personSetting, T.smartHome.personDescription, SettingIcon.HOME),
            rows.toggle("home_finish_collection", AppSettings.homeFinishCollection, T.smartHome.finishCollection, T.smartHome.collectionDescription, SettingIcon.HOME),
            rows.choice(
                CONTINUE_WATCHING_ACTION, AppSettings.continueWatchingAction, T.settings.continueWatchingAction,
                choices(ContinueWatchingAction.entries, { if (it == ContinueWatchingAction.PLAY) T.settings.continueWatchingPlay else T.settings.continueWatchingDetails }),
                SettingIcon.PLAY_ARROW,
            ),
            rows.choice(
                EPISODE_ACTION, AppSettings.episodeAction, T.settings.episodeAction,
                choices(EpisodeAction.entries, { if (it == EpisodeAction.PLAY) T.settings.episodePlay else T.settings.episodeDetails }),
                SettingIcon.PLAY_ARROW,
            ),
            // Fork: the preference is explicit even while the production feed is unavailable.
            // Fork: hidden until a documented friends-activity feed exists; the toggle would do nothing.
            if (hasPlex && FRIENDS_FEED_AVAILABLE) rows.toggle("friends_activity", AppSettings.friendsActivity, T.settings.friendsActivity, T.settings.friendsActivityDescription, SettingIcon.GROUP) else null,
            rows.toggle(USE_GLOBAL_HUBS, AppSettings.useGlobalHubs, T.settings.useGlobalHubs, T.settings.useGlobalHubsDescription, SettingIcon.HOME),
            rows.toggle(SHOW_SERVER_NAME, AppSettings.showServerNameOnHubs, T.settings.showServerNameOnHubs, T.settings.showServerNameOnHubsDescription, SettingIcon.DNS),
            // Fork: Home's backdrop and focused-item panel, drawn on TV (and wide windows) by the Compose UI only.
            if (!facts.handheld && compose) rows.toggle(HOME_BACKDROP, AppSettings.homeBackdrop, T.settings.homeBackdrop, T.settings.homeBackdropDescription, SettingIcon.IMAGE) else null,
            if (!facts.handheld && compose) rows.toggle(HOME_FOCUS_INFO, AppSettings.homeFocusInfo, T.settings.homeFocusInfo, T.settings.homeFocusInfoDescription, SettingIcon.INFO) else null,
            // Fork: native previews are Android TV first; the delay exists only while opted in.
            if (facts.android && facts.tv) rows.toggle("home_trailer_previews", AppSettings.homeTrailerPreviews, T.settings.homeTrailerPreviews, T.settings.homeTrailerPreviewsDescription, SettingIcon.VIDEO_LIBRARY) else null,
            if (facts.android && facts.tv && value(AppSettings.homeTrailerPreviews)) rows.choice(
                "home_preview_delay", AppSettings.homePreviewDelay, T.settings.homePreviewDelay,
                listOf(2, 3, 5).map { Choice(it, it.toString(), T.settings.secondsUnit(it.toString())) }, SettingIcon.INFO,
                caption = T.settings.homePreviewDelayDescription,
            ) else null,
            if (facts.tv) rows.toggle("theme_music", AppSettings.themeMusic, T.settings.themeMusic, T.settings.themeMusicDescription, SettingIcon.MUSIC) else null,
            if (facts.tv && value(AppSettings.themeMusic)) rows.choice(
                "theme_music_volume", AppSettings.themeMusicVolume, T.settings.themeMusicVolume,
                choices(ThemeMusicVolume.entries, { when (it) {
                    ThemeMusicVolume.LOW -> T.settings.themeMusicVolumeLow
                    ThemeMusicVolume.MEDIUM -> T.settings.themeMusicVolumeMedium
                    ThemeMusicVolume.HIGH -> T.settings.themeMusicVolumeHigh
                } }), SettingIcon.VOLUME,
            ) else null,
            // Fork: Home card size is set as a percentage in Sizes (Home Screen · Posters / Landscape), like every other size.
            if (compose) rows.toggle(HOME_SHORTCUTS, AppSettings.homeShortcuts, T.settings.homeShortcuts, T.settings.homeShortcutsDescription, SettingIcon.VIDEO_LIBRARY) else null,
            // Fork: the panel's size and artwork, while it shows.
            if (!facts.handheld && compose) {
                val size = value(AppSettings.homeFocusInfoSize)
                val range = AppSettings.FOCUS_INFO_SIZE_RANGE
                rows.slider(
                    HOME_FOCUS_INFO_SIZE, T.settings.homeFocusInfoSize, size.toDouble(), range.first.toDouble(), range.last.toDouble(),
                    steps = (range.last - range.first) / 5 - 1, valueLabel = "$size%",
                    startLabel = T.settings.homeFocusInfoSizeSmaller, endLabel = T.settings.homeFocusInfoSizeLarger, icon = SettingIcon.ASPECT,
                ) { write(AppSettings.homeFocusInfoSize, (kotlin.math.round(it / 5.0) * 5).toInt()) }
            } else {
                null
            },
            if (!facts.handheld && compose) {
                val size = value(AppSettings.homeFocusInfoTitleSize)
                val range = AppSettings.FOCUS_INFO_TITLE_SIZE_RANGE
                rows.slider(
                    HOME_FOCUS_INFO_TITLE_SIZE, T.settings.homeFocusInfoTitleSize, size.toDouble(), range.first.toDouble(), range.last.toDouble(),
                    steps = (range.last - range.first) / 10 - 1, valueLabel = "$size%",
                    startLabel = T.settings.textScaleSmaller, endLabel = T.settings.textScaleLarger, icon = SettingIcon.FONT,
                ) { write(AppSettings.homeFocusInfoTitleSize, (kotlin.math.round(it / 10.0) * 10).toInt()) }
            } else {
                null
            },
            if (!facts.handheld && compose) {
                rows.toggle(HOME_FOCUS_INFO_ARTWORK, AppSettings.homeFocusInfoArtwork, T.settings.homeFocusInfoArtwork, T.settings.homeFocusInfoArtworkDescription, SettingIcon.IMAGE)
            } else {
                null
            },
        )
        val sideNavigation = !facts.handheld
        val navigation = listOfNotNull(
            rows.toggle("downloads_in_sidebar", sidebarVisible(SidebarLayout.DOWNLOADS), T.settingsSections.downloadsInSidebar, null, SettingIcon.DOWNLOAD) { setSidebarVisible(SidebarLayout.DOWNLOADS, it) },
            if (compose || hasCatalog) rows.toggle(SHOW_EXPLORE_TAB, sidebarVisible(SidebarLayout.EXPLORE), T.settings.showExploreTab, T.settings.showExploreTabDescription, SettingIcon.EXPLORE) { setSidebarVisible(SidebarLayout.EXPLORE, it) } else null,
            if (facts.keepSidebarOpenSupported) rows.toggle(ALWAYS_KEEP_SIDEBAR_OPEN, AppSettings.alwaysKeepSidebarOpen, T.settings.alwaysKeepSidebarOpen, T.settings.alwaysKeepSidebarOpenDescription, SettingIcon.NAVIGATION) else null,
            // Existing TV controls now edit the shared layout rather than their retired setting keys.
            if (facts.tv && facts.android) rows.toggle(SIDEBAR_LIBRARIES, sidebarLayout().any { it.kind == SidebarLayoutKind.LIBRARY && it.visible }, T.settings.sidebarLibraries, T.settings.sidebarLibrariesDescription, SettingIcon.VIDEO_LIBRARY) { visible ->
                write(AppSettings.sidebarLayout, sidebarLayout().map { if (it.kind == SidebarLayoutKind.LIBRARY) it.copy(visible = visible) else it })
            } else null,
            if (facts.tv && facts.android) sidebarPinsRow(rows) else null,
            if (sideNavigation) rows.toggle(GROUP_LIBRARIES_BY_SERVER, AppSettings.groupLibrariesByServer, T.settings.groupLibrariesByServer, T.settings.groupLibrariesByServerDescription, SettingIcon.LAYERS) else null,
            if (facts.navBarLabelsSupported) rows.toggle(SHOW_NAV_BAR_LABELS, AppSettings.showNavBarLabels, T.settings.showNavBarLabels, T.settings.showNavBarLabelsDescription, SettingIcon.LABEL) else null,
            rows.toggle(SHOW_UNWATCHED_COUNT, AppSettings.showUnwatchedCount, T.settings.showUnwatchedCount, T.settings.showUnwatchedCountDescription, SettingIcon.NUMBERS),
        )
        val sidebar = if (!compose) emptyList() else listOf(sidebarShortcutsRow(rows))
        // Fork: task sections filter advanced rows; legacy routes keep every supported row available.
        val textAndLayout = if (!compose) {
            emptyList()
        } else {
            listOfNotNull(
                if (facts.tv && facts.android) {
                    rows.choice(
                        SIDEBAR_POSITION, AppSettings.sidebarPosition, T.settings.sidebarPosition,
                        choices(SidebarPosition.entries, { if (it == SidebarPosition.TOP) T.settings.sidebarPositionTop else T.settings.sidebarPositionCenter }),
                        SettingIcon.NAVIGATION,
                    )
                } else {
                    null
                },
                if (sideNavigation) textScale(rows, TEXT_SCALE_SIDEBAR, AppSettings.textScaleSidebar, T.settings.textScaleSidebar, SettingIcon.NAVIGATION) else null,
                run {
                    val current = AppSettings.descriptionScale(value(AppSettings.textScaleDescriptions), tv)
                    val range = AppSettings.TEXT_SCALE_RANGE
                    rows.slider(TEXT_SCALE_DESCRIPTIONS, T.settings.textScaleDescriptions, current.toDouble(), range.first.toDouble(), range.last.toDouble(),
                        steps = (range.last - range.first) / 10 - 1, valueLabel = "$current%", startLabel = T.settings.textScaleSmaller, endLabel = T.settings.textScaleLarger, icon = SettingIcon.ARTICLE) {
                        write(AppSettings.textScaleDescriptions, (kotlin.math.round(it / 10.0) * 10).toInt())
                    }
                },
                textScale(rows, TEXT_SCALE_CARDS, AppSettings.textScaleCards, T.settings.textScaleCards, SettingIcon.FONT),
            )
        }
        val sizes = if (!compose) emptyList() else buildList {
            val stored = value(AppSettings.surfaceCardSizes)
            val surfaces = listOf("home" to T.settings.homeScreen, "library" to T.settings.libraryAndCards,
                "explore" to T.explore.title, "seerr" to T.arr.mediaManager, "search" to T.common.search)
            for ((surface, title) in surfaces) for ((shape, label) in listOf("poster" to T.sizes.posters, "landscape" to T.sizes.landscape)) {
                val key = "$surface.$shape"
                val current = stored[key] ?: 100
                // Fork: Home's and Library's rows sit under their own subheader, so the label alone names them.
                add(rows.slider("size/$key", if (surface == "home" || surface == "library") label else T.sizes.surface(title, label), current.toDouble(), 75.0, 150.0,
                    steps = 14, valueLabel = "$current%", startLabel = T.settings.textScaleSmaller, endLabel = T.settings.textScaleLarger, icon = SettingIcon.GRID) {
                    val next = (kotlin.math.round(it / 5.0) * 5).toInt().coerceIn(75, 150)
                    write(AppSettings.surfaceCardSizes, value(AppSettings.surfaceCardSizes) + (key to next))
                })
            }
            // Fork: density as a percentage, higher = more cards per row; the gap between cards in dp.
            val density = stored["library.density"] ?: 100
            add(rows.slider("size/library.density", T.settings.libraryDensity, density.toDouble(), 50.0, 200.0,
                steps = 14, valueLabel = "$density%", startLabel = T.sizes.fewerCards, endLabel = T.sizes.moreCards, icon = SettingIcon.VIEW_LIST) {
                val next = (kotlin.math.round(it / 10.0) * 10).toInt().coerceIn(50, 200)
                write(AppSettings.surfaceCardSizes, value(AppSettings.surfaceCardSizes) + ("library.density" to next))
            })
            val gap = stored["grid.gap"] ?: com.edde746.plezy.presentation.layout.GridLayout.defaultGap(value(AppSettings.gridSpacing) ?: AppSettings.defaultGridSpacing(tv))
            add(rows.slider("size/grid.gap", T.settings.gridSpacing, gap.toDouble(), 0.0, 32.0,
                steps = 15, valueLabel = T.sizes.gap(gap.toString()), startLabel = T.sizes.tighter, endLabel = T.sizes.roomier, icon = SettingIcon.SPACING) {
                val next = (kotlin.math.round(it / 2.0) * 2).toInt().coerceIn(0, 32)
                write(AppSettings.surfaceCardSizes, value(AppSettings.surfaceCardSizes) + ("grid.gap" to next))
            })
            add(textScale(rows, "text_scale_titles", AppSettings.textScaleTitles, T.sizes.titles, SettingIcon.FONT))
            add(textScale(rows, "text_scale_headers", AppSettings.textScaleHeaders, T.sizes.headers, SettingIcon.FONT))
            add(textScale(rows, "text_scale_metadata", AppSettings.textScaleMetadata, T.sizes.metadata, SettingIcon.FONT))
            add(textScale(rows, "text_scale_settings", AppSettings.textScaleSettings, T.sizes.settings, SettingIcon.FONT))
        }
        val advancedRows = listOfNotNull(
            if (compose) rows.toggle(ADVANCED_SETTINGS, AppSettings.advancedSettings, T.settings.advancedSettings, T.settings.advancedSettingsDescription, SettingIcon.TUNE) else null,
            if (facts.android) rows.toggle(VOICE_PLAY, AppSettings.voicePlay, T.settings.voicePlay, T.settings.voicePlayDescription, SettingIcon.VOICE) else null,
        )
        val liveTv = listOf(
            rows.toggle(LIVE_TV_DEFAULT_FAVORITES, AppSettings.liveTvDefaultFavorites, T.settings.liveTvDefaultFavorites, T.settings.liveTvDefaultFavoritesDescription, SettingIcon.LIVE_TV),
        )
        return listOf(
            SettingsGroup("display", T.settings.display, display),
            // Fork: every size control, Home's included, sits in Sizes with its live preview.
            // Fork: Home's sizes together first, then the rest of the cards, then text.
            SettingsGroup("sizes", T.sizes.homeHeader, sizes.filter { it.id.startsWith("size/home.") } + home.filter { it.id in HOME_SIZE_ROWS }),
            SettingsGroup("sizes_library", T.sizes.libraryHeader, sizes.filter { it.id.startsWith("size/library.") || it.id == "size/grid.gap" }),
            SettingsGroup("sizes_other", T.sizes.otherHeader, sizes.filter { it.id.startsWith("size/explore.") || it.id.startsWith("size/seerr.") || it.id.startsWith("size/search.") }),
            SettingsGroup("sizes_text", T.sizes.textHeader, textAndLayout.filter { it.id.startsWith("text_scale_") }),
            SettingsGroup("library", T.settings.libraryAndCards, library),
            SettingsGroup("home", T.settings.homeScreen, home.filterNot { it.id in HOME_SIZE_ROWS }),
            SettingsGroup("navigation", T.settings.navigation, navigation),
            SettingsGroup("sidebar", T.settings.sidebar, sidebar),
            SettingsGroup("live_tv", T.settings.liveTv, liveTv),
            SettingsGroup("text_layout", T.settings.textAndLayout, textAndLayout.filterNot { it.id.startsWith("text_scale_") }),
            SettingsGroup("advanced", T.settings.advanced, advancedRows),
        )
    }

    /** Fork: the streaming services Explore's Seerr source shows a movie row and a show row for. */
    private fun streamingServicesRow(rows: Rows): SettingChecklistRow {
        val chosen = value(AppSettings.streamingServices)
        val options = com.edde746.plezy.catalog.seerr.StreamingServices.ALL.map { SettingCheckOption(it.id.toString(), it.name, checked = it.id.toString() in chosen) }
        val label = options.filter { it.checked }.joinToString(", ") { it.label }.ifEmpty { T.settings.streamingServicesNone }
        return rows.checklist(STREAMING_SERVICES, T.settings.streamingServices, label, T.settings.streamingServicesDescription, options, SettingIcon.TV) { checked ->
            write(AppSettings.streamingServices, checked)
        }
    }

    /**
     * Fork: which libraries the sidebar shortcuts to: all checked means every visible one (nothing stored, so new
     * libraries join); none checked turns the sidebar's libraries off. Every library stays in Libraries.
     */
    private fun sidebarPinsRow(rows: Rows): SettingChecklistRow {
        val layout = sidebarLayout()
        val pins = layout.filter { it.kind == SidebarLayoutKind.LIBRARY && it.visible }.mapNotNull { SidebarLayout.libraryKey(it.id) }.toSet()
        val showsAll = libraryChoices.isNotEmpty() && libraryChoices.all { it.globalKey in pins }
        // Stored pins lead the checklist as well as the sidebar, so the sheet's D-pad arrows reorder what the user sees.
        val orderedChoices = if (pins.isEmpty()) libraryChoices else pins.mapNotNull { key -> libraryChoices.firstOrNull { it.globalKey == key } } + libraryChoices.filter { it.globalKey !in pins }
        val options = orderedChoices.map { library ->
            SettingCheckOption(library.globalKey, library.title, checked = showsAll || library.globalKey in pins, subtitle = library.serverName)
        }
        val shown = options.filter { it.checked }
        val label = if (showsAll) T.settings.sidebarLibraryPinsAll else shown.joinToString(", ") { it.label }
        return rows.checklist(SIDEBAR_LIBRARY_PINS, T.settings.sidebarLibraryPins, label, T.settings.sidebarLibraryPinsDescription, options, SettingIcon.VIDEO_LIBRARY) { checked ->
            when {
                checked.isEmpty() -> {
                    write(AppSettings.sidebarLayout, layout.map { if (it.kind == SidebarLayoutKind.LIBRARY) it.copy(visible = false) else it })
                }
                // Keep an explicit full list after the user changes its order. An empty value remains the untouched
                // "show every new library" default.
                else -> write(AppSettings.sidebarLayout, layout.map { item ->
                    val key = SidebarLayout.libraryKey(item.id)
                    if (key != null) item.copy(visible = key in checked) else item
                })
            }
        }
    }

    /** Fork: each connected optional service has a Pin to sidebar switch; list order is the rail order. */
    private fun sidebarShortcutsRow(rows: Rows): SettingChecklistRow {
        val layout = sidebarLayout()
        val stored = layout.filter { it.kind == SidebarLayoutKind.SHORTCUT && it.visible }.mapNotNull { SidebarLayout.shortcut(it.id)?.name }
        val available = SidebarShortcut.entries.filter { it in availableSidebarShortcuts }
        val options = (stored.mapNotNull(SidebarShortcut::fromId).filter { it in available } + available.filter { it.name !in stored }).distinct().map { shortcut ->
            SettingCheckOption(shortcut.name, shortcutLabel(shortcut), checked = shortcut.name in stored)
        }
        val label = options.filter { it.checked }.joinToString(", ") { it.label }.ifEmpty { T.settings.sidebarNone }
        return rows.checklist(SIDEBAR_SHORTCUTS, T.settings.sidebarShortcuts, label, T.settings.sidebarShortcutsDescription, options, SettingIcon.NAVIGATION) { checked ->
            write(AppSettings.sidebarLayout, layout.map { item ->
                val shortcut = SidebarLayout.shortcut(item.id)
                if (shortcut != null) item.copy(visible = shortcut.name in checked) else item
            })
        }
    }

    private fun sidebarLayout(): List<SidebarLayoutItem> {
        val saved = value(AppSettings.sidebarLayout)
        if (saved.isNotEmpty()) return saved
        val keys = (value(AppSettings.sidebarLibraryPins) + libraryChoices.map { it.globalKey }).distinct()
        return SidebarLayout.legacy(keys, value(AppSettings.sidebarShortcuts), value(AppSettings.showExploreTab), value(AppSettings.downloadsInSidebar) != false, value(AppSettings.mediaManagerSidebar))
            .map { item -> if (item.kind == SidebarLayoutKind.LIBRARY && !value(AppSettings.sidebarLibraries)) item.copy(visible = false) else item }
    }

    private fun sidebarVisible(id: String): Boolean = sidebarLayout().firstOrNull { it.id == id }?.visible ?: true

    private fun setSidebarVisible(id: String, visible: Boolean) = write(AppSettings.sidebarLayout, sidebarLayout().map { if (it.id == id) it.copy(visible = visible) else it })

    private fun shortcutLabel(shortcut: SidebarShortcut): String = when (shortcut) {
        SidebarShortcut.CALENDAR -> T.arr.calendarTitle
        SidebarShortcut.MEDIA_MANAGER -> T.arr.mediaManager
        SidebarShortcut.REQUESTS -> T.seerr.requestsTitle
        SidebarShortcut.SERVER_HEALTH -> T.serverHealth.title
    }

    companion object {
        val HOME_SIZE_ROWS = setOf("home_card_size", "home_focus_info_size", "home_focus_info_title_size")
        const val THEME = "theme"
        const val APP_ICON = "app_icon"
        const val VISUAL_EFFECTS = "visual_effects"
        const val VIEW_MODE = "view_mode"
        const val LIBRARY_DENSITY = "library_density"
        const val GRID_SPACING = "grid_spacing"
        const val EPISODE_POSTER_MODE = "episode_poster_mode"
        const val SHOW_EPISODE_NUMBER = "show_episode_number_on_cards"
        const val SHOW_SEASON_POSTERS = "show_season_posters_on_tabs"
        const val HIDE_SPOILERS = "hide_spoilers"
        const val SHOW_WATCHED_INDICATORS = "show_watched_indicators"
        const val TV_FULL_CARDS = "tv_full_card_layout"
        const val CONTINUE_WATCHING_ACTION = "continue_watching_action"
        const val EPISODE_ACTION = "episode_action"
        const val USE_GLOBAL_HUBS = "use_global_hubs"
        const val SHOW_SERVER_NAME = "show_server_name_on_hubs"
        const val HOME_BACKDROP = "home_backdrop"
        const val HOME_FOCUS_INFO = "home_focus_info"
        const val SIDEBAR_LIBRARIES = "sidebar_libraries"
        const val SIDEBAR_LIBRARY_PINS = "sidebar_library_pins"
        const val SIDEBAR_SHORTCUTS = "sidebar_shortcuts"
        const val STREAMING_SERVICES = "streaming_services"
        const val SHOW_EXPLORE_TAB = "show_explore_tab"
        const val ALWAYS_KEEP_SIDEBAR_OPEN = "always_keep_sidebar_open"
        const val GROUP_LIBRARIES_BY_SERVER = "group_libraries_by_server"
        const val ADVANCED_SETTINGS = "advanced_settings"
        const val VOICE_PLAY = "voice_play"
        const val HOME_SHORTCUTS = "home_shortcuts"
        const val HOME_CARD_SIZE = "home_card_size"
        const val FULL_SCREEN_DESCRIPTIONS = "full_screen_descriptions"
        const val SEARCH_SEERR = "search_seerr"
        const val SEERR_REQUESTS = "seerr_requests"
        const val HOME_READY_TO_WATCH = "home_ready_to_watch"
        const val HOME_FOCUS_INFO_SIZE = "home_focus_info_size"
        const val HOME_FOCUS_INFO_TITLE_SIZE = "home_focus_info_title_size"
        const val HOME_FOCUS_INFO_ARTWORK = "home_focus_info_artwork"
        const val SIDEBAR_POSITION = "sidebar_position"
        const val TEXT_SCALE_SIDEBAR = "text_scale_sidebar"
        const val TEXT_SCALE_DESCRIPTIONS = "text_scale_descriptions"
        const val TEXT_SCALE_CARDS = "text_scale_cards"
        const val SHOW_NAV_BAR_LABELS = "show_nav_bar_labels"
        const val SHOW_UNWATCHED_COUNT = "show_unwatched_count"
        const val LIVE_TV_DEFAULT_FAVORITES = "live_tv_default_favorites"

        private fun visualEffectsLabel(effects: VisualEffects) = when (effects) {
            VisualEffects.AUTO -> T.settings.visualEffectsAuto
            VisualEffects.FULL -> T.settings.visualEffectsFull
            VisualEffects.REDUCED -> T.settings.visualEffectsReduced
        }

        private fun gridSpacingLabel(spacing: GridSpacing) = when (spacing) {
            GridSpacing.TIGHT -> T.settings.gridSpacingTight
            GridSpacing.NORMAL -> T.settings.gridSpacingNormal
            GridSpacing.SPACIOUS -> T.settings.gridSpacingSpacious
        }

        private fun episodePosterLabel(mode: EpisodePosterMode) = when (mode) {
            EpisodePosterMode.SERIES_POSTER -> T.settings.seriesPoster
            EpisodePosterMode.SEASON_POSTER -> T.settings.seasonPoster
            EpisodePosterMode.EPISODE_THUMBNAIL -> T.settings.episodeThumbnail
        }
    }
}

/** Fork: no verified Plex friends-activity feed yet (see PlexFriendsActivityFeed). */
private const val FRIENDS_FEED_AVAILABLE = false
