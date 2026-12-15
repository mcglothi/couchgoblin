package com.edde746.plezy.presentation.theme

import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.model.EpisodePosterMode
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.CustomThemePalette
import com.edde746.plezy.settings.GridSpacing
import com.edde746.plezy.settings.SidebarPosition
import com.edde746.plezy.settings.StartupSection
import com.edde746.plezy.presentation.theme.base16.*
import com.edde746.plezy.presentation.home.SmartHomeOptions
import com.edde746.plezy.settings.ThemeMode
import com.edde746.plezy.settings.ViewMode
import com.edde746.plezy.settings.VisualEffects
import com.edde746.plezy.settings.TvKeyboardMode
import com.edde746.plezy.settings.TvKeyboardSize
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The appearance and browsing settings ([AppSettings]) as stored ([observe], [read]); [Appearance.of] turns them into
 * what the UIs draw.
 */
data class AppearanceSettings(
    /** Null: never chosen, the device's default ([AppSettings.defaultThemeMode]). */
    val themeMode: ThemeMode? = null,
    val customThemePalette: CustomThemePalette? = null,
    /** The TV layout on any device. */
    val forceTvMode: Boolean = false,
    val tvKeyboard: TvKeyboardMode? = null,
    val tvKeyboardSize: TvKeyboardSize = TvKeyboardSize.COMPACT,
    val showNavBarLabels: Boolean = true,
    val alwaysKeepSidebarOpen: Boolean = false,
    val showExploreTab: Boolean = true,
    /** Fork: optional YouTube sidebar tab (default off). */
    val showYouTubeTab: Boolean = false,
    val startupSection: StartupSection = StartupSection.DISCOVER,
    /** Null: never chosen, the device's default ([AppSettings.defaultGridSpacing]). */
    val gridSpacing: GridSpacing? = null,
    /** 1 most compact to 5 most comfortable. */
    val libraryDensity: Int = 1,
    val viewMode: ViewMode = ViewMode.GRID,
    val episodePosterMode: EpisodePosterMode = EpisodePosterMode.EPISODE_THUMBNAIL,
    val tvFullCardLayout: Boolean = false,
    val focusGlow: Boolean = true,
    val showHeroSection: Boolean = true,
    val visualEffects: VisualEffects = VisualEffects.AUTO,
    /** Null: never chosen, the car's default ([AppSettings.automotiveUiScale]). */
    val automotiveUiScale: Double? = null,
    val homeBackdrop: Boolean = true,
    val homeFocusInfo: Boolean = true,
    val sidebarLibraries: Boolean = true,
    val sidebarPosition: SidebarPosition = SidebarPosition.TOP,
    val textScaleSidebar: Int = 110,
    val textScaleDescriptions: Int? = null,
    val textScaleCards: Int = 100,
    val homeFocusInfoSize: Int = 100,
    val homeFocusInfoArtwork: Boolean = true,
    val homeShortcuts: Boolean = false,
    val fullScreenDescriptions: Boolean = false,
    val homeFocusInfoTitleSize: Int = 100,
    val homeCardSize: Int = 3,
    /** Fork: Stored Base16 selection and app frame decorations. */
    val base16Scheme: String = "plezy-amber",
    val base16Accent: String? = null,
    val base16Installed: List<Base16Scheme> = emptyList(),
    val backgroundTexture: String? = null,
    val cornerGlow: Boolean = true,
    val surfaceCardSizes: Map<String, Int> = emptyMap(),
    val textScaleTitles: Int = 100,
    val textScaleHeaders: Int = 100,
    val textScaleMetadata: Int = 100,
    val textScaleSettings: Int = 100,
    /** Fork: optional original-title subtitles and TV quick-filter strip. */
    val showOriginalTitles: Boolean = true,
    val libraryQuickFilters: Boolean = true,
    /** Fork: share the existing settings query instead of adding observers on the playback path. */
    val smartHomeOptions: SmartHomeOptions = SmartHomeOptions(),
) {
    companion object {
        private val SETTINGS = listOf(
            AppSettings.themeMode, AppSettings.customThemePalette, AppSettings.forceTvMode, AppSettings.tvKeyboard, AppSettings.showNavBarLabels,
            AppSettings.alwaysKeepSidebarOpen, AppSettings.showExploreTab, AppSettings.startupSection, AppSettings.gridSpacing,
            AppSettings.libraryDensity, AppSettings.viewMode, AppSettings.episodePosterMode, AppSettings.tvFullCardLayout,
            AppSettings.focusGlow, AppSettings.showHeroSection, AppSettings.visualEffects, AppSettings.automotiveUiScale,
            AppSettings.homeBackdrop, AppSettings.homeFocusInfo, AppSettings.sidebarLibraries,
            AppSettings.sidebarPosition, AppSettings.textScaleSidebar, AppSettings.textScaleDescriptions, AppSettings.textScaleCards,
            AppSettings.homeFocusInfoSize, AppSettings.homeFocusInfoArtwork, AppSettings.homeShortcuts,
            AppSettings.fullScreenDescriptions, AppSettings.homeFocusInfoTitleSize,
            AppSettings.homeCardSize, AppSettings.base16Scheme, AppSettings.base16Accent, AppSettings.base16Installed,
            AppSettings.backgroundTexture, AppSettings.cornerGlow, AppSettings.surfaceCardSizes,
            AppSettings.textScaleTitles, AppSettings.textScaleHeaders, AppSettings.textScaleMetadata, AppSettings.textScaleSettings,
            AppSettings.showOriginalTitles, AppSettings.libraryQuickFilters,
            AppSettings.homeBecauseYouWatched, AppSettings.homeTopRated, AppSettings.homeMoreFromPerson, AppSettings.homeFinishCollection,
            AppSettings.tvKeyboardSize,
            AppSettings.showYouTubeTab,
        )

        /** The stored settings now and after every change. */
        fun observe(settings: DeviceSettingsRepository): Flow<AppearanceSettings> =
            settings.observe(SETTINGS).map { of(it) }

        /** The stored settings now: the first frame paints them, no default flashing first. */
        suspend fun read(settings: DeviceSettingsRepository): AppearanceSettings = of(settings.values(SETTINGS))

        private fun of(values: List<Any?>): AppearanceSettings = AppearanceSettings(
            themeMode = values[0] as ThemeMode?,
            customThemePalette = values[1] as CustomThemePalette?,
            forceTvMode = values[2] as Boolean,
            tvKeyboard = values[3] as TvKeyboardMode?,
            tvKeyboardSize = values[46] as TvKeyboardSize,
            showNavBarLabels = values[4] as Boolean,
            alwaysKeepSidebarOpen = values[5] as Boolean,
            showExploreTab = values[6] as Boolean,
            showYouTubeTab = values[47] as Boolean,
            startupSection = values[7] as StartupSection,
            gridSpacing = values[8] as GridSpacing?,
            libraryDensity = values[9] as Int,
            viewMode = values[10] as ViewMode,
            episodePosterMode = values[11] as EpisodePosterMode,
            tvFullCardLayout = values[12] as Boolean,
            focusGlow = values[13] as Boolean,
            showHeroSection = values[14] as Boolean,
            visualEffects = values[15] as VisualEffects,
            automotiveUiScale = values[16] as Double?,
            homeBackdrop = values[17] as Boolean,
            homeFocusInfo = values[18] as Boolean,
            sidebarLibraries = values[19] as Boolean,
            sidebarPosition = values[20] as SidebarPosition,
            textScaleSidebar = values[21] as Int,
            textScaleDescriptions = values[22] as Int?,
            textScaleCards = values[23] as Int,
            homeFocusInfoSize = values[24] as Int,
            homeFocusInfoArtwork = values[25] as Boolean,
            homeShortcuts = values[26] as Boolean,
            fullScreenDescriptions = values[27] as Boolean,
            homeFocusInfoTitleSize = values[28] as Int,
            homeCardSize = values[29] as Int,
            base16Scheme = values[30] as String,
            base16Accent = values[31] as String?,
            base16Installed = values[32] as List<Base16Scheme>,
            backgroundTexture = values[33] as String?,
            cornerGlow = values[34] as Boolean,
            surfaceCardSizes = values[35] as Map<String, Int>,
            textScaleTitles = values[36] as Int,
            textScaleHeaders = values[37] as Int,
            textScaleMetadata = values[38] as Int,
            textScaleSettings = values[39] as Int,
            showOriginalTitles = values[40] as Boolean,
            libraryQuickFilters = values[41] as Boolean,
            smartHomeOptions = SmartHomeOptions(values[42] as Boolean, values[43] as Boolean, values[44] as Boolean, values[45] as Boolean),
        )
    }
}

/**
 * What the UIs draw with ([of]): the theme, the effective form factor (a device in Force TV mode lays out as a TV), and
 * the card and layout settings with the device's defaults applied.
 */
data class Appearance(
    val theme: AppTheme,
    val formFactor: FormFactor,
    val gridSpacing: GridSpacing,
    val libraryDensity: Int,
    val viewMode: ViewMode,
    /** Episodes show their own 16:9 thumbnail, not their series' or season's poster. */
    val episodeThumbnails: Boolean,
    val tvFullCardLayout: Boolean,
    val focusGlow: Boolean,
    val showHeroSection: Boolean,
    val showNavBarLabels: Boolean,
    val alwaysKeepSidebarOpen: Boolean,
    /** The visual effects tier the user picked; Auto leaves it to the hardware (`ArtworkDisplay.of`). */
    val visualEffects: VisualEffects,
    /** A car's display (Android Automotive, [com.edde746.plezy.app.AppPlatform.automotive]): Now Playing's transport keeps its full size. */
    val automotive: Boolean,
    /**
     * How much larger the whole interface draws than the platform's own density: the car's display scale (1.35 unless
     * the user picked one, 1.0 to 2.0) on a head unit, 1 everywhere else whatever is stored.
     */
    val uiScale: Double,
    val homeBackdrop: Boolean = true,
    val homeFocusInfo: Boolean = true,
    val sidebarLibraries: Boolean = true,
    /** Fork: the TV sidebar's destinations start at the top instead of the middle. */
    val sidebarAtTop: Boolean = true,
    /** Fork: the text sizes of the sidebar, descriptions and cards, as factors of the theme's (1 upstream). */
    val textScales: TextScales = TextScales(),
    /** Fork: the focused-item panel's share of Home's height (0.25 to 0.65). */
    val homeFocusInfoSize: Float = 1f,
    /** Fork: the focused item's background picture, sharp, behind the panel. */
    val homeFocusInfoArtwork: Boolean = true,
    /** Fork: Home's shortcut chip row shows. */
    val homeShortcuts: Boolean = false,
    /** Fork: More opens a detail page's description full screen. */
    val fullScreenDescriptions: Boolean = false,
    /** Fork: the panel's logo or title size, as a factor (0.5 to 2). */
    val homeFocusInfoTitleSize: Float = 1f,
    /** Fork: the library density Home's rows size their cards by; null: [libraryDensity] (upstream). */
    val homeCardDensity: Int? = 3,
    /** Fork: Decorations drawn once in the app frame. */
    val backgroundTexture: String = "none",
    val cornerGlow: Boolean = true,
    /** Fork: Null lets transient scheme previews choose their own default texture. */
    val backgroundTextureOverride: String? = null,
    val surfaceCardSizes: Map<String, Int> = emptyMap(),
    /** Fork: display original titles and the TV-only quick-filter strip. */
    val showOriginalTitles: Boolean = true,
    val libraryQuickFilters: Boolean = true,
    /** Fork: resolved TV keyboard preference for text fields and Search. */
    val tvKeyboard: TvKeyboardMode = TvKeyboardMode.SYSTEM,
    val tvKeyboardSize: TvKeyboardSize = TvKeyboardSize.COMPACT,
) {
    val tv: Boolean get() = formFactor == FormFactor.TV

    companion object {
        /**
         * [settings] on a device of [detected] form factor, [automotive] on a car's display; Supporter themes paint only
         * while [supporterUnlocked]. Force TV mode makes a handheld or desktop a TV.
         */
        fun of(settings: AppearanceSettings, detected: FormFactor, supporterUnlocked: Boolean, automotive: Boolean = false): Appearance {
            val formFactor = if (settings.forceTvMode) FormFactor.TV else detected
            val tv = formFactor == FormFactor.TV
            return Appearance(
                theme = AppTheme.resolve(settings.themeMode, settings.customThemePalette?.let(Palette::of), supporterUnlocked, tv,
                    (Base16Bundled.schemes + settings.base16Installed).find { it.id == settings.base16Scheme } ?: Base16Defaults.PLEZY_AMBER,
                    settings.base16Accent?.let { slot ->
                        val scheme = (Base16Bundled.schemes + settings.base16Installed).find { it.id == settings.base16Scheme } ?: Base16Defaults.PLEZY_AMBER
                        if (slot.startsWith("base")) slot.removePrefix("base").toIntOrNull(16)?.takeIf { it in 8..15 }?.let { scheme.palette[it] }
                        else Palette.parseHex(slot)
                    }),
                backgroundTexture = settings.backgroundTexture ?: if (settings.base16Scheme.startsWith("docket")) "dots" else "none",
                cornerGlow = settings.cornerGlow,
                backgroundTextureOverride = settings.backgroundTexture,
                formFactor = formFactor,
                gridSpacing = settings.gridSpacing ?: AppSettings.defaultGridSpacing(tv),
                libraryDensity = settings.libraryDensity.coerceIn(1, 5),
                viewMode = settings.viewMode,
                episodeThumbnails = settings.episodePosterMode == EpisodePosterMode.EPISODE_THUMBNAIL,
                tvFullCardLayout = settings.tvFullCardLayout,
                focusGlow = settings.focusGlow,
                showHeroSection = settings.showHeroSection,
                showNavBarLabels = settings.showNavBarLabels,
                alwaysKeepSidebarOpen = settings.alwaysKeepSidebarOpen,
                visualEffects = settings.visualEffects,
                automotive = automotive,
                homeBackdrop = settings.homeBackdrop,
                homeFocusInfo = settings.homeFocusInfo,
                sidebarLibraries = settings.sidebarLibraries,
                homeFocusInfoSize = settings.homeFocusInfoSize / 100f,
                homeFocusInfoArtwork = settings.homeFocusInfoArtwork,
                homeShortcuts = settings.homeShortcuts,
                fullScreenDescriptions = settings.fullScreenDescriptions,
                homeFocusInfoTitleSize = settings.homeFocusInfoTitleSize / 100f,
                homeCardDensity = settings.homeCardSize.takeIf { it in 1..5 },
                sidebarAtTop = settings.sidebarPosition == SidebarPosition.TOP,
                surfaceCardSizes = settings.surfaceCardSizes,
                showOriginalTitles = settings.showOriginalTitles,
                libraryQuickFilters = settings.libraryQuickFilters,
                tvKeyboard = AppSettings.tvKeyboardMode(settings.tvKeyboard, formFactor),
                tvKeyboardSize = settings.tvKeyboardSize,
                textScales = TextScales(
                    titles = settings.textScaleTitles / 100f, headers = settings.textScaleHeaders / 100f,
                    metadata = settings.textScaleMetadata / 100f, settings = settings.textScaleSettings / 100f,
                    sidebar = settings.textScaleSidebar / 100f,
                    descriptions = AppSettings.descriptionScale(settings.textScaleDescriptions, tv) / 100f,
                    cards = settings.textScaleCards / 100f,
                ),
                uiScale = if (automotive) AppSettings.automotiveUiScale(settings.automotiveUiScale, isAutomotive = true) else 1.0,
            )
        }
    }
}

/** Fork: the text sizes of parts of the interface, as factors of the theme's ([Appearance.textScales]). */
data class TextScales(val sidebar: Float = 1f, val descriptions: Float = 1f, val cards: Float = 1f, val titles: Float = 1f, val headers: Float = 1f, val metadata: Float = 1f, val settings: Float = 1f)
