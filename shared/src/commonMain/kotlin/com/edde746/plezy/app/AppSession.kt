package com.edde746.plezy.app

import kotlinx.coroutines.sync.withLock

import com.edde746.plezy.links.PlayLinkFailure
import com.edde746.plezy.links.PlayTarget
import kotlin.time.Duration.Companion.days
import com.edde746.plezy.presentation.seerr.SeerrRequestsStore
import com.edde746.plezy.downloads.DownloadOfflineWatchItems
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.catalog.matching.CatalogLibraryMatcher
import com.edde746.plezy.catalog.matching.libraryCopyLookup
import com.edde746.plezy.catalog.CatalogItem
import com.edde746.plezy.catalog.CatalogSource
import com.edde746.plezy.catalog.CatalogSourceId
import com.edde746.plezy.catalog.FribbIndexSource
import com.edde746.plezy.catalog.anilist.AnilistCatalogSource
import com.edde746.plezy.catalog.mal.MalCatalogSource
import com.edde746.plezy.catalog.mdblist.MdblistCatalogSource
import com.edde746.plezy.catalog.plex.PlexCatalogSource
import com.edde746.plezy.catalog.seerr.SeerrCatalogSource
import com.edde746.plezy.catalog.simkl.SimklCatalogSource
import com.edde746.plezy.catalog.trakt.TraktCatalogSource
import com.edde746.plezy.model.MediaRatingSource
import com.edde746.plezy.presentation.explore.catalogSourceId
import com.edde746.plezy.jellyfin.JellyfinClient
import com.edde746.plezy.jellyfin.JellyfinConnection
import com.edde746.plezy.livetv.LiveTvLaunch
import com.edde746.plezy.livetv.LiveTvLaunchResult
import com.edde746.plezy.log.Log
import com.edde746.plezy.links.AppLinks
import com.edde746.plezy.links.DeepLink
import com.edde746.plezy.links.PlayLinkResolution
import com.edde746.plezy.links.PlayLinkResolver
import com.edde746.plezy.model.LibraryChangeEvent
import com.edde746.plezy.model.MediaHub
import com.edde746.plezy.model.copyIdentityKeys
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaKind
import com.edde746.plezy.model.AccountRef
import com.edde746.plezy.model.ServerId
import com.edde746.plezy.model.buildGlobalKey
import com.edde746.plezy.music.MusicPlaybackService
import com.edde746.plezy.music.ThemeMusicPlayer
import com.edde746.plezy.music.ThemeMusicSource
import com.edde746.plezy.music.MusicSessionStore
import com.edde746.plezy.music.MusicSourceResolver
import com.edde746.plezy.music.PlaybackMusicSourceResolver
import com.edde746.plezy.music.appleAudioOutput
import com.edde746.plezy.music.playTrackWithAlbumContext
import com.edde746.plezy.net.WebUrl
import com.edde746.plezy.playback.queue.PlayQueueLauncher
import com.edde746.plezy.playback.report.OfflineProgressQueue
import com.edde746.plezy.playback.report.reportExternalPlayback
import com.edde746.plezy.playback.players.ExternalLaunchOutcome
import com.edde746.plezy.playback.players.ExternalPlaybackEnded
import com.edde746.plezy.playback.players.ExternalPlayerService
import com.edde746.plezy.playback.session.PlayRequest
import com.edde746.plezy.playback.source.PlaybackServers
import com.edde746.plezy.playback.source.PlaybackSourceResolver
import com.edde746.plezy.backend.MediaBackend
import com.edde746.plezy.cast.CastReceiver
import com.edde746.plezy.cast.CastSender
import com.edde746.plezy.cast.CastPeerInfo
import com.edde746.plezy.cast.CastDiscovery
import com.edde746.plezy.cast.CastPlayback
import com.edde746.plezy.playback.source.fileUrl
import com.edde746.plezy.playback.source.playbackServers
import com.edde746.plezy.format.localToday
import com.edde746.plezy.plex.PlexClient
import com.edde746.plezy.plex.getVideoPlaybackData
import com.edde746.plezy.plex.tv.PlexDiscoverClient
import com.edde746.plezy.plex.tv.PlexDiscoverSession
import com.edde746.plezy.plex.tv.PlexAccountConnection
import com.edde746.plezy.plex.tv.PlexAccountPreferencesSource
import com.edde746.plezy.presentation.browse.CardOptions
import com.edde746.plezy.presentation.detail.CollectionStore
import com.edde746.plezy.presentation.detail.DetailDeps
import com.edde746.plezy.presentation.detail.MediaDetailStore
import com.edde746.plezy.presentation.detail.SectionLoad
import com.edde746.plezy.servers.childScope
import kotlinx.coroutines.flow.emptyFlow
import com.edde746.plezy.settings.json.MediaVersionPreferences
import com.edde746.plezy.presentation.ratings.RatingSheetStore
import com.edde746.plezy.presentation.detail.PersonStore
import com.edde746.plezy.presentation.search.SearchDeps
import com.edde746.plezy.presentation.search.SearchStore
import com.edde746.plezy.presentation.downloads.DownloadLocationModel
import com.edde746.plezy.presentation.downloads.DownloadsStore
import com.edde746.plezy.presentation.downloads.SyncRulesStore
import com.edde746.plezy.presentation.music.AlbumStore
import com.edde746.plezy.presentation.music.ArtistStore
import com.edde746.plezy.presentation.music.ControllerMusicDownloads
import com.edde746.plezy.presentation.music.MiniPlayerStore
import com.edde746.plezy.presentation.music.MusicMenuEntries
import com.edde746.plezy.presentation.music.MusicPlaylistStore
import com.edde746.plezy.presentation.music.MusicScreens
import com.edde746.plezy.presentation.music.NowPlayingStore
import com.edde746.plezy.presentation.catalog.CatalogDetailHost
import com.edde746.plezy.presentation.catalog.CatalogDetailStore
import com.edde746.plezy.presentation.catalog.CatalogItemMenu
import com.edde746.plezy.presentation.explore.CatalogSearchStore
import com.edde746.plezy.presentation.explore.CatalogSources
import com.edde746.plezy.presentation.explore.CatalogSourcesState
import com.edde746.plezy.presentation.explore.ExploreStore
import com.edde746.plezy.presentation.explore.ExploreBody
import com.edde746.plezy.presentation.explore.ExploreRowStore
import com.edde746.plezy.presentation.livetv.LiveTvAction
import com.edde746.plezy.presentation.livetv.LiveTvScreen
import com.edde746.plezy.presentation.livetv.LiveTvServers
import com.edde746.plezy.presentation.livetv.channelsOf
import com.edde746.plezy.presentation.livetv.liveTvServers
import com.edde746.plezy.presentation.livetv.schedule.ShowScheduleStore
import com.edde746.plezy.presentation.homescreen.HomeScreenSync
import com.edde746.plezy.presentation.homescreen.SystemShelf
import com.edde746.plezy.presentation.browse.MediaActions
import com.edde746.plezy.presentation.browse.MediaMenu
import com.edde746.plezy.presentation.browse.MenuSlot
import com.edde746.plezy.presentation.browse.MenuEntryProvider
import com.edde746.plezy.presentation.browse.MenuMessage
import com.edde746.plezy.music.MusicPlayContext
import com.edde746.plezy.music.MusicPlayContextKind
import com.edde746.plezy.playback.queue.fetchAllPlaylistItems
import com.edde746.plezy.presentation.browse.QueueLaunch
import com.edde746.plezy.presentation.playlists.PlaylistDetailStore
import com.edde746.plezy.presentation.browse.hubKey
import com.edde746.plezy.presentation.browse.toCardUi
import com.edde746.plezy.presentation.home.DiscoverStore
import com.edde746.plezy.presentation.home.HomeStore
import com.edde746.plezy.presentation.home.HubDetailStore
import com.edde746.plezy.presentation.home.LibraryShortcutUi
import com.edde746.plezy.presentation.home.libraryShortcuts
import com.edde746.plezy.presentation.home.KnownLibraryRow
import com.edde746.plezy.presentation.home.librariesAnswer
import com.edde746.plezy.presentation.home.remembered
import com.edde746.plezy.presentation.home.shortcut
import com.edde746.plezy.presentation.home.shortcutsSettled
import com.edde746.plezy.presentation.libraries.LibrariesScreenStore
import com.edde746.plezy.presentation.libraries.LibraryPlayRequest
import com.edde746.plezy.presentation.navigation.KnownLiveTv
import com.edde746.plezy.presentation.navigation.LiveTvOffer
import com.edde746.plezy.presentation.navigation.NavigationTabs
import com.edde746.plezy.presentation.navigation.PlezyNavigator
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.navigation.ShellAvailability
import com.edde746.plezy.presentation.navigation.ShellStore
import com.edde746.plezy.presentation.navigation.SidebarShortcut
import com.edde746.plezy.presentation.navigation.SidebarLayout
import com.edde746.plezy.presentation.navigation.SidebarLayoutEntry
import com.edde746.plezy.presentation.navigation.SidebarLayoutItem
import com.edde746.plezy.presentation.navigation.SidebarLayoutKind
import com.edde746.plezy.presentation.navigation.TopLevelDestination
import com.edde746.plezy.presentation.navigation.blocksRoute
import com.edde746.plezy.presentation.navigation.closesPlayback
import com.edde746.plezy.presentation.navigation.pinnedSidebarShortcuts
import com.edde746.plezy.presentation.onboarding.AddConnectionOption
import com.edde746.plezy.presentation.onboarding.AddMediaBrowserStore
import com.edde746.plezy.presentation.onboarding.AddPlexAccountStore
import com.edde746.plezy.presentation.onboarding.AddProfileStore
import com.edde746.plezy.presentation.onboarding.BorrowStore
import com.edde746.plezy.presentation.onboarding.EditConnectionStore
import com.edde746.plezy.presentation.onboarding.Onboarding
import com.edde746.plezy.presentation.onboarding.ProfileDetailStore
import com.edde746.plezy.presentation.onboarding.ProfilePickerStore
import com.edde746.plezy.presentation.onboarding.ReconnectStore
import com.edde746.plezy.presentation.onboarding.SignInStore
import com.edde746.plezy.presentation.home.PlexServerTasks
import com.edde746.plezy.presentation.home.ServerTaskServers
import com.edde746.plezy.presentation.home.ServerTasksStore
import com.edde746.plezy.presentation.home.UserMenuStore
import com.edde746.plezy.presentation.navigation.AuthErrorBannerUi
import com.edde746.plezy.presentation.navigation.authErrorBanner
import com.edde746.plezy.presentation.onboarding.addConnectionOptions
import com.edde746.plezy.presentation.seerr.SeerrConnectStore
import com.edde746.plezy.presentation.seerr.SeerrRequestStore
import com.edde746.plezy.presentation.seerr.SeerrPersonStore
import com.edde746.plezy.presentation.seerr.SeerrSettingsStore
import com.edde746.plezy.presentation.seerr.seerrRequestBlock
import com.edde746.plezy.presentation.supporter.AppIconPickerStore
import com.edde746.plezy.presentation.supporter.SupporterSheetStore
import com.edde746.plezy.presentation.settings.AccountPreferenceAccount
import com.edde746.plezy.presentation.settings.JellyfinAccountPreferencesSource
import com.edde746.plezy.presentation.settings.SettingsSession
import com.edde746.plezy.presentation.settings.SettingsStores
import com.edde746.plezy.presentation.settings.ThemePerks
import com.edde746.plezy.presentation.settings.resolveAccountPreferenceAccounts
import com.edde746.plezy.presentation.settings.manageLibrariesShown
import com.edde746.plezy.presentation.theme.Appearance
import com.edde746.plezy.presentation.theme.AppearanceSettings
import com.edde746.plezy.presentation.trackers.DetailWatchlistStore
import com.edde746.plezy.presentation.trackers.TrackerServicesStore
import com.edde746.plezy.presentation.trackers.servicesRowSubtitle
import com.edde746.plezy.profiles.ActivePlexToken
import com.edde746.plezy.presentation.watch.WatchToolbarUi
import com.edde746.plezy.presentation.watch.WatchTogetherStore
import com.edde746.plezy.profiles.Profile
import com.edde746.plezy.profiles.ProfileRemoval
import com.edde746.plezy.profiles.ProfileServices
import com.edde746.plezy.profiles.mediaBrowser
import com.edde746.plezy.profiles.plexAccount
import com.edde746.plezy.profiles.resolveActivePlexIdentity
import com.edde746.plezy.profiles.resolveActivePlexToken
import com.edde746.plezy.profiles.profileUserScope
import com.edde746.plezy.seerr.SeerrAccounts
import com.edde746.plezy.servers.DownloadedWatchItem
import com.edde746.plezy.servers.MediaBrowserServerClient
import com.edde746.plezy.servers.OfflineWatchDownloads
import com.edde746.plezy.settings.AppLocale
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.sync.LibraryLockSyncGates
import com.edde746.plezy.settings.sync.SettingsSync
import com.edde746.plezy.settings.sync.SyncDeviceClass
import com.edde746.plezy.presentation.settings.SettingsSyncStore
import com.edde746.plezy.presentation.settings.BackupStore
import com.edde746.plezy.settings.ProfileSettings
import com.edde746.plezy.strings.InterfaceLocale
import com.edde746.plezy.trackers.TrackerHub
import com.edde746.plezy.strings.Locales
import com.edde746.plezy.strings.T
import com.edde746.plezy.trackers.TrackerBinding
import dev.edde746.trackers.Rating
import dev.edde746.trackers.TrackerService
import dev.edde746.trackers.anilist.AnilistProvider
import dev.edde746.trackers.mal.MalProvider
import dev.edde746.trackers.mdblist.MdblistProvider
import dev.edde746.trackers.simkl.SimklProvider
import dev.edde746.trackers.trakt.TraktProvider
import com.edde746.plezy.servers.TrackerWatchMarks
import com.edde746.plezy.supporter.AppIcons
import com.edde746.plezy.supporter.Supporter
import com.edde746.plezy.supporter.SupporterMode
import com.edde746.plezy.supporter.SupporterPlatform
import com.edde746.plezy.supporter.SupporterStore
import com.edde746.plezy.supporter.entitlementCache
import com.edde746.plezy.data.settings.DeviceSetting
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import com.edde746.plezy.presentation.metadata.MetadataEditDeps
import com.edde746.plezy.presentation.metadata.MetadataEditing
import com.edde746.plezy.presentation.browse.isAdminActionAllowed
import com.edde746.plezy.settings.json.RecentTags
import com.edde746.plezy.settings.AccountPreferencesController
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.edde746.plezy.settings.PreferencesAccount
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.collect

/**
 * The running app: its [navigator] over the shell's destinations, the navigation chrome's rules ([shell]), what the UIs
 * draw with ([appearance]), Home over the servers ([discover], [home], [hubDetail], [continueWatching]), the Libraries
 * destination's store ([libraries]) over [servers], its playbacks ([play], [player]), and Explore's: the active
 * profile's catalog sources ([catalogSources]) and Seerr account ([seerr]) with the stores of their screens ([explore],
 * [catalogSearch], [catalogDetail]). Built by [RootSession] (or a development session) on the main thread, or off it
 * while the main thread waits ([RootSession]'s preparation); [close] it when the app goes. It runs the profile's [music]
 * session.
 *
 * @param start where to start; null for the startup section setting's.
 * @param initialSettings the appearance settings stored when the app starts ([AppearanceSettings.read]), which the
 *   first frame paints; the app follows them as they change after.
 * @param musicSources how [music] finds a track's stream; its server's by default.
 * @param supporterPlatform the Supporter perks' platform: [AppPlatform.supporter], or a development session's choice.
 * @param supporterCached the cached Supporter entitlement, read as the app starts, so a perk never flashes locked.
 * @param serverTaskServers where Home's Server Tasks come from: the online Plex servers, or a development session's.
 * @param liveTvServerStandIns Live TV's servers and clients from the signed-in ones: as they are, or a development
 *   session's stand-ins for them.
 * @param detailClientStandIn a detail page's client from the server's: as it is, or a development session's stand-in.
 */
class AppSession(
    val graph: AppGraph,
    private val platform: AppPlatform,
    start: TopLevelDestination? = null,
    initialSettings: AppearanceSettings = AppearanceSettings(),
    musicSources: MusicSourceResolver? = null,
    supporterPlatform: SupporterPlatform = platform.supporter,
    supporterCached: Boolean = false,
    serverTaskServers: ServerTaskServers? = null,
    /** Fork: Plex community friends-activity feed; defaults to the community.plex.tv GraphQL endpoint. */
    private val friendsFeed: com.edde746.plezy.plex.tv.PlexFriendsActivityFeed? = null,
    private val liveTvServerStandIns: (LiveTvServers) -> LiveTvServers = { it },
    private val detailClientStandIn: (MediaBackend) -> MediaBackend = { it },
    /** The server Libraries' tabs browse, as given (development builds stand in a failing one). */
    private val libraryClient: (MediaBackend) -> MediaBackend = { it },
) {
    /** Fork: platform facts exposed to the remote diagnostics endpoint, never platform actions. */
    internal val controlPlatform: AppPlatform get() = platform

    private val scope = graph.scope.childScope()
    private val duplicateCopies = com.edde746.plezy.model.DuplicateCopies()
    private val storedAppearance: StateFlow<AppearanceSettings> =
        AppearanceSettings.observe(graph.data.deviceSettings).stateIn(scope, SharingStarted.Eagerly, initialSettings)


    val navigator = PlezyNavigator(Route.Home)

    /** The Supporter entitlement: whether the perks (preset and custom themes, alternate icons) show and paint. */
    val supporter = Supporter(
        supporterPlatform.availability,
        supporterPlatform.billing?.takeIf { supporterPlatform.mode == SupporterMode.IAP }?.let(SupporterStore::of),
        graph.data.deviceSettings.entitlementCache(),
        supporterCached,
        scope,
    )

    /** The home-screen icon; it falls back to the default when the entitlement is revoked. */
    val appIcons = AppIcons(supporterPlatform.appIcons?.takeIf { supporter.available }, supporter.unlocked, scope)

    /** The Supporter sheet and Settings' top tile (purchasable builds). */
    val supporterSheet = SupporterSheetStore(supporter, offersAppIcons = supporterPlatform.appIcons != null, scope)

    /** Settings › Appearance's App icon row and picker. */
    val appIconPicker = AppIconPickerStore(appIcons, supporter, scope, ::notify)

    /** Where Settings' donation tile links ([SupporterPlatform.donationUrl]); null where the build has no donation tile. */
    val donationUrl: String? = supporterPlatform.donationUrl

    /** The theme, the effective form factor (Force TV mode), the card settings and whether this is a car's display. */
    val appearance: StateFlow<Appearance> = combine(storedAppearance, supporter.unlocked) { stored, unlocked ->
        Appearance.of(stored, platform.formFactor, unlocked, platform.automotive)
    }.stateIn(scope, SharingStarted.Eagerly, Appearance.of(storedAppearance.value, platform.formFactor, supporter.unlocked.value, platform.automotive))

    init {
        scope.launch {
            supporter.init()
            appIcons.refresh()
        }
        scope.launch { graph.foreground.drop(1).filter { it }.collect { supporter.onForeground() } }
    }

    /** The trackers of every profile on this device ([AppGraph.trackers]); they follow the active profile. */
    val trackers: TrackerHub get() = graph.trackers

    /** Fork: where a subtitle font family's file is, for its preview; null without subtitle fonts. */
    fun subtitleFontFile(family: String): String? = platform.subtitleFontPreviewFile(family)
    private val platformDownloads = platform.downloads

    /**
     * The downloaded copies offline watch state and play links read, through [downloads]' controller, which is built
     * after the servers; nothing on a device without downloads.
     */
    private val downloadedItems: OfflineWatchDownloads =
        if (platformDownloads == null) NothingDownloaded else DownloadOfflineWatchItems(graph.data.downloadLibrary) { checkNotNull(downloads).controller }

    /**
     * The `goblin://` links the app is handed ([AppLinks]); one handed over before the profiles start (those it was opened
     * with, which [RootSession] hands over once it's built) can name the profile the app starts on.
     */
    val links = AppLinks(scope)

    /** The media servers, the profiles and what reads across them; watched marks reach the active profile's trackers. */
    val servers: AppServers = AppServers(
        graph,
        platform,
        downloadedItems,
        graph.trackers.watchMarks { servers.profiles.active.value?.id },
        graph.trackers.profileWatchMarks,
        links::startupProfile,
        links::settleStartupProfile,
    )

    /** Fork: one Git-backed settings synchronizer for this app session; it does no stamping while Sync is off. */
    val settingsSync = SettingsSync(
        graph.data.settingsBackup, graph.data.deviceSettings, graph.secrets, LibraryLockSyncGates(servers.libraryLocks),
        SettingsSync.defaultProvider(graph.http), graph.clock, SyncDeviceClass.of(platform.formFactor),
    )

    init {
        settingsSync.attach(scope)
    }

    /** Fork: Backup & Sync destinations (this device, SMB, WebDAV, another CouchGoblin); passwords stay in SecretStore. */
    val backupDestinations = com.edde746.plezy.settings.backup.BackupDestinations(
        graph.data.deviceSettings, graph.secrets, graph.http, graph.filesDirectory,
    )

    /** Fork: snapshots, restores and the optional passphrase-encrypted sign-ins. */
    val backupService = com.edde746.plezy.settings.backup.BackupService(
        graph.data.settingsBackup, graph.data.deviceSettings, LibraryLockSyncGates(servers.libraryLocks),
        com.edde746.plezy.settings.backup.SecretsBundle(
            servers.connections, graph.data.profiles, servers.bindings,
            { profileId -> com.edde746.plezy.arr.ArrConnections(graph.secrets, profileId) },
            { profileId -> com.edde746.plezy.monitoring.ServiceConnections(graph.secrets, profileId) },
            com.edde746.plezy.seerr.SeerrSessionStore(graph.secrets),
        ),
        SyncDeviceClass.of(platform.formFactor),
        { backupDeviceName() },
        graph.appVersion,
        SyncDeviceClass.of(platform.formFactor).id,
        graph.clock,
    )

    /** Fork: the remote-control API's `GET /backup`: settings only, never sign-ins. */
    internal val backupSnapshotSource = com.edde746.plezy.settings.backup.BackupSnapshotSource { backupService.snapshot() }

    /** Fork: automatic backups (off / daily / on change), settings only, to the chosen destination. */
    val backupScheduler = com.edde746.plezy.settings.backup.BackupScheduler(
        graph.data.deviceSettings, graph.data.settingsBackup, ::automaticBackup, graph.clock, scope,
    )

    init {
        backupScheduler.start()
    }

    /** This device's name in snapshot names and listings: the remote-control name, else its kind. */
    internal suspend fun backupDeviceName(): String =
        graph.data.deviceSettings.value(AppSettings.remoteControlName).trim().ifEmpty {
            when (SyncDeviceClass.of(platform.formFactor)) {
                SyncDeviceClass.TV -> "TV"
                SyncDeviceClass.PHONE -> "Phone"
                SyncDeviceClass.DESKTOP -> "Desktop"
            }
        }

    /** One automatic backup: never with sign-ins (no passphrase is ever stored). */
    private suspend fun automaticBackup() {
        val chosen = graph.data.deviceSettings.value(AppSettings.backupAutoDestination)
        val config = chosen?.let { backupDestinations.get(it) } ?: backupDestinations.list().first()
        backupService.backUp(backupDestinations.create(config), config.id, config.label)
    }

    private val liveTvDefaultFavorites: StateFlow<Boolean> = graph.data.deviceSettings.observe(AppSettings.liveTvDefaultFavorites)
        .stateIn(scope, SharingStarted.Eagerly, AppSettings.liveTvDefaultFavorites.default)

    /**
     * The downloads; null on a device without them (Apple TV: [AppPlatform.downloads] is null). The item playing
     * ([playingKey]) is protected from auto-removal.
     */
    val downloads: AppDownloads? = platformDownloads?.let {
        AppDownloads(graph, it, platform.notificationPermission, servers, playingItemKey = { playingKey.value }) { url -> WebUrl.isWeb(url) && platform.openUrl(url) }
    }

    /** Downloads' store, kept with its route; null without downloads. */
    fun downloadsStore(): DownloadsStore? = downloads?.let { d ->
        navigator.retain(Route.Downloads, "downloads", { d.downloadsStore(scope) { cardOptions.value } }, DownloadsStore::release)
    }

    /** The sync rules screen's store, kept while its route is on a stack; null without downloads. */
    fun syncRulesStore(): SyncRulesStore? = downloads?.let { d ->
        navigator.retain(Route.SyncRules, "syncRules", { d.syncRulesStore(scope) }, SyncRulesStore::release)
    }

    /** Settings → Downloads location, for as long as the session runs; null without downloads. */
    val downloadLocation: DownloadLocationModel? by lazy { downloads?.location(scope) }

    /** The profiles: [ProfileServices.profiles], the [ProfileServices.active] one and its [ProfileServices.bindState]. */
    val profiles: ProfileServices get() = servers.profiles

    /** The active profile's Seerr account; a Plex sign-in and its re-auth take the profile's Plex token. */
    val seerr = SeerrAccounts(
        graph.http,
        graph.secrets,
        scope,
        plexToken = { activePlexToken()?.token },
        language = ::serviceLanguage,
        dispatcher = graph.requestDispatcher,
    )

    /** Removing profiles, connections and accounts with their downloads and integrations. */
    private val removal = ProfileRemoval(profiles, graph.data, downloads?.controller, seerr, graph.secrets)

    private val catalog = CatalogSources(
        trackerBindings = profiles.active.map { it?.id }.distinctUntilChanged()
            .flatMapLatest { id -> id?.let(graph.trackers.accounts::bindings) ?: flowOf(emptyList()) },
        seerrClient = seerr.client,
        plexSession = ::plexDiscoverSession,
        settings = graph.data.profileSettings,
        isTv = appearance.value.tv,
        trackerSource = ::trackerCatalogSource,
        plexSource = { session, imageVariants -> PlexCatalogSource(PlexDiscoverClient(session, graph.http, ::serviceLanguage), imageVariants) },
        seerrSource = { client -> SeerrCatalogSource(client) {
            graph.data.deviceSettings.observe(AppSettings.streamingServices).first().mapNotNull(String::toIntOrNull)
        } },
        parentScope = scope,
    )

    /** The active profile's connected catalog sources and the one Explore shows. */
    val catalogSources: StateFlow<CatalogSourcesState> = catalog.state

    /** The profile whose Seerr account and catalog sources are bound: the active one, once its accounts are read. */
    private val boundProfile = MutableStateFlow<String?>(null)

    /** Matches catalog titles to the active profile's libraries; one per profile, so no profile sees another's copies. */
    private var matcher: CatalogLibraryMatcher? = null

    init {
        scope.launch {
            profiles.active.map { it?.id }.distinctUntilChanged().collect { profileId ->
                matcher?.dispose()
                matcher = CatalogLibraryMatcher(servers.aggregation.libraryCopyLookup(), servers.store.state, scope)
                seerr.onActiveProfileChanged(profileId)
                catalog.onActiveProfileChanged(profileId)
                boundProfile.value = profileId
            }
        }
        scope.launch {
            profiles.bindState.map { it.binding }.distinctUntilChanged().collect { catalog.onProfileBindingStateChanged(it) }
        }
    }

    /** The app started offline ([startOffline]) and no visible server has connected since. */
    private val offlineUntilConnected = MutableStateFlow(false)

    /**
     * The startup bind failed and no server is online: the app starts offline and stays so until a visible server
     * connects, whatever offline mode says meanwhile.
     */
    internal fun startOffline() {
        offlineUntilConnected.value = !servers.store.state.value.hasConnectedServers
    }

    init {
        scope.launch {
            servers.store.state.collect { if (it.hasConnectedServers) offlineUntilConnected.value = false }
        }
    }

    /** Whether the active profile's servers offer Live TV, kept per profile across launches for the chrome's start. */
    private val liveTv = KnownLiveTv(
        profiles.active.map { it?.id }.stateIn(scope, SharingStarted.Eagerly, profiles.active.value?.id),
        servers.store.state,
        profiles.bindState,
        load = { id -> graph.data.profileSettings.value(profileUserScope(id), ProfileSettings.liveTvOffered) },
        save = { id, hasLiveTv -> graph.data.profileSettings.set(profileUserScope(id), ProfileSettings.liveTvOffered, hasLiveTv) },
        scope = scope,
    )

    /** Home's chip row of the active profile's libraries, kept per profile across launches for Home's first frame. */
    private val libraryRow = KnownLibraryRow(
        profiles.active.map { it?.id }.stateIn(scope, SharingStarted.Eagerly, profiles.active.value?.id),
        combine(servers.libraries.state, servers.hiddenLibraries.state, servers.store.state, profiles.bindState, ::librariesAnswer)
            .stateIn(
                scope, SharingStarted.Eagerly,
                librariesAnswer(servers.libraries.state.value, servers.hiddenLibraries.state.value, servers.store.state.value, profiles.bindState.value),
            ),
        load = { id -> graph.data.profileSettings.value(profileUserScope(id), ProfileSettings.homeLibraryRow)?.map { it.shortcut() } },
        save = { id, libraries -> graph.data.profileSettings.set(profileUserScope(id), ProfileSettings.homeLibraryRow, libraries.map { it.remembered() }) },
        scope = scope,
    )

    /**
     * Offline: offline mode ([com.edde746.plezy.servers.OfflineModeStore]: no server the profile sees is reachable), an
     * offline start no server has ended yet, or a development session's offline switch ([AppGraph.offlineHeld]). The
     * device's network is not part of it: a server on loopback or a LAN without internet answers with no network
     * reported. Live TV as [liveTv] knows it; Explore once the active profile's catalog sources are bound.
     */
    private val availability: StateFlow<ShellAvailability> =
        combine(
            combine(servers.offlineMode.isOffline, offlineUntilConnected, graph.offlineHeld) { mode, start, held -> mode || start || held },
            liveTv.state,
            storedAppearance,
            catalog.state,
            combine(boundProfile, profiles.active) { bound, active -> bound == active?.id },
            ::shellAvailability,
        ).stateIn(
            scope,
            SharingStarted.Eagerly,
            shellAvailability(
                servers.offlineMode.isOffline.value || offlineUntilConnected.value || graph.offlineHeld.value,
                liveTv.state.value,
                storedAppearance.value,
                catalog.state.value,
                boundProfile.value == profiles.active.value?.id,
            ),
        )

    private fun shellAvailability(offline: Boolean, liveTv: LiveTvOffer, stored: AppearanceSettings, sources: CatalogSourcesState, sourcesBound: Boolean) =
        ShellAvailability(
            offline = offline,
            hasLiveTv = liveTv.hasLiveTv,
            // Fork: Explore follows its setting alone, sources or not (4d1818cb0).
            hasExplore = stored.showExploreTab,
            // Fork: free content uses this profile’s authenticated Plex catalog.
            hasFreePlex = sources.connected.any { it is PlexCatalogSource },
            // Fork: YouTube tab follows its setting (default off).
            hasYouTube = stored.showYouTubeTab,
            // Offline, neither shows whatever the servers answer.
            decided = offline || liveTv.decided && sourcesBound,
        )

    /**
     * Returns once the chrome's destinations are decided ([ShellAvailability.decided]), so it shows them whole from its
     * first frame, and Home's chip row is known as well as it can be ([KnownLibraryRow.awaitKnown]), so Home's first
     * frame has its chips and its loading shelves' shapes; or once a PIN is asked, which shows over the app.
     */
    internal suspend fun awaitShellDecided() {
        combine(availability, onboarding.pin.request) { availability, pin -> availability.decided || pin != null }.first { it }
        libraryRow.awaitKnown()
    }

    /**
     * Entering the app from the sign-in or the required picker: returns once the active profile's screens are up, its
     * chrome's destinations decided and, its servers answered, its libraries in ([shortcutsSettled]), so the chrome and
     * Home's library row show whole from their first frame; or once a PIN is asked, which shows over the app.
     */
    private suspend fun awaitEntry() {
        val id = profiles.active.value?.id ?: return
        awaitScreensFor(id)
        combine(availability, servers.libraries.state, servers.store.state, profiles.bindState, onboarding.pin.request) { availability, libraries, servers, bind, pin ->
            val noServer = !bind.unsettled && !servers.hasConnectedServers
            pin != null || availability.decided && (noServer || shortcutsSettled(libraries, servers, bind))
        }.first { it }
    }

    /** The shell is offline ([ShellAvailability.offline]). */
    val offline: Boolean get() = availability.value.offline

    private val mutableProfileSession = MutableStateFlow(0)

    /**
     * Counts the active profile's changes: the UIs key the app's screens on it, so a switch starts every screen anew for
     * the new profile ([PlezyNavigator.restart]), as a fresh start would.
     */
    val profileSession: StateFlow<Int> = mutableProfileSession.asStateFlow()

    /** The profile whose screens are up: the session's first one, then each switched to once its screens restarted. */
    private val screensProfile = MutableStateFlow<String?>(null)

    /**
     * Returns once the screens are [profileId]'s. A switch's restart ([PlezyNavigator.restart]) comes after
     * [ProfileServices.switchProfile] returns, so a screen opened right after a switch waits here first, or the restart
     * takes it off again.
     */
    suspend fun awaitScreensFor(profileId: String) {
        screensProfile.first { it == profileId }
    }

    init {
        scope.launch {
            // The first hydrated profile is the one the session starts with; each later one is a switch. A switch from
            // no profile (a first sign-in, a profile a later read found) leaves no profile's video behind: a video open
            // then (a URL's) plays on over the screens started anew.
            profiles.hydrated.first { it }
            var last = profiles.active.value?.id
            screensProfile.value = last
            profiles.active.map { it?.id }.distinctUntilChanged().drop(1).collect { id ->
                val fromNone = last == null
                last = id
                // One Plex Home user's cached answers never serve the next.
                graph.data.apiCache.clearVolatile()
                // A play still opening was the last profile's: it opens nothing in this one's screens.
                if (!fromNone) playbacks.stop()
                // The new profile's chrome shows once its destinations are decided and its Home's chip row is known:
                // the screens restart for it then. The sign-in's or required picker's flow belongs to no profile: it
                // stays, to enter the app ([Onboarding]).
                availability.first { it.decided }
                libraryRow.awaitKnown()
                val gated = onboarding.gated
                navigator.restart { gated || it is Route.ProfilePicker || fromNone && it == Route.Player }
                mutableProfileSession.value++
                screensProfile.value = id
            }
        }
        scope.launch {
            // A rebind of the profile already bound settling: the screens load again.
            val settles = RebindSettles()
            combine(profiles.active.map { it?.id }, profiles.bindState.map { it.binding }, ::Pair).distinctUntilChanged().collect { (id, binding) ->
                if (settles.onState(id, binding)) invalidateScreens()
            }
        }
    }

    /**
     * Ctrl/Cmd+R: the shown destination's content loads again, keeping what shows meanwhile (Home, Libraries, Live TV,
     * Explore, Search). False when the shown screen has nothing to refresh.
     */
    fun manualRefresh(): Boolean = refreshContent(navigator.stacks.value.shown.route)

    /** Every content destination's screen loads again (a stale resume, a rebind). */
    private fun refreshContentTabs() {
        for (destination in TopLevelDestination.entries) refreshContent(destination.route)
    }

    private fun refreshContent(route: Route): Boolean {
        when (val store = navigator.retained(route, contentKey(route) ?: return false)) {
            is HomeStore -> store.refresh()
            is LibrariesScreenStore -> store.refresh()
            is LiveTvScreen -> store.screen.perform(LiveTvAction.REFRESH)
            is ExploreStore -> store.refresh()
            is com.edde746.plezy.presentation.youtube.YouTubeStore -> store.refresh()
            is SearchStore -> store.refresh()
            else -> return false
        }
        return true
    }

    private fun contentKey(route: Route): String? = when (route) {
        Route.Home -> HOME
        Route.Libraries -> LIBRARIES
        Route.LiveTv -> LIVE_TV
        Route.Explore -> EXPLORE
        // Fork: provider rows take part in the normal refresh lifecycle.
        Route.FreePlex -> "freePlex"
        Route.YouTube -> YOUTUBE
        Route.Search -> SEARCH
        else -> null
    }

    /** A same-profile rebind settled: cached answers, libraries, downloads' metadata and the content tabs load again. */
    private suspend fun invalidateScreens() {
        Log.i(TAG) { "the active profile was bound again: reloading the screens" }
        graph.data.apiCache.clearVolatile()
        servers.hiddenLibraries.refresh()
        servers.libraries.clear()
        scope.launch { servers.libraries.loadLibraries() }
        downloads?.let { scope.launch { it.controller.refreshMetadataFromCache() } }
        // The settle already started Home's pass (Discover loads after each bind): a second one would only repeat it.
        for (destination in TopLevelDestination.entries) {
            if (destination.route != Route.Home || !mutableDiscover.value.isLoadInFlight) refreshContent(destination.route)
        }
    }

    /** Stops the video playing, if any, and closes the player (a link switching the profile, before the switch). */
    private fun stopVideo() {
        playbacks.stop()
        navigator.remove(Route.Player)
    }

    /** The navigation chrome: the destinations it shows, the selected one, back at a root. */
    val shell = ShellStore(
        navigator,
        availability,
        start ?: NavigationTabs.startupOf(storedAppearance.value.startupSection),
        platform.appleTv,
        downloads != null,
        scope,
    )

    /** Waits until [profileId]'s Seerr account and catalog sources are bound. */
    suspend fun awaitAccounts(profileId: String) {
        boundProfile.first { it == profileId }
    }

    /**
     * The Live TV destination's stores, kept while its route is on a stack; null for another route. [use24HourClock] is
     * the platform's clock setting when the screen first opens (the UI passes changes to [LiveTvScreen.setUse24HourClock]).
     */
    fun liveTv(route: Route, use24HourClock: Boolean): LiveTvScreen? {
        if (route != Route.LiveTv) return null
        return navigator.retain(route, LIVE_TV, {
            LiveTvScreen(
                servers = liveTvServerStandIns(servers.store.liveTvServers()),
                serverSettings = graph.data.serverSettings,
                play = ::playLive,
                openShowSchedule = { title, serverId -> navigator.navigate(Route.LiveTvShowSchedule(title, serverId.value)) },
                appForeground = graph.foreground,
                favoritesOnly = liveTvDefaultFavorites.value,
                loadFavoriteOrder = {
                    profiles.active.value?.let { graph.data.profileSettings.value(profileUserScope(it.id), ProfileSettings.liveTvFavoriteOrder) }.orEmpty()
                },
                saveFavoriteOrder = { order ->
                    profiles.active.value?.let { graph.data.profileSettings.set(profileUserScope(it.id), ProfileSettings.liveTvFavoriteOrder, order) }
                },
                isTv = appearance.value.tv || platform.appleTv,
                use24HourClock = use24HourClock,
                parentScope = scope,
            )
        }, LiveTvScreen::close)
    }

    /** A show's upcoming airings ([Route.LiveTvShowSchedule]), kept while its route is on a stack; null for another route. */
    fun liveTvShowSchedule(route: Route, use24HourClock: Boolean): ShowScheduleStore? {
        if (route !is Route.LiveTvShowSchedule) return null
        val serverId = ServerId(route.serverId)
        val liveTvServers = liveTvServerStandIns(servers.store.liveTvServers())
        // The Live TV screen's channels, which What's On opens a schedule over; a schedule opened before them (or without
        // the screen) loads the server's own once its Live TV is known.
        val channels = flow {
            val shown = (navigator.retained(Route.LiveTv, LIVE_TV) as? LiveTvScreen)?.screen?.state?.value?.channels.orEmpty()
            if (shown.isNotEmpty()) {
                emit(shown)
                return@flow
            }
            withTimeoutOrNull(SCHEDULE_SERVER_WAIT) { servers.store.state.first { state -> state.liveTvServers.any { it.serverId == serverId } } }
            emit(liveTvServers.channelsOf(serverId))
        }
        return navigator.retain(route, LIVE_TV_SCHEDULE, {
            ShowScheduleStore(
                showTitle = route.showTitle,
                serverId = serverId,
                channels = channels,
                servers = liveTvServers,
                serverSettings = graph.data.serverSettings,
                play = ::playLive,
                use24HourClock = use24HourClock,
                parentScope = scope,
            )
        }, ShowScheduleStore::release)
    }

    /** Opens the player on a Live TV channel (a tab's tune, a `goblin://live` link). */
    fun playLive(launch: LiveTvLaunch) {
        play(PlayRequest.Live(launch, liveTvServerStandIns(servers.store.liveTvServers())))
    }

    /** The Explore destination's store, kept while its route is on a stack; null for another route. */
    fun explore(route: Route): ExploreStore? {
        if (route != Route.Explore) return null
        return navigator.retain(route, EXPLORE, { ExploreStore(catalog.state, catalog::setActiveSource, scope) }, ExploreStore::release)
    }

    // Fork: free provider state follows active profile/account replacement; retained stores drop old source data.
    private val freeCatalog: StateFlow<com.edde746.plezy.presentation.explore.CatalogSourcesState> by lazy {
        catalog.state.map { state ->
            val source = (state.connected.firstOrNull { it is PlexCatalogSource } as? PlexCatalogSource)?.vodSource()
            com.edde746.plezy.presentation.explore.CatalogSourcesState(connected = listOfNotNull(source))
        }.stateIn(scope, SharingStarted.Eagerly, com.edde746.plezy.presentation.explore.CatalogSourcesState())
    }

    fun freePlex(): ExploreStore = navigator.retain(Route.FreePlex, "freePlex", {
        ExploreStore(freeCatalog, {}, scope)
    }, ExploreStore::release)!!

    private val freeHomeItems: StateFlow<List<MediaItem>> by lazy {
        combine(freeCatalog, setting(AppSettings.homeFreePlex)) { state, enabled -> state.active.takeIf { enabled } }
            .flatMapLatest { source -> flow {
                emit(emptyList<MediaItem>())
                if (source is PlexCatalogSource) {
                    try { emit(source.fetchVodHome().map { it.toMediaItem() }) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { /* Provider failure leaves server Home intact. */ }
                }
            } }.stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())
    }

    /**
     * The catalog search screen's store, kept while its route is on a stack; null while the route's source is not
     * connected, or for a route on no stack.
     */
    fun catalogSearch(route: Route.CatalogSearch): CatalogSearchStore? {
        val source = (if (route.freePlex) freeCatalog.value.active else catalog.state.value.connected.firstOrNull { it.id == route.source }) ?: return null
        return navigator.retain(route, CATALOG_SEARCH, { CatalogSearchStore(source, scope) }, CatalogSearchStore::release)
    }

    /**
     * The View All grid's store of an Explore shelf, kept while its route is on a stack; null while Explore is on no
     * stack or no longer shows the shelf (its source was switched), or for a route on no stack.
     */
    fun exploreRow(route: Route.ExploreRow): ExploreRowStore? {
        val explore = (if (route.freePlex) freePlex() else explore(Route.Explore)) ?: return null
        val row = (explore.state.value.body as? ExploreBody.Rows)?.rows?.firstOrNull { it.hub.id == route.hubId } ?: return null
        return navigator.retain(route, EXPLORE_ROW, { ExploreRowStore(row, explore::loadAll, scope) }, ExploreRowStore::release)
    }

    /**
     * The Libraries destination's store (the screen and the rail's Libraries section), kept while its route is on a
     * stack.
     */
    fun libraries(): LibrariesScreenStore? = navigator.retain(Route.Libraries, LIBRARIES, {
        LibrariesScreenStore(
            libraries = servers.libraries,
            hidden = servers.hiddenLibraries,
            prefs = graph.data.libraryPrefs,
            settings = graph.data.deviceSettings,
            clientFor = { library -> ServerId.tryParse(library.serverId)?.let(servers.manager::client)?.let(libraryClient) },
            libraryEvents = servers.libraryContent.events,
            watchStates = servers.watchStates.events,
            deletions = servers.deletions.events,
            removals = servers.removals.events,
            refreshes = servers.libraryRefresh.events,
            visible = navigator.covered(Route.Libraries).map { !it },
            navigate = navigator::navigate,
            activate = { mediaActions.open(it, playDirectly = false) },
            playback = { request ->
                when (request) {
                    is LibraryPlayRequest.ShuffleLibrary -> if (request.library.kind == MediaKind.ARTIST) {
                        musicScreens.shuffleLibrary(request.library)
                        null
                    } else {
                        playQueues.launchShuffledLibrary(request.library)
                    }
                    is LibraryPlayRequest.Folder -> playQueues.launchFolder(request.folder, request.shuffle)
                    is LibraryPlayRequest.Track -> {
                        scope.launch { music.playTrackWithAlbumContext(request.track, ServerId.tryParse(request.track.serverId)?.let(servers.manager::client)) }
                        null
                    }
                }
            },
            menu = mediaActions.menu,
            canAdminister = { library ->
                val server = ServerId.tryParse(library.serverId)
                server != null && isAdminActionAllowed(servers.manager.isOwnerOrAdmin(server), library.backend, profiles.active.value)
            },
            notify = mediaActions.menu::show,
            parentScope = scope,
            duplicateCopies = duplicateCopies,
        )
    }, LibrariesScreenStore::close)

    /**
     * The user picked the library [globalKey] (a sidebar's library row, Home's library shortcut): it is selected and
     * Libraries shows, its stack as it was left only while that stands for this library ([ShellStore.selectLibrary]).
     */
    private data class LegacySidebar(
        val pins: List<String>, val libraries: Boolean, val explore: Boolean, val downloads: Boolean,
        val mediaManager: Boolean, val shortcuts: List<String>, val youTube: Boolean = false,
    )

    private val legacySidebar: StateFlow<LegacySidebar> by lazy {
        combine(
            combine(setting(AppSettings.sidebarLibraryPins), setting(AppSettings.sidebarLibraries), setting(AppSettings.showExploreTab)) { pins, libraries, explore -> Triple(pins, libraries, explore) },
            combine(setting(AppSettings.downloadsInSidebar), setting(AppSettings.mediaManagerSidebar), setting(AppSettings.sidebarShortcuts)) { downloads, manager, shortcuts -> Triple(downloads, manager, shortcuts) },
            setting(AppSettings.showYouTubeTab),
        ) { first, second, youTube -> LegacySidebar(first.first, first.second, first.third, second.first != false, second.second, second.third, youTube) }
            .stateIn(scope, SharingStarted.Eagerly, LegacySidebar(emptyList(), true, true, true, true, emptyList(), false))
    }

    /** Full sidebar layout. An empty stored layout is the one-time legacy shape, resolved without dropping its choices. */
    val sidebarLayout: StateFlow<List<SidebarLayoutItem>> by lazy {
        combine(setting(AppSettings.sidebarLayout), sidebarLibraryChoices, legacySidebar) { saved, choices, legacy ->
            val keys = (if (legacy.pins.isEmpty()) choices.map { it.globalKey } else legacy.pins + choices.map { it.globalKey }).distinct()
            val explicitlyPinned = saved.filter { it.kind == SidebarLayoutKind.LIBRARY && it.visible }.mapTo(hashSetOf()) { it.id }
            val defaults = SidebarLayout.legacy(keys, legacy.shortcuts, legacy.explore, legacy.downloads, legacy.mediaManager, legacy.youTube)
                .map { item ->
                    if (item.kind == SidebarLayoutKind.LIBRARY && (!legacy.libraries || (explicitlyPinned.isNotEmpty() && item.id !in explicitlyPinned))) {
                        item.copy(visible = false)
                    } else item
                }
            SidebarLayout.merge(saved, defaults)
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    /** Resolved names and runtime availability for the remote editor. Unavailable entries stay in this list. */
    val sidebarLayoutEntries: StateFlow<List<SidebarLayoutEntry>> by lazy {
        combine(sidebarLayout, sidebarLibraryChoices, availableSidebarShortcuts, shell.state) { layout, _, _, _ ->
            resolveSidebarLayoutEntries(layout)
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    fun resolveSidebarLayoutEntries(layout: List<SidebarLayoutItem>): List<SidebarLayoutEntry> {
        val libraries = sidebarLibraryChoices.value
        val shortcuts = availableSidebarShortcuts.value
        val shellState = shell.state.value
        return layout.map { item ->
                when (item.kind) {
                    SidebarLayoutKind.LIBRARY -> {
                        val key = SidebarLayout.libraryKey(item.id)
                        val library = key?.let { wanted -> libraries.firstOrNull { it.globalKey == wanted } }
                        SidebarLayoutEntry(item, library?.title ?: "Unavailable library", library?.serverName, library != null,
                            if (library == null) "Library is unavailable" else null)
                    }
                    SidebarLayoutKind.SHORTCUT -> {
                        val shortcut = SidebarLayout.shortcut(item.id)
                        val available = shortcut != null && shortcut in shortcuts
                        SidebarLayoutEntry(item, shortcut?.name?.lowercase()?.replace('_', ' ')?.replaceFirstChar { it.uppercase() } ?: "Unavailable shortcut", null, available,
                            if (!available) "This shortcut is not currently available" else null)
                    }
                    SidebarLayoutKind.DESTINATION -> {
                        val destination = destinationForSidebarId(item.id)
                        // Fork: YouTube is toggleable in the sidebar editor whenever online, even while currently hidden.
                        val available = destination != null && (destination in shellState.destinations || (destination == TopLevelDestination.YOUTUBE && !shellState.offline))
                        SidebarLayoutEntry(item, destination?.label ?: "Unavailable destination", null, available,
                            if (!available) "This destination is not currently available" else null,
                            hideable = item.id != SidebarLayout.SETTINGS)
                    }
                }
            }
    }

    /** Writes only the new layout key. Old keys remain readable solely for the migration window. */
    suspend fun setSidebarLayout(items: List<SidebarLayoutItem>): String? {
        val canonical = items.distinctBy { it.id }.map { if (it.id == SidebarLayout.SETTINGS) it.copy(visible = true) else it }
        SidebarLayout.valid(canonical)?.let { return it }
        graph.data.deviceSettings.set(AppSettings.sidebarLayout, canonical)
        // Fork: keep showYouTubeTab in sync when toggled from the sidebar editor.
        canonical.firstOrNull { it.id == SidebarLayout.YOUTUBE }?.let { yt ->
            if (graph.data.deviceSettings.value(AppSettings.showYouTubeTab) != yt.visible) {
                graph.data.deviceSettings.set(AppSettings.showYouTubeTab, yt.visible)
            }
        }
        return null
    }

    /** Materializes the legacy view once so sync/export thereafter carries one canonical setting. */
    suspend fun materializeSidebarLayout(): List<SidebarLayoutItem> {
        val stored = graph.data.deviceSettings.value(AppSettings.sidebarLayout)
        val legacy = LegacySidebar(
            graph.data.deviceSettings.value(AppSettings.sidebarLibraryPins),
            graph.data.deviceSettings.value(AppSettings.sidebarLibraries),
            graph.data.deviceSettings.value(AppSettings.showExploreTab),
            graph.data.deviceSettings.value(AppSettings.downloadsInSidebar) != false,
            graph.data.deviceSettings.value(AppSettings.mediaManagerSidebar),
            graph.data.deviceSettings.value(AppSettings.sidebarShortcuts),
            graph.data.deviceSettings.value(AppSettings.showYouTubeTab),
        )
        val keys = (if (legacy.pins.isEmpty()) sidebarLibraryChoices.value.map { it.globalKey } else legacy.pins + sidebarLibraryChoices.value.map { it.globalKey }).distinct()
        val explicitlyPinned = stored.filter { it.kind == SidebarLayoutKind.LIBRARY && it.visible }.mapTo(hashSetOf()) { it.id }
        val defaults = SidebarLayout.legacy(keys, legacy.shortcuts, legacy.explore, legacy.downloads, legacy.mediaManager, legacy.youTube)
            .map { item ->
                if (item.kind == SidebarLayoutKind.LIBRARY && (!legacy.libraries || (explicitlyPinned.isNotEmpty() && item.id !in explicitlyPinned))) {
                    item.copy(visible = false)
                } else item
            }
        val resolved = SidebarLayout.merge(stored, defaults)
        if (stored != resolved) graph.data.deviceSettings.set(AppSettings.sidebarLayout, resolved)
        return resolved
    }

    private fun destinationForSidebarId(id: String): TopLevelDestination? = when (id) {
        SidebarLayout.HOME -> TopLevelDestination.HOME
        SidebarLayout.LIBRARIES -> TopLevelDestination.LIBRARIES
        SidebarLayout.LIVE_TV -> TopLevelDestination.LIVE_TV
        SidebarLayout.DOWNLOADS -> TopLevelDestination.DOWNLOADS
        SidebarLayout.FREE_PLEX -> TopLevelDestination.FREE_PLEX
        SidebarLayout.EXPLORE -> TopLevelDestination.EXPLORE
        SidebarLayout.YOUTUBE -> TopLevelDestination.YOUTUBE
        SidebarLayout.SEARCH -> TopLevelDestination.SEARCH
        SidebarLayout.SETTINGS -> TopLevelDestination.SETTINGS
        else -> null
    }

    /** Fork: the visible libraries, in their order, for the TV sidebar's rows. */
    val sidebarLibraries: StateFlow<List<LibraryShortcutUi>> by lazy {
        combine(sidebarLibraryChoices, sidebarLayout) { all, layout ->
            layout.filter { it.kind == SidebarLayoutKind.LIBRARY && it.visible }.mapNotNull { item ->
                SidebarLayout.libraryKey(item.id)?.let { key -> all.firstOrNull { it.globalKey == key } }
            }
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    /** Fork: every visible library, in order: what the sidebar may pin ([AppSettings.sidebarLibraryPins]). */
    val sidebarLibraryChoices: StateFlow<List<LibraryShortcutUi>> by lazy {
        combine(servers.libraries.state, servers.hiddenLibraries.state) { libraries, hidden ->
            // Fork: nothing until the hidden and locked libraries are read, so a locked one never flashes up.
            if (!hidden.isInitialized) emptyList() else libraryShortcuts(libraries.libraries, hidden.hiddenLibraryKeys)
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    /** Reorders the stored library pins immediately; unknown/offline keys remain stored. */
    fun moveSidebarLibraryPin(key: String, delta: Int) {
        scope.launch {
            val id = SidebarLayout.libraryId(key)
            setSidebarLayout(SidebarLayout.move(materializeSidebarLayout(), id, delta))
        }
    }

    /** Applies a control API ordering without silently dropping offline library pins. */
    suspend fun reorderSidebarLibraryPins(order: List<String>): List<String> {
        val ids = order.map(SidebarLayout::libraryId)
        val next = SidebarLayout.reorderKind(materializeSidebarLayout(), SidebarLayoutKind.LIBRARY, ids)
        setSidebarLayout(next)
        return next.mapNotNull { SidebarLayout.libraryKey(it.id) }
    }

    fun pickLibrary(globalKey: String) {
        val store = libraries()
        val stacks = navigator.stacks.value
        val standsFor = stacks.stack(TopLevelDestination.LIBRARIES)?.let { stack ->
            val state = store?.state?.value
            TopLevelDestination.highlightedLibrary(stack, shell.state.value.destinations, state?.libraries.orEmpty(), stacks.libraries, state?.selected)
        }
        store?.selectLibrary(globalKey)
        shell.selectLibrary(globalKey, standsFor?.globalKey)
    }

    /**
     * The catalog detail screen's store, kept while its route is on a stack, around the [host] its first call gives; null
     * for a route on no stack. The connected trackers score the title, except the one whose catalog it came from.
     */
    fun catalogDetail(route: Route.CatalogDetail, host: CatalogDetailHost): CatalogDetailStore? = navigator.retain(
        route,
        CATALOG_DETAIL,
        {
            val matcher = checkNotNull(matcher) { "No profile is bound yet" }
            CatalogDetailStore(
                opening = route.item,
                playFreePlex = { item ->
                    val source = catalog.state.value.connected.filterIsInstance<PlexCatalogSource>().firstOrNull()
                    // Fork: route Widevine Free on Plex streams to the Android DRM player; clear streams stay on mpv.
                    val stream = source?.resolveVodStream(item, supportsWidevine = platform.supportsWidevineDrm)
                    com.edde746.plezy.plex.tv.routeVodStream(
                        stream = stream,
                        title = item.title,
                        playClear = { play(it) },
                        playDrm = { drmStream, title -> platform.playDrmStream(drmStream, title) },
                    )
                },
                sources = catalog.state,
                seerrPermissions = seerr.permissions,
                seerrRequestBlock = { kind, tmdbId -> seerr.client.value?.let { seerrRequestBlock(it, kind, tmdbId) } },
                seerrRequested = seerrRequested,
                matchLibrary = matcher::match,
                expectedServerIds = { matcher.expectedServerIds },
                clients = servers.manager,
                libraries = servers.libraries.state.map { it.libraries },
                communityRatings = { item -> titleRatings(item) },
                host = host,
                parentScope = scope,
            )
        },
        CatalogDetailStore::release,
    )

    /**
     * The connected trackers' community scores of a catalog [item], each tracker looking it up by the item's ids merged
     * with what its own catalog resolves them to.
     */
    private fun titleRatings(item: CatalogItem): Flow<List<MediaRatingSource>> {
        val profileId = profiles.active.value?.id ?: return flowOf(emptyList())
        return graph.trackers.ratings.forCatalogTitle(
            profileId,
            item.kind,
            item.ids.toTitleIds(),
            ownService = TrackerService.entries.firstOrNull { it.catalogSourceId == item.source },
            resolveIds = { service ->
                catalog.state.value.connected.firstOrNull { it.id == service.catalogSourceId }
                    ?.resolveItemIds(item.kind, item.ids.toExternalIds())?.toTitleIds()
            },
        )
    }

    /** A tracker account's catalog, over the library's account client so it shares the account's session. */
    private fun trackerCatalogSource(binding: TrackerBinding): CatalogSource {
        val provider = binding.provider
        val fribb = FribbIndexSource { graph.animeMappings.indexes().fribb }
        return when (provider) {
            is TraktProvider -> TraktCatalogSource(provider.client(binding.credentials))
            is SimklProvider -> SimklCatalogSource(provider.client(binding.credentials), provider::publicData)
            is MdblistProvider -> MdblistCatalogSource(provider.client(binding.credentials))
            is MalProvider -> MalCatalogSource(provider.client(binding.credentials), fribb)
            is AnilistProvider -> AnilistCatalogSource(provider.client(binding.credentials), fribb)
            else -> error("${binding.service.id} has no catalog source")
        }
    }

    /** A catalog card's menu around [host]; an entry's work runs in the session, outliving the menu it was picked in. */
    fun catalogMenu(host: CatalogDetailHost): CatalogItemMenu = CatalogItemMenu(catalog.state, host, scope)

    /** The TMDB ids of the requests sent from the request sheet: the details showing them ask Seerr again. */
    private val seerrRequested = MutableSharedFlow<Int>(extraBufferCapacity = 8)

    /**
     * The request sheet's store for the connected Seerr account, kept while its route is on a stack; null while Seerr
     * is not connected, or for a route on no stack.
     */
    fun seerrRequest(route: Route.SeerrRequest): SeerrRequestStore? {
        val client = seerr.client.value ?: return null
        return navigator.retain(
            route,
            SEERR_REQUEST,
            {
                SeerrRequestStore(
                    route.tmdbId, route.kind, route.title, client, seerr.client, seerr.permissions, scope,
                    authorize = { servers.libraryLocks.authorize(com.edde746.plezy.servers.LockGate.SEERR_REQUEST) },
                ) {
                    seerrRequested.tryEmit(route.tmdbId)
                }
            },
            SeerrRequestStore::release,
        )
    }

    /**
     * A Seerr person page's store, kept while its route is on a stack; null for a route on no stack. It loads from the
     * connected Seerr; with none connected the load fails, with Retry.
     */
    fun seerrPerson(route: Route.SeerrPerson): SeerrPersonStore? = navigator.retain(
        route,
        SEERR_PERSON,
        {
            SeerrPersonStore(
                route,
                { personId -> checkNotNull(catalog.state.value.seerr as? SeerrCatalogSource) { "Seerr is not connected" }.fetchPerson(personId) },
                ::localToday,
                scope,
            )
        },
        SeerrPersonStore::release,
    )

    /** Fork: the active profile's direct media manager screen, released with its route. */
    fun arr(route: Route.Arr): com.edde746.plezy.presentation.arr.ArrStore? {
        val profileId = profiles.active.value?.id ?: return null
        return navigator.retain(route, "arr.$profileId", {
            com.edde746.plezy.presentation.arr.ArrStore(com.edde746.plezy.arr.ArrConnections(graph.secrets, profileId), graph.http, scope,
                seerrImport = seerr.client.value?.let { client -> suspend {
                    buildMap {
                        client.getArrSettings(sonarr = true).firstOrNull()?.let { (url, key) -> put(com.edde746.plezy.arr.ArrService.entries.first { it.id == "sonarr" }, com.edde746.plezy.arr.ArrConnection(url, key)) }
                        client.getArrSettings(sonarr = false).firstOrNull()?.let { (url, key) -> put(com.edde746.plezy.arr.ArrService.entries.first { it.id == "radarr" }, com.edde746.plezy.arr.ArrConnection(url, key)) }
                    }
                } })
        }, com.edde746.plezy.presentation.arr.ArrStore::close)
    }

    /** Fork: the active profile's month calendar is retained independently from Media Manager's queue screen. */
    fun calendar(route: Route.Calendar): com.edde746.plezy.presentation.arr.CalendarStore? {
        val profileId = profiles.active.value?.id ?: return null
        return navigator.retain(route, "calendar.$profileId", {
            com.edde746.plezy.presentation.arr.CalendarStore(com.edde746.plezy.arr.ArrConnections(graph.secrets, profileId), graph.http, scope)
        }, com.edde746.plezy.presentation.arr.CalendarStore::close)
    }

    /** Fork: YouTube browse and search store, kept while Route.YouTube is mounted; hands playback off via platform intent. */
    fun youTube(route: Route): com.edde746.plezy.presentation.youtube.YouTubeStore? {
        if (route != Route.YouTube) return null
        return navigator.retain(route, YOUTUBE, {
            val client = com.edde746.plezy.youtube.YouTubeClient(
                graph.http,
                readLastWorking = { graph.data.deviceSettings.observe(AppSettings.youTubeLastWorkingInstance).first() },
                saveLastWorking = { graph.data.deviceSettings.set(AppSettings.youTubeLastWorkingInstance, it) },
            )
            com.edde746.plezy.presentation.youtube.YouTubeStore(
                loadTrending = { url -> client.trendingWithFailover(url).videos },
                searchVideos = { url, query -> client.searchWithFailover(query, url).videos },
                instanceUrlFlow = graph.data.deviceSettings.observe(AppSettings.youTubeInstanceUrl),
                openVideo = platform::openYouTubeVideo,
                parentScope = scope,
            )
        }, com.edde746.plezy.presentation.youtube.YouTubeStore::close)
    }

    /** Fork: a screen-owned monitor; the composition closes it and backgrounding cancels live reads. */
    fun serviceMonitor(services: List<com.edde746.plezy.monitoring.MonitorService>): com.edde746.plezy.presentation.monitoring.MonitorStore? {
        val profileId = profiles.active.value?.id ?: return null
        return com.edde746.plezy.presentation.monitoring.MonitorStore(
            com.edde746.plezy.monitoring.ServiceConnections(graph.secrets, profileId), graph.http, scope, services, graph.visible,
        )
    }

    /** Fork: configured media managers or enabled download clients, updated on profile, settings and secure writes. */
    val mediaManagerShown: StateFlow<Boolean> by lazy {
        combine(profiles.active, com.edde746.plezy.arr.ArrConnections.changes, com.edde746.plezy.monitoring.ServiceConnections.changes, setting(AppSettings.downloadClientsEnabled)) { profile, _, _, downloads ->
            if (profile == null) false else {
                val connections = com.edde746.plezy.arr.ArrConnections(graph.secrets, profile.id)
                val downloadConnections = com.edde746.plezy.monitoring.ServiceConnections(graph.secrets, profile.id)
                val hasDownloads = downloads && com.edde746.plezy.monitoring.MonitorService.downloadClients.any { service ->
                    try { downloadConnections.get(service) != null }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { false }
                }
                hasDownloads || com.edde746.plezy.arr.ArrService.entries.any { service ->
                    try { connections.get(service) != null }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { false }
                }
            }
        }.stateIn(scope, SharingStarted.Eagerly, false)
    }

    /** Fork: Calendar needs Sonarr or Radarr itself; a download client alone only enables Media Manager. */
    private val calendarShown: StateFlow<Boolean> by lazy {
        combine(profiles.active, com.edde746.plezy.arr.ArrConnections.changes) { profile, _ ->
            profile != null && com.edde746.plezy.arr.ArrService.entries.any { service ->
                try { com.edde746.plezy.arr.ArrConnections(graph.secrets, profile.id).get(service) != null }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { false }
            }
        }.stateIn(scope, SharingStarted.Eagerly, false)
    }

    /** Fork: whether Explore offers the Requests screen: Seerr is connected and the setting is on. */
    val seerrRequestsShown: StateFlow<Boolean> by lazy {
        combine(catalog.state, setting(AppSettings.seerrRequests)) { catalogState, on -> on && catalogState.seerr is SeerrCatalogSource }
            .stateIn(scope, SharingStarted.Eagerly, false)
    }

    /** Sidebar shortcut choices are derived from the unified model; old shortcut ids only seed migration. */
    val sidebarShortcutIds: StateFlow<List<String>> by lazy {
        sidebarLayout.map { items -> items.filter { it.kind == SidebarLayoutKind.SHORTCUT && it.visible }.mapNotNull { SidebarLayout.shortcut(it.id)?.name } }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    /** Fork: optional service routes are offered only while their backing service is connected. */
    val availableSidebarShortcuts: StateFlow<Set<SidebarShortcut>> by lazy {
        combine(calendarShown, mediaManagerShown, seerrRequestsShown, servers.store.state) { calendar, manager, requests, servers ->
            buildSet {
                if (calendar) add(SidebarShortcut.CALENDAR)
                if (manager) add(SidebarShortcut.MEDIA_MANAGER)
                if (requests) add(SidebarShortcut.REQUESTS)
                if (servers.hasConnectedServers) add(SidebarShortcut.SERVER_HEALTH)
            }
        }.stateIn(scope, SharingStarted.Eagerly, emptySet())
    }

    /** Fork: pins follow the saved order, only while their service works, and never expose a PIN-gated route while locked. */
    val pinnedShortcuts: StateFlow<List<SidebarShortcut>> by lazy {
        combine(sidebarShortcutIds, availableSidebarShortcuts, servers.libraryLocks.state) { ids, shown, lock ->
            pinnedSidebarShortcuts(ids, shown, lock)
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    /** Fork: toggling keeps all unpinned ids out and appends a newly pinned route after the existing choices. */
    fun toggleSidebarShortcut(shortcut: SidebarShortcut) {
        scope.launch {
            val id = SidebarLayout.shortcutId(shortcut)
            setSidebarLayout(materializeSidebarLayout().map { if (it.id == id) it.copy(visible = !it.visible) else it })
        }
    }

    fun moveSidebarShortcut(shortcut: SidebarShortcut, delta: Int) {
        scope.launch {
            setSidebarLayout(SidebarLayout.move(materializeSidebarLayout(), SidebarLayout.shortcutId(shortcut), delta))
        }
    }

    /** Fork: the Requests screen's store, kept while its route is on a stack. */
    fun seerrRequests(route: Route.SeerrRequests): SeerrRequestsStore? = navigator.retain(
        route,
        SEERR_REQUESTS,
        {
            SeerrRequestsStore(
                load = { checkNotNull(catalog.state.value.seerr as? SeerrCatalogSource) { "Seerr is not connected" }.requests() },
                product = { (catalog.state.value.seerr as? SeerrCatalogSource)?.client?.session?.product ?: com.edde746.plezy.seerr.SeerrProduct.UNKNOWN },
                parentScope = scope,
                canManage = {
                    val permissions = (catalog.state.value.seerr as? SeerrCatalogSource)?.client?.session?.permissions ?: 0
                    com.edde746.plezy.seerr.SeerrPermission.has(permissions, com.edde746.plezy.seerr.SeerrPermission.MANAGE_REQUESTS)
                },
                decideRequest = { id, approve ->
                    checkNotNull(catalog.state.value.seerr as? SeerrCatalogSource) { "Seerr is not connected" }.client.decideRequest(id, approve)
                },
                authorize = { servers.libraryLocks.authorize(com.edde746.plezy.servers.LockGate.SEERR_MANAGE) },
            )
        },
        SeerrRequestsStore::close,
    )

    /** The Seerr connect screen's store, kept while its route is on a stack; null for a route on no stack. */
    fun seerrConnect(route: Route.SeerrConnect): SeerrConnectStore? =
        navigator.retain(route, SEERR_CONNECT, { SeerrConnectStore(seerr, scope) }, SeerrConnectStore::release)

    /** The Seerr settings screen's store, kept while its route is on a stack; null for a route on no stack. */
    fun seerrSettings(route: Route.SeerrSettings): SeerrSettingsStore? =
        navigator.retain(route, SEERR_SETTINGS, { SeerrSettingsStore(seerr, scope) }, SeerrSettingsStore::release)

    /**
     * External players ([ExternalPlayerService]): plays hand off to the selected one while `use_external_player` is on;
     * null where the platform has none.
     */
    val externalPlayers: ExternalPlayerService? = platform.externalPlayers?.let {
        // A result reported after a restart or a profile switch waits for its launch's profile, and its server online.
        val online: suspend (String, String?) -> MediaBackend? = { id, profileId ->
            ServerId.tryParse(id)?.let { serverId ->
                combine(servers.profiles.active, servers.store.state) { profile, state ->
                    (profileId == null || profile?.id == profileId) && serverId in state.onlineServerIds
                }.first { it }
                servers.store.client(serverId)
            }
        }
        // Where each external playback stopped goes to its server (or the offline queue).
        val offlineQueue = OfflineProgressQueue { serverId, itemId, viewOffsetMs, durationMs ->
            servers.offlineWatchSync.queueProgressUpdate(serverId, itemId, viewOffsetMs, durationMs)
        }
        val trackerMarks = graph.trackers.watchMarks { servers.profiles.active.value?.id }
        val record: suspend (ExternalPlaybackEnded) -> Unit = { ended ->
            reportExternalPlayback(
                ended.result, ended.item, ended.backend, servers.watchStates, trackerMarks, scope, offlineQueue, ended.mediaSourceId, ended.partTimeline,
            )
        }
        ExternalPlayerService(it, graph.data.deviceSettings, scope, { servers.profiles.active.value?.id }, online, record, graph.clock)
    }

    /**
     * The active profile's server-stored account preferences: playback's track defaults (its languages, its subtitle
     * mode) and the Jellyfin account memory of track picks. Loaded again on every profile switch, and while unknown
     * whenever a server comes online (a Jellyfin account needs its client).
     */
    val accountPreferences = AccountPreferencesController(::playbackPreferencesAccount)

    /** The playbacks; internal for tests. */
    internal val playbacks = PlaybackController(
        graph, servers, downloads?.videoSource ?: NoDownloadedVideos, downloadedItems::downloadedEpisodesForShow, platform, navigator, scope, ::notify,
        externalPlayers,
        playExternally = externalPlayers?.let { players ->
            { item, request -> playExternally(players, item, request.mediaIndex, request.mediaSourceId, request.strictMediaSelection) }
        },
        car = { music.car },
        accountPreferences = accountPreferences,
        // Fork: "Continue on…" LAN handoff for server-item playbacks.
        createHandoff = { request, session, positionSeconds, playbackScope ->
            (request as? PlayRequest.Item)?.let { itemRequest ->
                ContinueOnController(
                    peers = lanPeers,
                    credentials = handoffCredentials,
                    client = handoffClient,
                    currentTarget = {
                        val opened = (session as? com.edde746.plezy.playback.session.PlaybackSession)?.opened?.value
                        val serverId = opened?.item?.serverId ?: itemRequest.serverId.value
                        val ratingKey = opened?.item?.id ?: itemRequest.itemId
                        val positionMs = (positionSeconds() * 1000.0).toLong().coerceAtLeast(0L)
                        com.edde746.plezy.control.HandoffPayload(serverId, ratingKey, positionMs)
                    },
                    stopLocal = { navigator.pop(Route.Player) },
                    notify = ::notify,
                    scope = playbackScope,
                )
            }
        },
    )

    init {
        scope.launch {
            merge(profiles.active.map { }, servers.manager.changes.filter { accountPreferences.activePreferences.value == null })
                .collectLatest { accountPreferences.bind() }
        }
    }

    /** The account the active profile plays as, with the source of its preferences. */
    private suspend fun playbackPreferencesAccount(): PreferencesAccount? {
        val (accounts, playbackRef) = preferenceAccounts()
        val account = accounts.firstOrNull { it.target.ref == playbackRef } ?: return null
        return PreferencesAccount(account.target.ref, account.source ?: return null)
    }

    /**
     * The accounts the active profile edits preferences of, in order, each with the source of its preferences (none for
     * a Jellyfin or Emby server without a client), and the one it plays as.
     */
    private suspend fun preferenceAccounts(): Pair<List<AccountPreferenceAccount>, AccountRef?> {
        val profile = profiles.active.value ?: return emptyList<AccountPreferenceAccount>() to null
        val connections = servers.connections.list().mapNotNull { it.plexAccount() ?: it.mediaBrowser() }
        val resolution = resolveAccountPreferenceAccounts(profile, servers.bindings.listForProfile(profile.id), connections)
        val accounts = resolution.accounts.map { account ->
            val source = when (val connection = account.connection) {
                is PlexAccountConnection -> PlexAccountPreferencesSource(servers.profiles.plexAuth(), checkNotNull(account.plexToken))
                is JellyfinConnection -> (servers.manager.client(connection.serverId) as? JellyfinClient)?.let(::JellyfinAccountPreferencesSource)
                else -> null
            }
            AccountPreferenceAccount(account.target, source)
        }
        return accounts to resolution.playbackRef
    }

    /** The playback [Route.Player] shows, or null: none, or between its route going and the next play. */
    val player: StateFlow<ActivePlayback?> get() = playbacks.active

    // Fork: read synchronously immediately before a preview loads, as well as observing playback in Compose.
    val homePreviewIdle: Boolean get() = player.value == null && !playbacks.openingPlayback && music.state.value.currentTrack == null

    /** Fork: resolve only server-owned Plex trailers; provider watch URLs require an external app. */
    suspend fun homePreviewSource(globalKey: String): com.edde746.plezy.presentation.home.TrailerPreviewSource? {
        val (server, id) = com.edde746.plezy.model.parseGlobalKey(globalKey) ?: return null
        val client = servers.manager.client(server) as? PlexClient ?: return null
        val trailer = com.edde746.plezy.presentation.home.selectPreviewTrailer(client.fetchExtras(id)) ?: return null
        val data = client.getVideoPlaybackData(trailer.id)
        val url = data.videoUrl?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return null
        // A previous Home instance may still be retiring its native core after pause/navigation.
        graph.playbackCoordinator.awaitHomePreviewReleased()
        return com.edde746.plezy.presentation.home.TrailerPreviewSource(url, trailer.durationMs
            ?: data.availableVersions.getOrNull(data.selectedMediaIndex)?.parts?.firstOrNull()?.durationMs)
    }

    /** The global key (`serverId:itemId`) of the server item playing now; null while none is (or a URL's video plays). */
    val playingKey: StateFlow<String?> get() = playbacks.playingKey

    /**
     * Plays [request] in the player ([Route.Player]): the playback before it ends, and a play of what already plays
     * only shows the player ([PlaybackController]). A Watch Together host's play opens paused, for the room to start.
     * While this device casts, the cast target plays it instead ([castSender]).
     */
    private var copyPlayJob: kotlinx.coroutines.Job? = null

    // Fork: all normal play entry points share a version picker; explicit version/room/offline plays keep their selection.
    fun play(request: PlayRequest) {
        // Fork: casting/external handoffs also cancel Home previews.
        graph.playbackCoordinator.beforePlayback()
        copyPlayJob?.cancel()
        copyPlayJob = scope.launch {
            val selected = if (request is PlayRequest.Item && !request.offline && !request.roomStart && !request.strictMediaSelection && !request.preserveServer &&
                graph.data.deviceSettings.value(AppSettings.mergeDuplicateCopies)) {
                try { chooseCopy(request) ?: return@launch }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { Log.w("DuplicateCopies", e) { "Optional version resolution failed" }; request }
            } else request
            if (cast.takes(selected)) return@launch
            playbacks.play(watch.roomOwned(selected))
        }
    }

    /**
     * Fork: starts (or seeks/resumes) playback locally for a `POST /handoff` request on this device's own server
     * connection, without bouncing the play to a cast target or opening a copy-picker dialog.
     */
    internal fun acceptHandoff(serverId: ServerId, item: com.edde746.plezy.model.MediaItem, positionMs: Long?) {
        graph.playbackCoordinator.beforePlayback()
        copyPlayJob?.cancel()
        val key = com.edde746.plezy.model.buildGlobalKey(serverId, item.id)
        val active = playbacks.active.value
        if (active != null && (playbacks.playingKey.value == key || active.request.globalKey == key)) {
            if (positionMs != null) active.store.dispatch(com.edde746.plezy.input.PlayerCommand.SeekTo(positionMs / 1000.0))
            active.store.dispatch(com.edde746.plezy.input.PlayerCommand.Play)
            navigator.navigate(Route.Player)
            return
        }
        playbacks.play(
            PlayRequest.Item(
                serverId = serverId,
                itemId = item.id,
                item = item,
                startPosition = positionMs?.milliseconds,
                preserveServer = true,
            ),
        )
    }

    /** Fork: whether Libraries shows [item]'s own library (not All Libraries), where the play came from. */
    private suspend fun browsingLibraryOf(item: com.edde746.plezy.model.MediaItem): Boolean {
        if (navigator.backStack.value.firstOrNull() != Route.Libraries) return false
        val key = item.libraryGlobalKey ?: return false
        return graph.data.libraryPrefs.selectedLibraryKey() == key
    }

    private suspend fun chooseCopy(request: PlayRequest.Item): PlayRequest.Item? {
        val profileId = profiles.active.value?.id ?: return request
        val client = servers.manager.client(request.serverId) ?: return request
        val original = request.item ?: client.fetchItem(request.itemId) ?: return request
        if (!original.isMovie && !original.isEpisode) return request
        var target = original
        target = client.fetchItem(target.id)?.let {
            com.edde746.plezy.model.mergeFetchedMediaItem(it, request.serverId, original)
        } ?: target
        // Fork: an item already under way, or the next episode of a show watched on this server (Continue Watching,
        // a resume), carries on from the server it started on; the picker is for a first play.
        if (request.startPosition != null || (target.viewOffsetMs ?: 0L) > 0L) return request
        if (target.isEpisode) {
            val show = target.grandparentId?.let { id ->
                try { client.fetchItem(id) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
            }
            if ((show?.viewedLeafCount ?: 0) > 0) return request
        }
        val known = duplicateCopies.copiesOf(target).toMutableList()
        // The existing reverse lookup verifies IDs. Avoid TitleQuery's permissive title-only fallback.
        try {
            if (target.isMovie && target.copyIdentityKeys().isNotEmpty()) {
                val ids = client.fetchExternalIds(target.id) ?: com.edde746.plezy.model.ExternalIds()
                known += servers.aggregation.findByExternalIdsAcrossServers(ids, target.kind,
                    servers.manager.visibleOnlineClients.keys, plexGuid = target.guid?.takeIf { it.startsWith("plex://") }).items
            } else if (target.isEpisode && target.copyIdentityKeys().isNotEmpty() && target.parentIndex != null && target.index != null) {
                val showIds = target.grandparentId?.let { client.fetchExternalIds(it) } ?: com.edde746.plezy.model.ExternalIds()
                known += servers.aggregation.findTitleCopiesAcrossServers(com.edde746.plezy.model.TitleQuery.episode(
                    target.grandparentTitle.orEmpty(), target.parentIndex, target.index, showIds = showIds)).items
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { /* Fork: optional discovery cannot prevent playing the known copy. */ }
        val candidates = known.filter { item ->
            ServerId.tryParse(item.serverId) in servers.manager.visibleOnlineClients.keys &&
                item.libraryGlobalKey !in servers.hiddenLibraries.state.value.hiddenLibraryKeys
        }.map { item ->
            if (item.globalKey == target.globalKey) target else ServerId.tryParse(item.serverId)?.let(servers.manager::client)?.fetchItem(item.id)?.let {
                com.edde746.plezy.model.mergeFetchedMediaItem(it, requireNotNull(ServerId.tryParse(item.serverId)), item)
            } ?: item
        }
        val options = com.edde746.plezy.presentation.browse.copyPlaybackOptions(target, candidates)
        if (options.size < 2) return options.firstOrNull()?.request(request) ?: request
        // Fork: one item's own versions keep upstream's automatic version preference; this is only for real copies.
        if (options.map { it.item.globalKey }.distinct().size < 2) return request
        // Fork: local first, without asking. The copy on a server the user owns (or administers) plays, unless the
        // play started inside that other server's library, which plays what was picked there.
        if (servers.manager.isOwnerOrAdmin(request.serverId) || browsingLibraryOf(target)) return request
        val local = options.firstOrNull { ServerId.tryParse(it.item.serverId)?.let(servers.manager::isOwnerOrAdmin) == true }
        return local?.request(request) ?: request
    }

    private val watch = AppWatchTogether(graph, platform, servers, playbacks.active, playbacks::play, navigator, scope, playbacks.heldForProfile) {
        music.vehicleRestricted
    }
        .also { playbacks.roomRelease = it::releasePlayer }

    /** The Watch Together screen's store ([Route.WatchTogether]), kept while its route is on a stack; null for another route. */
    fun watchTogether(route: Route): WatchTogetherStore? = watch.store(route)

    /** Home's Watch Together toolbar action. */
    val watchToolbar: StateFlow<WatchToolbarUi> get() = watch.toolbar

    /**
     * The room's notices ("Sam paused"), one snackbar each, the next replacing the one showing; the player shows them as
     * its own messages while it is on top.
     */
    val watchNotices: Flow<String> get() = watch.notices

    /**
     * Plays whole lists (a collection, a playlist, a folder, a shuffled show, season or library): the queue goes to the
     * player's queue and its first (or chosen) item to [play]. A shuffle that starts its items over is the session's
     * to apply, from the queue's shuffle and the setting.
     */
    val playQueues = PlayQueueLauncher(
        scope = scope,
        servers = servers.manager,
        playbackState = servers.playbackState,
        shuffleStartsFromBeginning = { graph.data.deviceSettings.value(AppSettings.shuffleStartsFromBeginning) },
        play = { item, _ ->
            val serverId = checkNotNull(item.serverId) { "${item.id} has no server" }
            play(PlayRequest.Item(ServerId(serverId), item.id, item = item))
        },
        // Fork: use session clock for Smart shuffle recency weighting.
        nowSeconds = { graph.clock.now().epochSeconds },
    )

    init {
        val hub = graph.trackers
        scope.launch { profiles.active.map { it?.id }.distinctUntilChanged().collect(hub::onActiveProfileChanged) }
        // Queued tracker writes replay when the app comes back to the front and when the network returns.
        scope.launch { graph.foreground.drop(1).filter { it }.collect { hub.onForeground() } }
        scope.launch { graph.network.map { it.online }.distinctUntilChanged().drop(1).filter { it }.collect { hub.onNetworkRestored() } }
        links.start(
            servers,
            downloadedItems,
            isOffline = { offline },
            plexCatalog = { catalogSources.value.connected.firstOrNull { it.id == CatalogSourceId.PLEX } },
            stopPlayback = ::stopVideo,
            screensFor = ::awaitScreensFor,
            launch = ::launchLink,
            externalPlayerReturn = { url -> externalPlayers?.handleCallbackUrl(url) },
        )
        // The interface language follows the setting at once: every screen redraws in it, Plex clients ask in it. A
        // language set in the system's settings instead ([InterfaceLocale.followSystemSetting]) is stored as the setting.
        val settings = graph.data.deviceSettings
        scope.launch { settings.observe(AppSettings.appLocale).collect(::applyInterfaceLanguage) }
        scope.launch {
            InterfaceLocale.chosen.drop(1).collect { tag ->
                val locale = tag?.let(AppLocale::forTag)
                if (AppLocale.fromStored(settings.value(AppSettings.appLocale)) != locale) settings.set(AppSettings.appLocale, locale?.storedName)
            }
        }
    }

    /**
     * The store of Settings > Services and the screens under it ([Route.Services], [Route.TrackerSettings],
     * [Route.TrackerLibraryFilter]), for the active profile: one store, kept while Services is on a stack; null for
     * another route, or without an active profile.
     */
    fun services(route: Route): TrackerServicesStore? {
        if (route != Route.Services && route !is Route.TrackerSettings && route !is Route.TrackerLibraryFilter) return null
        val profileId = profiles.active.value?.id ?: return null
        val libraries = servers.libraries.state.map { it.libraries }
        return navigator.retain(
            Route.Services,
            SERVICES,
            {
                TrackerServicesStore(
                    profileId, graph.trackers.accounts, graph.data.deviceSettings, libraries, scope,
                    discordOffered = platform.discordPresence != null,
                )
            },
            TrackerServicesStore::release,
        )
    }

    /** Settings' Services row subtitle: the active profile's connected trackers, or the row's description, worded again
     *  when the interface language changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val servicesSummary: StateFlow<String> = combine(
        profiles.active.flatMapLatest { profile -> profile?.let { graph.trackers.accounts.observe(it.id) } ?: flowOf(emptyList()) },
        InterfaceLocale.tag,
    ) { accounts, _ -> servicesRowSubtitle(accounts) }
        .stateIn(scope, SharingStarted.Eagerly, servicesRowSubtitle(emptyList()))

    /**
     * Whether the active profile has a tracker it rates at connected: without one, Rate on a server that keeps favorites
     * but no ratings is a favorite switch in the item's menu ([RateMenuEntries]).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val ratingTrackerConnected: StateFlow<Boolean> =
        profiles.active.flatMapLatest { profile -> profile?.let { graph.trackers.accounts.bindings(it.id) } ?: flowOf(emptyList()) }
            .map { bindings -> bindings.any { it.tracker is Rating } }
            .stateIn(scope, SharingStarted.Eagerly, false)

    /** Whether the active profile has a tracker connected that scores titles: a detail's ratings strip keeps their line. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scoringTrackerConnected: StateFlow<Boolean> =
        profiles.active.flatMapLatest { profile -> profile?.let { graph.trackers.accounts.ratingsSources(it.id) } ?: flowOf(emptyList()) }
            .map { it.isNotEmpty() }
            .stateIn(scope, SharingStarted.Eagerly, false)

    private fun <T> setting(setting: DeviceSetting<T>): StateFlow<T> =
        graph.data.deviceSettings.observe(setting).stateIn(scope, SharingStarted.Eagerly, setting.default)

    /** How cards show items: the episode poster mode, spoilers, watched and unwatched badges. */
    val cardOptions: StateFlow<CardOptions> = combine(
        storedAppearance,
        graph.data.deviceSettings.observe(
            listOf(AppSettings.hideSpoilers, AppSettings.showEpisodeNumberOnCards, AppSettings.showWatchedIndicators, AppSettings.showUnwatchedCount, AppSettings.mergeDuplicateCopies),
        ),
    ) { appearance, values ->
        CardOptions(appearance.episodePosterMode, values[1] as Boolean, values[0] as Boolean, values[2] as Boolean, values[3] as Boolean, mergeDuplicateCopies = values[4] as Boolean, duplicateCopies = duplicateCopies)
    }.stateIn(scope, SharingStarted.Eagerly, CardOptions())

    private val useGlobalHubs = setting(AppSettings.useGlobalHubs)
    private val mutableDiscover = MutableStateFlow(newDiscover(profiles.active.value?.id))

    /** Home's data for the active profile: a new store for each profile, the last one closed. */
    val discover: StateFlow<DiscoverStore> = mutableDiscover.asStateFlow()

    init {
        // "Use Home Layout" switches between the servers' home hubs and per-library hubs: Home reloads its hubs.
        scope.launch {
            graph.data.deviceSettings.observe(AppSettings.useGlobalHubs).drop(1).collect { mutableDiscover.value.load() }
        }
        // A new interface language: Plex answers in it from then on, and Home's rows, titled in the last one (the
        // servers' hub titles, Jellyfin's "Recently Added in …"), load again in it.
        scope.launch {
            InterfaceLocale.tag.drop(1).collect {
                servers.manager.updatePlexLanguage(plexLanguageCode(it))
                mutableDiscover.value.load()
            }
        }
    }

    /**
     * Continue Watching for the system's shelves (the TV launcher, the Top Shelf), with the profile it belongs to: every
     * committed change; null before the first and while no profile is active.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val continueWatching: StateFlow<ContinueWatchingShelf?> = mutableDiscover
        .flatMapLatest { store -> store.shelf.map { items -> store.profileId?.let { id -> items?.let { ContinueWatchingShelf(id, it) } } } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Opening an item, the Continue Watching copy picker, items' and playlists' menus. */
    val mediaActions = MediaActions(
        navigator,
        setting(AppSettings.continueWatchingAction),
        setting(AppSettings.episodeAction),
        copiesOf = { emptyList() },
        play = { item -> ServerId.tryParse(item.serverId)?.let { play(PlayRequest.Item(it, item.id, item = item)) } },
        playTrack = { musicScreens.open(it) },
        openLibrary = { key ->
            libraries()?.selectLibrary(key)
            shell.openAtRoot(TopLevelDestination.LIBRARIES)
        },
        notify = { notify(it) },
        menu = MediaMenu(
            navigator = navigator,
            client = servers.manager::client,
            isOnline = { servers.manager.isClientOnline(it, null) },
            isOwnerOrAdmin = servers.manager::isOwnerOrAdmin,
            activeProfile = { profiles.active.value },
            isOffline = { servers.offlineMode.isOffline.value },
            hasMultipleProfiles = { profiles.profiles.value.size > 1 },
            fresh = servers.watchState::apply,
            watchStateChanges = servers.watchState.changes,
            watchActions = servers.watchActions,
            deletions = servers.deletions,
            libraryRefresh = servers.libraryRefresh,
            removals = servers.removals,
            addedToList = { serverId, listId -> downloads?.controller?.let { scope.launch { it.onAddedToList(serverId, listId) } } },
            play = ::play,
            launchQueue = { launch ->
                when (launch) {
                    is QueueLaunch.Playlist -> if (launch.smart) playQueues.launchSmartShuffledPlaylist(launch.playlist) else playQueues.launchPlaylist(launch.playlist, launch.shuffle, launch.startIndex)
                    is QueueLaunch.Collection -> if (launch.smart) playQueues.launchSmartShuffledCollection(launch.collection) else playQueues.launchCollection(launch.collection, launch.shuffle)
                    is QueueLaunch.ShuffledShow -> if (launch.smart) playQueues.launchSmartShuffledShow(launch.item) else playQueues.launchShuffledShow(launch.item)
                }
            },
            scope = scope,
            providers = listOf(MusicMenuEntries { musicScreens }) + downloads?.let { downloads ->
                listOf(MenuSlot.DOWNLOADS, MenuSlot.LIST_DOWNLOADS).map { DownloadMenuEntries(downloads.controller, downloads.detail, servers.manager::client, it) }
            }.orEmpty() + trackerMenuEntries() + MetadataMenuEntries { metadata },
            playAudioPlaylist = { playlist, shuffle, startIndex ->
                val client = ServerId.tryParse(playlist.serverId)?.let(servers.manager::client)
                    ?: error("No client for ${playlist.serverId}")
                val tracks = client.fetchAllPlaylistItems(playlist.id)
                if (tracks.isNotEmpty()) musicScreens.playTracks(tracks, MusicPlayContext(playlist.title, MusicPlayContextKind.PLAYLIST), startIndex, shuffle)
                tracks.isNotEmpty()
            },
            playExternal = if (externalPlayers == null) null else { item -> (playExternally(externalPlayers, item) as? ExternalLaunchOutcome.NotLaunched)?.message },
            savedVersion = { item -> versionPreferences.saved(item)?.resolveIndex(item.mediaVersions.orEmpty()) },
            currentQuality = { playbacks.defaultQuality() },
            authorizeDelete = { servers.libraryLocks.authorize(com.edde746.plezy.servers.LockGate.DELETE_MEDIA) },
            continueWatchingCopiesOf = { mutableDiscover.value.continueWatchingCopiesOf(it) },
        ),
    )

    /**
     * Plays [item] in the selected external player: the active profile's download of it from the file holding its
     * resume point (with the subtitles saved beside it), else the stream its server resolves for version [mediaIndex]
     * ([mediaSourceId]). A download of another version than that plays unless [strictVersion].
     */
    private suspend fun playExternally(
        players: ExternalPlayerService,
        item: MediaItem,
        mediaIndex: Int = 0,
        mediaSourceId: String? = null,
        strictVersion: Boolean = false,
    ): ExternalLaunchOutcome {
        val serverId = ServerId.tryParse(item.serverId)
        val client = serverId?.let(servers.manager::client)
        if (serverId != null && downloads != null && downloads.controller.getCompletedDownload(buildGlobalKey(serverId, item.id)) != null) {
            val resolver = PlaybackSourceResolver(servers.manager.playbackServers(), downloads.videoSource, servers.cachedPlaybackMetadata)
            val resume = item.viewOffsetMs?.takeIf { it > 0 }?.milliseconds
            val download = resolver.externalPlayerDownload(
                item, client, mediaIndex.takeIf { strictVersion }, mediaSourceId.takeIf { strictVersion }, position = resume,
            )
            if (download != null) {
                val video = download.video
                return players.launch(
                    item, client, video.mediaIndex, video.mediaSourceId, fileUrl(video.path), download.subtitles.map { it.track }, download.partTimeline,
                )
            }
        }
        if (client == null) return ExternalLaunchOutcome.NotLaunched(T.messages.errorLoading(error = T.errors.reasonUnreachable))
        return players.launch(item, client, mediaIndex, mediaSourceId)
    }

    private val mutableRatingSheet = MutableStateFlow<OpenRatingSheet?>(null)

    /** The rating sheet an item menu's Rate opened, which the UIs draw over the app until [closeRatingSheet]; or null. */
    val ratingSheet: StateFlow<OpenRatingSheet?> = mutableRatingSheet.asStateFlow()

    /** Closes the rating sheet; its pending saves still go out. */
    fun closeRatingSheet() {
        mutableRatingSheet.value?.store?.release()
        mutableRatingSheet.value = null
    }

    /**
     * The watchlist button of [route]'s detail page, through the active profile's catalog sources (its state null: no
     * button); none for a page opened from the downloads. Kept with the page's [mediaDetail], whose item it waits for.
     */
    fun detailWatchlist(route: Route.MediaDetail): DetailWatchlistStore? {
        if (route.offline) return null
        val detail = mediaDetail(route) ?: return null
        return navigator.retain(route, DETAIL_WATCHLIST, {
            DetailWatchlistStore(
                {
                    detail.state.first { it.load != SectionLoad.LOADING }
                    detail.menuItem()
                },
                catalog.watchlistCandidates,
                catalog.state.map { it.watchlistCapableSources },
                servers.manager.client(route.serverId),
                scope,
                // An item this session already found no connected source holds gets no place.
                reserved = catalog.state.value.watchlistCapableSources.isNotEmpty() &&
                    catalog.watchlistCandidates.cachedWatchlistCandidatesFor(route.serverId, route.itemId)?.isEmpty() != true,
            )
        }, DetailWatchlistStore::release)
    }

    /** The trackers' entries in the item menus: Rate, and the watchlist through the profile's catalog sources. */
    private fun trackerMenuEntries(): List<MenuEntryProvider> {
        val online = { id: ServerId -> servers.manager.isClientOnline(id, null) }
        return listOf(
            RateMenuEntries(servers.manager::client, online, { ratingTrackerConnected.value }, ::itemUpdated) { item, backend ->
                val profileId = profiles.active.value?.id ?: return@RateMenuEntries
                val store = RatingSheetStore.open(
                    graph.trackers.userRatings, profileId, item, backend, graph.scope,
                    notifyError = { notify(it, isError = true) },
                    // The item's screens show the server's rating: they read it again.
                    onServerRatingChanged = { itemUpdated(item) },
                    onServerFavoriteChanged = { itemUpdated(item) },
                )
                closeRatingSheet()
                mutableRatingSheet.value = OpenRatingSheet(store, item.backend)
            },
            WatchlistMenuEntries(
                candidates = { catalog.watchlistCandidates },
                sources = { catalogSources.value.watchlistCapableSources },
                client = servers.manager::client,
                isOnline = online,
                isOffline = { servers.offlineMode.isOffline.value },
                choose = { mediaActions.menu.askOption(it) },
                scope = scope,
            ),
        )
    }

    /** Tells the screens showing [item] that it changed on its server, so they read it again. */
    private fun itemUpdated(item: MediaItem) {
        val serverId = ServerId.tryParse(item.serverId) ?: return
        servers.libraryContent.notifyChanged(LibraryChangeEvent(serverId, setOfNotNull(item.libraryId), itemsUpdated = true))
        metadata.onEdited(serverId, item.id)
    }

    /** A playlist's screen ([Route.PlaylistDetail]), kept while its route is on a stack; null for another route. */
    fun playlistDetail(route: Route): PlaylistDetailStore? {
        if (route !is Route.PlaylistDetail) return null
        val client = servers.manager.client(route.serverId) ?: return navigator.retained(route, PLAYLIST) as PlaylistDetailStore?
        val menu = mediaActions.menu
        return navigator.retain(route, PLAYLIST, {
            PlaylistDetailStore(
                client = client,
                playlistId = route.playlistId,
                cardOptions = { cardOptions.value },
                fresh = servers.watchState::freshWatchState,
                play = menu::play,
                delete = menu::delete,
                openMenu = { menu.open(it) },
                back = navigator::back,
                message = menu::show,
                parentScope = scope,
                // Fork: wire Smart shuffle action on video playlist detail screens.
                smartShuffle = menu::smartShuffle,
            )
        }, PlaylistDetailStore::close)
    }

    init {
        scope.launch {
            profiles.active.map { it?.id }.distinctUntilChanged().drop(1).collect { id ->
                val previous = mutableDiscover.value
                copyPlayJob?.cancel()
                duplicateCopies.clear()
                mediaActions.dismiss()
                mutableDiscover.value = newDiscover(id)
                previous.close()
                // Another profile's search starts empty.
                (navigator.retained(Route.Search, SEARCH) as SearchStore?)?.clear()
            }
        }
        scope.launch {
            // The store loads once the first bind settles, and again after each later bind: before, the servers may still
            // answer as no profile or the previous one. Without a profile it stays loading (no server can answer yet) until
            // the profile's store replaces it or a server comes online.
            combine(mutableDiscover, profiles.bindState.map { !it.unsettled }.distinctUntilChanged()) { store, settled -> store to settled }
                .collect { (store, settled) -> if (settled) store.load() }
        }
        // The TV's home screen shows Home's Continue Watching.
        HomeScreenSync(
            SystemShelf(platform.homeScreen) { graph.clock.now().toEpochMilliseconds() },
            profiles.active,
            profiles.profiles,
            continueWatching,
            servers.store::client,
            graph.data.deviceSettings,
            scope,
        ).start()
        // Back at the front: stale hubs reload, else Continue Watching refreshes (not on the desktop, whose window comes
        // back on every focus).
        scope.launch {
            graph.foreground.drop(1).filter { it }.collect { mutableDiscover.value.onAppResumed(platform.formFactor != FormFactor.DESKTOP) }
        }
        // The player closed while the app is away (a TV leaving a video past its credits): Continue Watching refreshes
        // (once the playback's last reports are in), so the TV's home screen moves on before the app is back.
        scope.launch {
            playbacks.active.drop(1).filter { it == null && !graph.foreground.value }.collect {
                mutableDiscover.value.refreshContinueWatching()
            }
        }
    }

    /** Fork: Home's "Ready to watch" titles ([refreshReadyToWatch]). */
    private val readyToWatch = MutableStateFlow<List<MediaItem>>(emptyList())
    private var readyToWatchJob: kotlinx.coroutines.Job? = null

    /**
     * Fork: reloads [readyToWatch]: the profile's own Seerr requests that are available, arrived within 30 days, and
     * have an unwatched copy on its servers. Off, or with no Seerr, it empties.
     */
    private fun refreshReadyToWatch() {
        if (readyToWatchJob?.isActive == true) return
        readyToWatchJob = scope.launch {
            val seerr = catalog.state.value.seerr as? SeerrCatalogSource
            val on = graph.data.deviceSettings.observe(AppSettings.homeReadyToWatch).first()
            if (!on || seerr == null) {
                readyToWatch.value = emptyList()
                return@launch
            }
            val found = try {
                val product = seerr.client.session.product
                val since = kotlin.time.Clock.System.now() - 30.days
                val arrived = seerr.requests(take = 30, mine = true).filter { (entry, item) ->
                    item != null && com.edde746.plezy.presentation.seerr.readyToWatch(entry, product, since)
                }
                val match = matcher ?: return@launch
                arrived.mapNotNull { (_, item) -> match.match(item!!).items.firstOrNull { !it.isWatched } }.distinctBy { it.globalKey }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ReadyToWatch", e) { "Loading Ready to watch failed" }
                return@launch
            }
            Log.i("ReadyToWatch") { "Ready to watch: ${found.size} titles" }
            readyToWatch.value = found
        }
    }

    private val activeFriendsFeed: com.edde746.plezy.plex.tv.PlexFriendsActivityFeed by lazy {
        // Fork: use Plex's community GraphQL feed unless a test supplies a fake feed.
        friendsFeed ?: com.edde746.plezy.plex.tv.CommunityPlexFriendsActivityFeed(graph.http, ::serviceLanguage)
    }

    private val friendsRefresh = MutableStateFlow(0)
    // Fork: Friends' activity defaults on for TV and off elsewhere, honoring explicit overrides.
    private val friendsActivityEnabled = combine(
        setting(AppSettings.friendsActivity),
        appearance.map { it.tv }.distinctUntilChanged(),
        AppSettings::friendsActivityOn,
    ).distinctUntilChanged()
    private val friendsActivity = combine(profiles.active.map { it?.id }.distinctUntilChanged(), friendsActivityEnabled, friendsRefresh) { id, enabled, _ -> id to enabled }
        .flatMapLatest { (id, enabled) -> kotlinx.coroutines.flow.flow {
            emit(emptyList<com.edde746.plezy.plex.tv.PlexFriendActivity>())
            if (id != null && enabled && activeFriendsFeed.available) {
                awaitAccounts(id)
                emit(com.edde746.plezy.plex.tv.loadPlexFriendsActivity(true, activeFriendsFeed, ::plexFriendsSession))
            }
        } }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val views = setting(AppSettings.views)
    val homeStudio = setting(AppSettings.homeStudio)
    val homeDesignTheme: String? get() = storedAppearance.value.let {
        if (it.themeMode == com.edde746.plezy.settings.ThemeMode.BASE16) it.base16Scheme else null
    }

    /** Reuse the active session's shelves in Settings without launching another Home or fetching media. */
    fun retainedHome(): HomeStore? = navigator.retained(Route.Home, HOME) as? HomeStore

    /** Home's store, kept while its route is on a stack; null for another route. */
    fun home(route: Route): HomeStore? {
        if (route != Route.Home) return null
        return navigator.retain(route, HOME, {
            HomeStore(
                discover,
                servers.store::client,
                cardOptions,
                setting(AppSettings.showServerNameOnHubs),
                servers.watchState,
                mediaActions,
                navigator,
                libraryRow.state,
                // As the sidebar's library rows.
                selectLibrary = ::pickLibrary,
                scope = scope,
                readyToWatch = readyToWatch,
                refreshReadyToWatch = { refreshReadyToWatch(); friendsRefresh.value++ },
                friendsActivity = friendsActivity,
                freePlex = freeHomeItems,
                resolveFriendLibraryItem = { item ->
                    // Fork: open a friend's activity item from the user's library when matched by Plex guid.
                    matcher?.let { lookup -> kotlinx.coroutines.withTimeoutOrNull(2.seconds) { lookup.match(item).items.firstOrNull() } }
                },
            )
        }, { })
    }

    /**
     * A hub's View all ([Route.HubDetail]), kept while its route is on a stack: a hub of Home, else of the Libraries
     * Recommended tab; null for another route, or a hub neither shows any longer.
     */
    fun hubDetail(route: Route): HubDetailStore? {
        if (route !is Route.HubDetail) return null
        val discover = mutableDiscover.value
        val data = discover.state.value
        val toCard = { item: MediaItem -> item.toCardUi(ServerId.tryParse(item.serverId)?.let(servers.store::client), cardOptions.value) }
        val create: () -> HubDetailStore = if (route.hubId == HomeStore.CONTINUE_WATCHING_ID) {
            {
                HubDetailStore(
                    HomeStore.continueWatchingHub(data.onDeck, data.hasMoreContinueWatching),
                    client = null,
                    loadItems = discover::loadAllContinueWatching,
                    toCard = toCard,
                    parentScope = scope,
                    watchStates = servers.watchStates.events,
                    edited = metadata.edited,
                    clientOf = { item -> ServerId.tryParse(item.serverId)?.let(servers.store::client) },
                    removals = servers.removals.events,
                )
            }
        } else {
            val hub = data.hubs.firstOrNull { hubKey(it.serverId, it.id) == route.hubId } ?: libraries()?.recommended()?.hub(route.hubId)
                ?: detailRelatedHub(route.hubId)
            if (hub == null) return navigator.retained(route, HUB_DETAIL) as HubDetailStore?
            {
                HubDetailStore(
                    hub,
                    hub.serverId?.let { ServerId.tryParse(it) }?.let(servers.store::client),
                    null,
                    toCard,
                    scope,
                    watchStates = servers.watchStates.events,
                    edited = metadata.edited,
                    removals = servers.removals.events,
                )
            }
        }
        return navigator.retain(route, HUB_DETAIL, create, HubDetailStore::close)
    }

    /** The related hub [key] of a detail on the shown stack (its View all opens over it). */
    private fun detailRelatedHub(key: String): MediaHub? = navigator.backStack.value.asReversed()
        .filterIsInstance<Route.MediaDetail>()
        .firstNotNullOfOrNull { (navigator.retained(it, DETAIL) as MediaDetailStore?)?.relatedHub(key) }

    private fun newDiscover(profileId: String?) = DiscoverStore(
        servers = servers.manager,
        aggregation = servers.aggregation,
        hiddenLibraries = servers.hiddenLibraries,
        libraries = servers.libraries.state.map { it.libraries }.stateIn(scope, SharingStarted.Eagerly, servers.libraries.libraries),
        onlineServerChanges = servers.store.onlineServersChanges,
        watchStates = servers.watchStates,
        deletions = servers.deletions,
        removals = servers.removals.events,
        libraryContent = servers.libraryContent,
        profileId = profileId,
        // Fork: reuse the existing settings observation; smart shelves add no database observer during playback.
        smartOptions = storedAppearance.map { it.smartHomeOptions },
        isProfileBinding = { profiles.bindState.value.unsettled },
        useGlobalHubs = { useGlobalHubs.value },
        // A server's push waits while video plays: the playback path stays quiet.
        isRefreshBlocked = { Route.Player in navigator.stacks.value },
        parentScope = scope,
        watchState = servers.watchState,
        awaitPlaybackReports = playbacks::awaitEnded,
    )

    /** Where the sign-in, profile and connection screens lead, and the PIN they ask for ([Onboarding.pin]). */
    val onboarding = Onboarding(
        navigator,
        platform::openUrl,
        platform::closeInAppBrowser,
        platform::exit,
        { appearance.value.tv },
        activeProfileId = { servers.profiles.active.value?.id },
        awaitEntry = ::awaitEntry,
    )

    /** The profile menu's Reconnect. */
    val reconnect = ReconnectStore(servers.profiles, servers.manager, servers.store, servers.connectivity, scope)

    init {
        servers.profiles.pinPrompt = onboarding.pin::ask
        servers.lockPinPad = onboarding.pin
        // Fork: when the app lock closes again (the app left the foreground, idle, the lock icon), screens that may show a
        // "Requires PIN" library's titles, or a gated screen, start anew; the player and a switch's picker stay.
        scope.launch {
            var wasOpen = false
            servers.libraryLocks.state.collect { lock ->
                // The first read of the stored lock isn't a relock.
                if (!lock.isInitialized) return@collect
                val relocked = wasOpen && lock.isLocked
                wasOpen = lock.unlocked
                if (!relocked) return@collect
                // A paused title from a "Requires PIN" library doesn't wait in the player for whoever comes back.
                val closePlayer = lock.closesPlayback(player.value?.request)
                if (closePlayer) stopVideo()
                navigator.restart { route ->
                    keptOnRelock(route) && !lock.blocksRoute(route) && !(closePlayer && route == Route.Player)
                }
                if (lock.blocksRoute(navigator.stacks.value.current.first())) navigator.pick(com.edde746.plezy.presentation.navigation.TopLevelDestination.HOME)
            }
        }
        // Fork: a gated screen asks for the PIN first and opens once unlocked. With no profile active (signed out) no one
        // is in the app to lock out, so sign-in stays open.
        navigator.guard = { route ->
            val lock = servers.libraryLocks.snapshot()
            if (lock.activeProfileId == null || !lock.blocksRoute(route)) {
                true
            } else {
                scope.launch {
                    if (servers.libraryLocks.unlock() == com.edde746.plezy.servers.LibraryUnlockResult.UNLOCKED) navigator.navigate(route)
                }
                false
            }
        }
    }

    private fun keptOnRelock(route: Route): Boolean = route == Route.Player || route == Route.NowPlaying || route == Route.Settings ||
        route is Route.SettingsPage || route is Route.ProfilePicker || com.edde746.plezy.presentation.navigation.routeLock(route) != null

    /** Fork: the lock icon: closes an open lock, else asks the PIN (or sets the lock up). */
    fun toggleAppLock() {
        scope.launch { servers.libraryLocks.toggle() }
    }

    /** Fork: the library locks, for Settings → Libraries. */
    val libraryLocks: com.edde746.plezy.servers.LibraryLockStore get() = servers.libraryLocks

    /**
     * Shows Settings (the user menu, the desktop's Settings chord): its tab, so a second Settings never stacks. Refused
     * while the player shows: false then.
     */
    fun openSettings(): Boolean {
        if (Route.Player in navigator.stacks.value) return false
        shell.select(TopLevelDestination.SETTINGS)
        return true
    }

    /** Home's user menu: the other profiles to switch to, Manage profiles, Settings, Log out. */
    val userMenu = UserMenuStore(profiles, removal, servers.connections, servers.bindings, onboarding.pin, onboarding, { openSettings() }, scope)

    /** Home's Server Tasks button and panel, over the online Plex servers' tasks. */
    val serverTasks = ServerTasksStore(serverTaskServers ?: PlexServerTasks(servers.manager, servers.store), appearance.map { it.formFactor }, scope)

    /** The sign-in [signInAgain] opened last, and the server it signs in again to. */
    private val reauth = MutableStateFlow<Pair<Route, ServerId>?>(null)

    /**
     * The banner over the app's screens while a server refuses the account; null while none does. While Sign in again is
     * open for an expired server, the banner above it doesn't offer it again for that server.
     */
    val authErrorBanner: StateFlow<AuthErrorBannerUi?> = run {
        fun banner() = authErrorBanner(servers.store.state.value, reauthOpenFor())
        combine(servers.store.state, navigator.stacks, reauth) { _, _, _ -> banner() }
            .stateIn(scope, SharingStarted.Eagerly, banner())
    }

    private fun reauthOpenFor(): Set<ServerId> =
        reauth.value?.takeIf { (route, _) -> route in navigator.stacks.value }?.let { setOf(it.second) }.orEmpty()

    /**
     * The banner's Sign in again, for the first server that refused the account's token: a Jellyfin or Emby server's
     * sign-in with its address and user filled in; a Plex server's account by PIN. Done, it closes back to this screen.
     */
    fun signInAgain() {
        val serverId = servers.store.state.value.authErrorServerIds.firstOrNull()
        val connection = serverId?.let { (servers.manager.client(it) as? MediaBrowserServerClient)?.connection as? JellyfinConnection }
        val route = when {
            connection != null -> Route.AddMediaBrowser(connection.dialect, profileId = null, url = connection.baseUrl, username = connection.userName)
            serverId != null -> Route.AddPlexAccount(profileId = null)
            else -> Route.AddConnection(profileId = null)
        }
        reauth.value = serverId?.let { route to it }
        navigator.navigate(route)
    }

    /** The first sign-in's store, kept while [route] is on a stack; null for another route. */
    fun signIn(route: Route): SignInStore? = (route as? Route.SignIn)?.let {
        navigator.retain(it, ACCOUNTS, { SignInStore(profiles, onboarding, onboarding.recoveryRequired, scope) }, SignInStore::close)
    }

    fun profilePicker(route: Route): ProfilePickerStore? = (route as? Route.ProfilePicker)?.let {
        navigator.retain(it, ACCOUNTS, {
            ProfilePickerStore(it, profiles, removal, servers.connections, servers.bindings, onboarding.pin, onboarding, scope)
        }, ProfilePickerStore::close)
    }

    fun addProfile(route: Route): AddProfileStore? = (route as? Route.AddProfile)?.let {
        navigator.retain(it, ACCOUNTS, { AddProfileStore(profiles, onboarding.pin, onboarding, scope) }, AddProfileStore::close)
    }

    fun profileDetail(route: Route): ProfileDetailStore? = (route as? Route.ProfileDetail)?.let {
        navigator.retain(it, ACCOUNTS, {
            ProfileDetailStore(it, profiles, removal, servers.connections, servers.bindings, onboarding.pin, onboarding, scope)
        }, ProfileDetailStore::close)
    }

    /** Add connection's title and cards; null for another route. */
    fun addConnection(route: Route): Pair<String, List<AddConnectionOption>>? = (route as? Route.AddConnection)?.let { add ->
        addConnectionOptions(add, add.profileId?.let { id -> profiles.profiles.value.firstOrNull { it.id == id }?.displayName })
    }

    fun addPlexAccount(route: Route): AddPlexAccountStore? = (route as? Route.AddPlexAccount)?.let {
        navigator.retain(it, ACCOUNTS, { AddPlexAccountStore(it, profiles, onboarding, scope) }, AddPlexAccountStore::close)
    }

    fun addMediaBrowser(route: Route): AddMediaBrowserStore? = (route as? Route.AddMediaBrowser)?.let {
        navigator.retain(it, ACCOUNTS, { AddMediaBrowserStore(it, profiles, servers.connections, onboarding, scope) }, AddMediaBrowserStore::close)
    }

    fun editConnection(route: Route): EditConnectionStore? = (route as? Route.EditConnection)?.let {
        navigator.retain(it, ACCOUNTS, {
            EditConnectionStore(it, profiles, servers.connections, graph.http, onboarding, scope)
        }, EditConnectionStore::close)
    }

    fun borrowConnection(route: Route): BorrowStore? = (route as? Route.BorrowConnection)?.let {
        navigator.retain(it, ACCOUNTS, { BorrowStore(it, profiles, onboarding.pin, onboarding, scope) }, BorrowStore::close)
    }

    /** The server a music cast to this device plays from ([AppCast]): in memory only, found before the registered ones. */
    private var castMusicServer: MediaBackend? = null

    private fun castMusicServer(serverId: ServerId): MediaBackend? = castMusicServer?.takeIf { it.serverId == serverId }

    /**
     * The music session: its own audio player, queue and OS media controls, over the servers' clients and the shared
     * source resolver and progress reports. It follows the active profile: a switch saves and ends the previous
     * profile's session and brings back the new one's, parked paused.
     */
    val music: MusicPlaybackService = run {
        val registered = servers.manager.playbackServers()
        val playbackServers = object : PlaybackServers by registered {
            override fun client(serverId: ServerId): MediaBackend? = castMusicServer(serverId) ?: registered.client(serverId)

            override fun isServerVisible(serverId: ServerId): Boolean = castMusicServer(serverId) != null || registered.isServerVisible(serverId)

            override fun isClientOnline(serverId: ServerId): Boolean = castMusicServer(serverId) != null || registered.isClientOnline(serverId)
        }
        MusicPlaybackService(
            scope = graph.scope,
            audioPlayerFactory = platform::createMusicAudioPlayer,
            resolver = musicSources ?: PlaybackMusicSourceResolver(
                PlaybackSourceResolver(playbackServers, downloads?.videoSource ?: NoDownloadedVideos, servers.cachedPlaybackMetadata),
                { graph.data.deviceSettings.value(AppSettings.musicQualityPreset) },
            ),
            clients = { castMusicServer(it) ?: servers.manager.client(it) },
            settings = graph.data.deviceSettings,
            coordinator = graph.playbackCoordinator,
            foreground = graph.foreground,
            formFactor = platform.formFactor,
            appleAudioOutput = appleAudioOutput,
            system = platform.musicSystem,
            controls = platform.musicControls,
            discord = platform.discordPresence,
            discordPosters = graph.discordPosters,
            notifier = servers.watchStates,
            offlineQueue = OfflineProgressQueue { serverId, itemId, viewOffsetMs, durationMs ->
                servers.offlineWatchSync.queueProgressUpdate(serverId, itemId, viewOffsetMs, durationMs)
            },
        )
    }

    /** Quiet show themes use their own audio core and never join or interrupt the user's music queue. */
    val themeMusic = ThemeMusicPlayer(
        scope = graph.scope,
        audioPlayerFactory = platform::createMusicAudioPlayer,
        settings = graph.data.deviceSettings,
        music = music.state,
        foreground = graph.foreground,
        playbackActive = player.map { it != null }.stateIn(scope, SharingStarted.Eagerly, player.value != null),
        coordinator = graph.playbackCoordinator,
    )

    /** Resolves only a Plex show or season's server-relative theme path; movies and episodes never get one. */
    fun themeMusicSource(item: MediaItem?): ThemeMusicSource? {
        if (item == null) return null
        val path = when (item.kind) {
            MediaKind.SHOW -> item.themePath
            MediaKind.SEASON -> item.themePath ?: item.parentThemePath ?: item.grandparentThemePath
            else -> null
        } ?: return null
        val client = ServerId.tryParse(item.serverId)?.let(servers.manager::client) as? PlexClient ?: return null
        return ThemeMusicSource(client.absoluteUrl(path), client.streamHeaders)
    }

    init {
        scope.launch {
            profiles.hydrated.first { it }
            profiles.active.map { it?.id }.distinctUntilChanged().collect { profileId ->
                music.switchProfile(profileId?.let { MusicSessionStore(graph.data.musicSessions, it) })
            }
        }
    }

    /**
     * Fork: a title asked for by name ("play X") that no server has: with Seerr connected, its Seerr page opens so it
     * can be requested. Whether it did.
     */
    private suspend fun offerRequest(link: DeepLink.Play, reason: PlayLinkFailure): Boolean {
        val query = (link.target as? PlayTarget.Query)?.text ?: return false
        if (reason != PlayLinkFailure.NOT_FOUND) return false
        val seerr = catalog.state.value.seerr as? SeerrCatalogSource ?: return false
        val item = try {
            seerr.searchRequestable(query, limit = 1).firstOrNull()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("VoiceRequest", e) { "Seerr search for a voice request failed" }
            null
        } ?: return false
        navigator.navigate(Route.CatalogDetail(item))
        return true
    }

    /** Acts on [link] in the active profile, its profile already applied. */
    private suspend fun launchLink(link: DeepLink, resolver: PlayLinkResolver) {
        when (link) {
            is DeepLink.Open, is DeepLink.ExternalPlayerReturn -> Unit
            is DeepLink.Play -> when (val resolution = resolver.resolve(link)) {
                is PlayLinkResolution.Failure -> if (!offerRequest(link, resolution.reason)) links.report(resolution.reason)
                // Replaces whatever plays.
                is PlayLinkResolution.Item -> resolution.item.let { item ->
                    play(PlayRequest.Item(ServerId(item.serverId!!), item.id, item, offline = resolution.offline, showPlay = resolution.showPlay))
                }
                // The queue reports its own failures, as a shuffle from the show's page does.
                is PlayLinkResolution.Shuffle -> playQueues.launchShuffledShow(resolution.item).await().message?.let(links::report)
            }
            // Replaces whatever plays, as tuning from the guide does.
            is DeepLink.Live -> when (val result = link.channelLink.resolve(servers.store, isOffline = offline)) {
                is LiveTvLaunchResult.Ready -> playLive(result.launch)
                is LiveTvLaunchResult.Failed -> links.report(result.message)
            }
        }
    }

    /**
     * The music screens' ground: the [music] session, the servers, the navigator. Their stores come from
     * [musicNowPlaying], [musicAlbum], [musicArtist] and [musicPlaylist] (kept while their routes are on a stack) and
     * [musicMiniPlayer] (the app's).
     */
    val musicScreens = MusicScreens(
        playback = music,
        navigator = navigator,
        clients = servers.manager::client,
        serverOnline = servers.manager::isServerOnline,
        tv = platform.formFactor == FormFactor.TV,
        offline = combine(availability, servers.offlineMode.isOffline) { shown, noServer -> shown.offline || noServer }
            .stateIn(scope, SharingStarted.Eagerly, availability.value.offline || servers.offlineMode.isOffline.value),
        sleepTimerMinutes = setting(AppSettings.sleepTimerDuration),
        parentScope = scope,
        downloads = downloads?.let { ControllerMusicDownloads(it.controller, it.detail) },
    )

    /** The mini-player and the TV rail's Now Playing item. */
    val musicMiniPlayer: MiniPlayerStore = musicScreens.miniPlayer()

    fun musicNowPlaying(): NowPlayingStore? = navigator.retain(Route.NowPlaying, MUSIC, musicScreens::nowPlaying, NowPlayingStore::close)

    fun musicAlbum(route: Route.MusicAlbum): AlbumStore? = navigator.retain(route, MUSIC, { musicScreens.album(route) }, AlbumStore::close)

    fun musicArtist(route: Route.MusicArtist): ArtistStore? = navigator.retain(route, MUSIC, { musicScreens.artist(route) }, ArtistStore::close)

    fun musicPlaylist(route: Route.MusicPlaylist): MusicPlaylistStore? =
        navigator.retain(route, MUSIC, { musicScreens.playlist(route, mediaActions.menu::delete) }, MusicPlaylistStore::close)

    /**
     * Plays a library copy's own [trailer] (an item of a bound server) in the player: what a catalog title's Watch
     * trailer plays first. False when the item has no server.
     */
    fun playLibraryTrailer(trailer: MediaItem): Boolean {
        val serverId = trailer.serverId ?: return false
        play(PlayRequest.Item(ServerId(serverId), trailer.id, trailer))
        return true
    }

    /** Casting: allowed here as the setting says, its default following the layout (a phone in Force TV mode is a TV). */
    private val cast = AppCast(
        graph, platform, servers, playbacks, music, navigator,
        allowed = combine(graph.data.deviceSettings.observe(AppSettings.allowCasting), appearance) { stored, shown ->
            AppSettings.castingAllowed(stored, shown.formFactor)
        },
        setMusicServer = { server ->
            castMusicServer = server
            music.persistsSession = server == null
        },
        parentScope = scope,
    )

    /** This device as a cast sender: the picker, the target and its controls. */
    val castSender: CastSender get() = cast.sender

    /** This device as a cast receiver: its pairing prompt and the player's "Casting from" line. */
    val castReceiver: CastReceiver get() = cast.receiver

    /**
     * A cast receiver that isn't this device, living as long as this session: [device], playing through [playback],
     * announced through [discovery]. Development tools stand one in for a second device.
     */
    fun castPeerReceiver(device: CastPeerInfo, playback: CastPlayback, discovery: CastDiscovery): CastReceiver =
        cast.peerReceiver(device, playback, discovery)

    /** A cast sender that isn't this device, casting with this session's server access: as [castPeerReceiver]. */
    fun castPeerSender(device: CastPeerInfo, discovery: CastDiscovery): CastSender = cast.peerSender(device, discovery)

    /** The Git sync settings store is only made when its page opens. */
    val settingsSyncStore by lazy { SettingsSyncStore(settingsSync, ::reloadLibraries, scope) }

    /** Fork: the guided Backup & Sync page's UI-neutral store. */
    val backupStore by lazy {
        BackupStore(backupDestinations, backupService, backupScheduler, graph.data.deviceSettings, settingsSync, settingsSyncStore, ::reloadLibraries, scope)
    }

    /** The settings pages' stores. */
    val settings: SettingsStores = SettingsStores(graph, platform, SessionSettings(), scope, externalPlayers = externalPlayers)

    /** Opens the web link [url] outside the app ([AppPlatform.openUrl]); any other link is dropped. */
    fun openUrl(url: String) {
        if (WebUrl.isWeb(url)) platform.openUrl(url)
    }

    private val mutableNotice = MutableStateFlow<MenuMessage?>(null)

    /**
     * A message over the app (an edit saved or failed, a sheet's parting word), outliving the screen that showed it;
     * null while none shows. [MenuMessage.isError] ones read as errors.
     */
    val notice: StateFlow<MenuMessage?> = mutableNotice.asStateFlow()

    /** Shows [text] over the app ([notice]), as an error when [isError]. */
    fun notify(text: String, isError: Boolean = false) {
        mutableNotice.value = MenuMessage(text, isError)
    }

    /** The [notice] showed: the UI clears it. */
    fun noticeShown() {
        mutableNotice.value = null
    }

    init {
        // The downloads' own messages: watched downloads removed ("Auto-removed: …") and episodes a sync rule queued.
        downloads?.controller?.let { controller ->
            scope.launch { merge(controller.autoRemovedMessages, controller.syncMessages).collect(::notify) }
        }
    }

    private val recentTags = RecentTags(graph.data.profileSettings)

    /** Metadata editing: an item's Edit, Quick Tag, Match and Unmatch, the editor's and the match screen's stores. */
    val metadata: MetadataEditing = MetadataEditing(
        deps = MetadataEditDeps(
            client = servers.manager::client,
            recentTags = { serverId, fieldId ->
                profiles.active.value?.id?.ifEmpty { null }?.let { recentTags.recentTags(it, serverId, fieldId) }.orEmpty()
            },
            addRecentTags = { tags, serverId, fieldId ->
                profiles.active.value?.id?.ifEmpty { null }?.let { recentTags.addRecentTags(tags, it, serverId, fieldId) }
            },
            notify = ::notify,
            close = { navigator.pop(it) },
            edited = { serverId, itemId -> metadata.onEdited(serverId, itemId) },
        ),
        navigator = navigator,
        isOwnerOrAdmin = servers.manager::isOwnerOrAdmin,
        activeProfile = { profiles.active.value },
        scope = scope,
    )

    init {
        scope.launch { metadata.edited.collect { mutableDiscover.value.refreshEdited(it.serverId, it.itemId) } }
    }

    /**
     * Ends the app for a quit (the window closed, the app told to quit), before [close]: the playback stops and its last
     * reports go out, then the trackers hear the stop, each waited for up to [EXIT_STEP_TIMEOUT].
     */
    suspend fun shutdownForExit(): Unit = withContext(Dispatchers.Main.immediate) {
        if (withTimeoutOrNull(EXIT_STEP_TIMEOUT) { playbacks.shutdownVideo() } == null) {
            Log.w(TAG) { "the playback's last reports didn't finish within $EXIT_STEP_TIMEOUT of the quit" }
        }
        // The hub bounds its own stop by the same time.
        trackersStopped = true
        graph.trackers.shutdown()
    }

    /** [shutdownForExit] stopped the trackers: [close] leaves them be. */
    private var trackersStopped = false

    /**
     * Ends the playback (the trackers' too), releases the screens' stores, the music session, the profile's accounts,
     * the downloads and the servers. Later calls do nothing.
     */
    fun close() {
        watch.close()
        playbacks.close()
        closeRatingSheet()

        reconnect.close()
        shell.close()
        musicMiniPlayer.close()
        navigator.close()
        music.close()
        downloads?.close()
        cast.close()
        // Fork: stop remote-control server and DNS-SD advertisement on session close.
        controlAdvertisement?.close()
        controlAdvertisement = null
        controlServer?.close()
        controlServer = null
        mutableDiscover.value.close()
        settings.close()
        servers.close()
        // The open playback's stop goes out, within the hub's own time limit, in the app's scope.
        if (!trackersStopped) graph.scope.launch { graph.trackers.shutdown() }
        supporter.close()
        scope.cancel()
        matcher?.dispose()
        catalog.release()
        seerr.close()
    }

    /** The active profile's Plex identity and token, the Home user's own when it holds one. */
    private suspend fun activePlexToken(): ActivePlexToken? {
        val active = profiles.active.value
        val bindings = active?.let { servers.bindings.listForProfile(it.id) }.orEmpty()
        val identity = resolveActivePlexIdentity(active, bindings, servers.connections.list()) ?: return null
        return resolveActivePlexToken(identity, active, bindings, allowAccountTokenForHomeUser = true)?.takeIf { it.token.isNotEmpty() }
    }

    private suspend fun plexDiscoverSession(): PlexDiscoverSession? {
        val token = activePlexToken() ?: return null
        return PlexDiscoverSession(token.token, servers.identity.getOrCreateClientIdentifier()).takeIf { it.isUsable }
    }

    /** Fork: active Plex user's own session for friends' activity; never borrows the owner's token for a restricted Home user. */
    private suspend fun plexFriendsSession(): PlexDiscoverSession? {
        val active = profiles.active.value
        val bindings = active?.let { servers.bindings.listForProfile(it.id) }.orEmpty()
        val identity = resolveActivePlexIdentity(active, bindings, servers.connections.list()) ?: return null
        val token = resolveActivePlexToken(identity, active, bindings, allowAccountTokenForHomeUser = false)
            ?.takeIf { it.token.isNotEmpty() } ?: return null
        return PlexDiscoverSession(token.token, servers.identity.getOrCreateClientIdentifier()).takeIf { it.isUsable }
    }

    /** The interface language as Plex Discover and Seerr take it: `zh-TW` for Traditional Chinese, else its language code. */
    private fun serviceLanguage(): String {
        val shown = Locales.resolve(T.locale)
        return if (shown == "zh-Hant") "zh-TW" else shown.substringBefore('-')
    }

    private fun detailDeps() = DetailDeps(
        copiesOf = { target ->
            if (!cardOptions.value.mergeDuplicateCopies) emptyList() else {
                val known = duplicateCopies.copiesOf(target).toMutableList()
                val source = ServerId.tryParse(target.serverId)?.let(servers.manager::client)
                // Fork: details opened by a deep link may not have passed through a merged browse row.
                // Use the same verified Plex lookups as playback, off the critical page-loading path.
                if (source != null && target.copyIdentityKeys().isNotEmpty()) try {
                    if (target.isMovie) {
                        val ids = source.fetchExternalIds(target.id) ?: com.edde746.plezy.model.ExternalIds()
                        known += servers.aggregation.findByExternalIdsAcrossServers(ids, target.kind,
                            servers.manager.visibleOnlineClients.keys, plexGuid = target.guid?.takeIf { it.startsWith("plex://") }).items
                    } else if (target.isEpisode && target.parentIndex != null && target.index != null) {
                        val ids = target.grandparentId?.let { source.fetchExternalIds(it) } ?: com.edde746.plezy.model.ExternalIds()
                        known += servers.aggregation.findTitleCopiesAcrossServers(com.edde746.plezy.model.TitleQuery.episode(
                            target.grandparentTitle.orEmpty(), target.parentIndex, target.index, showIds = ids)).items
                    }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { /* Known copies remain available when discovery fails. */ }
                known.distinctBy { it.globalKey }.filter { copy ->
                    ServerId.tryParse(copy.serverId) in servers.manager.visibleOnlineClients.keys &&
                        copy.libraryGlobalKey !in servers.hiddenLibraries.state.value.hiddenLibraryKeys
                }.map { copy ->
                    val id = ServerId.tryParse(copy.serverId)
                    val client = id?.let(servers.manager::client)
                    if (client == null || copy.globalKey == target.globalKey) copy else {
                        try { client.fetchItem(copy.id)?.let { com.edde746.plezy.model.mergeFetchedMediaItem(it, id, copy) } ?: copy }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { copy }
                    }
                }
            }
        },
        client = { servers.manager.client(it)?.let(detailClientStandIn) },
        watchActions = servers.watchActions,
        watchState = servers.watchState,
        watchEvents = servers.watchStates.events,
        deletions = servers.deletions.events,
        removals = servers.removals.events,
        play = ::play,
        cardOptions = { cardOptions.value },
        tv = appearance.value.tv,
        communityRatings = { item, client ->
            profiles.active.value?.id?.let { profileId ->
                graph.trackers.ratings.forLibraryItem(profileId, item, client)
            } ?: emptyFlow()
        },
        scoringTrackers = { scoringTrackerConnected.value },
        downloads = downloads?.let { ControllerDetailDownloads(it.controller, it.detail) },
        shuffle = playQueues::launchShuffledShow,
        // Fork: wire Smart shuffle action on show detail screens.
        smartShuffle = playQueues::launchSmartShuffledShow,
        previewTracks = { item, client, fetched -> previewDetailTracks(item, client, versionPreferences, fetched) },
        savedVersion = { item -> versionPreferences.saved(item)?.resolveIndex(item.mediaVersions.orEmpty()) },
        currentQuality = { playbacks.defaultQuality() },
        trackInvalidations = graph.data.deviceSettings.observe(AppSettings.mediaVersionPreferences).drop(1),
        offline = downloads?.let { DownloadsOfflineDetail(it.controller, servers.offlineWatch) },
        edited = metadata.edited,
        deviceOffline = { !servers.offlineMode.state.value.connectivity.hasNetwork },
        pruneDistantSeasons = appearance.value.tv && platform.lowEndHardware,
        seasonPostersOnTabs = { seasonPostersOnTabs.value },
        playingKey = playingKey,
        awaitPlaybackReports = playbacks::awaitEnded,
        placeIn = navigator::placeIn,
        requests = graph.requestDispatcher,
    )

    private val seasonPostersOnTabs = graph.data.deviceSettings.observe(AppSettings.showSeasonPostersOnTabs)
        .stateIn(scope, SharingStarted.Eagerly, false)

    private val versionPreferences = MediaVersionPreferences(graph.data.deviceSettings)

    /** The detail store of [route], kept while the route is on a stack. */
    fun mediaDetail(route: Route.MediaDetail): MediaDetailStore? =
        navigator.retain(route, DETAIL, { MediaDetailStore(route, detailDeps(), scope) }, MediaDetailStore::close)

    /** The actor screen's store of [route]. */
    fun person(route: Route.Person): PersonStore? = navigator.retain(
        route,
        DETAIL,
        { PersonStore(route, servers.manager.client(route.serverId), { cardOptions.value }, ::localToday, scope) },
        PersonStore::close,
    )

    /** The collection screen's store of [route]. */
    fun collection(route: Route.CollectionDetail): CollectionStore? = navigator.retain(
        route,
        DETAIL,
        {
            CollectionStore(
                route,
                servers.manager.client(route.serverId),
                { cardOptions.value },
                playQueues::launchCollection,
                servers.libraryRefresh.collectionsChanged,
                scope,
                offline = downloads?.let { DownloadsOfflineCollection(it.controller, servers.watchActions, { servers.offlineMode.isOffline.value }) { servers.libraryLocks.authorize(com.edde746.plezy.servers.LockGate.DELETE_MEDIA) } },
                removals = servers.removals.events,
                // Fork: wire Smart shuffle action on collection detail screens.
                launchSmartShuffle = playQueues::launchSmartShuffledCollection,
            )
        },
        CollectionStore::close,
    )

    private val suggestionsLock = kotlinx.coroutines.sync.Mutex()
    private var suggestionsKey: List<Any?>? = null
    private var suggestionsAt = 0L
    private var suggestionsCache = com.edde746.plezy.presentation.search.SearchSuggestions()

    /** Fork: one cached landing load per profile, source and visible library set, refreshed lazily after five minutes. */
    suspend fun searchSuggestions(): com.edde746.plezy.presentation.search.SearchSuggestions = suggestionsLock.withLock {
        servers.hiddenLibraries.ensureInitialized()
        val key = listOf(profiles.active.value?.id, catalog.state.value.seerr, servers.libraries.state.value.libraries,
            servers.hiddenLibraries.hiddenLibraryKeys.toSet(), offline)
        val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
        if (key == suggestionsKey && now - suggestionsAt in 0..300_000) return@withLock suggestionsCache
        loadSearchSuggestions().also {
            suggestionsCache = it
            suggestionsKey = key
            suggestionsAt = now
        }
    }

    /** Fork: a bounded cache fill; no timers or per-card requests. Hidden libraries stay hidden. */
    private suspend fun loadSearchSuggestions(): com.edde746.plezy.presentation.search.SearchSuggestions = kotlinx.coroutines.coroutineScope {
        if (offline) return@coroutineScope com.edde746.plezy.presentation.search.SearchSuggestions()
        val trending = async {
            try {
                kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    (catalog.state.value.seerr as? SeerrCatalogSource)?.fetchRow(com.edde746.plezy.catalog.CatalogRowId.TRENDING, 1, 12)?.items?.take(12)
                }.orEmpty()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
        }
        servers.hiddenLibraries.ensureInitialized()
        val visible = servers.libraries.state.value.libraries.filter {
            it.globalKey !in servers.hiddenLibraries.hiddenLibraryKeys && (it.kind == MediaKind.MOVIE || it.kind == MediaKind.SHOW)
        }.take(3)
        val genres = visible.map { library -> async {
            try {
                val server = ServerId.tryParse(library.serverId) ?: return@async emptyList()
                kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    servers.manager.client(server)?.fetchLibraryGenres(library.id, library.kind)?.take(12)?.map {
                        com.edde746.plezy.presentation.search.SearchGenre(it.title, library.globalKey, it.filterValue)
                    }
                }.orEmpty()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
        } }.flatMap { it.await() }.distinctBy { it.title.lowercase() }.take(12)
        com.edde746.plezy.presentation.search.SearchSuggestions(genres, trending.await())
    }

    /** Fork: opens a suggestion in its own library's Browse view. */
    fun openSearchGenre(genre: com.edde746.plezy.presentation.search.SearchGenre) {
        pickLibrary(genre.libraryKey)
        libraries()?.let { store ->
            store.selectLibrary(genre.libraryKey, restoreTab = false)
            store.openGenre(genre.filterValue)
        }
    }

    /** Fork: a Seerr-only discovery store, separate from Explore's selected catalog source. */
    fun seerrBrowse(): com.edde746.plezy.presentation.seerr.SeerrBrowseStore? {
        val source = catalog.state.value.seerr as? SeerrCatalogSource ?: return null
        return navigator.retain(Route.SeerrRequests, "seerrBrowse:${source.hashCode()}", {
            com.edde746.plezy.presentation.seerr.SeerrBrowseStore(
                com.edde746.plezy.presentation.seerr.SeerrBrowseChoice("trending", T.explore.rows.trending),
                { choice, page ->
                    if (choice.filter != null) source.discover(choice.movie, choice.filter, choice.id, page)
                    else source.fetchRow(when (choice.key) {
                        "movies" -> com.edde746.plezy.catalog.CatalogRowId.POPULAR_MOVIES
                        "tv" -> com.edde746.plezy.catalog.CatalogRowId.POPULAR_SHOWS
                        "upcomingMovies" -> com.edde746.plezy.catalog.CatalogRowId.UPCOMING_MOVIES
                        "upcomingTv" -> com.edde746.plezy.catalog.CatalogRowId.UPCOMING_SHOWS
                        else -> com.edde746.plezy.catalog.CatalogRowId.TRENDING
                    }, page, 20)
                }, scope)
        }, com.edde746.plezy.presentation.seerr.SeerrBrowseStore::close)
    }

    /** The Search destination's store. */
    fun search(route: Route): SearchStore? {
        if (route != Route.Search) return null
        val historyScope = servers.profiles.active.value?.let { com.edde746.plezy.profiles.profileUserScope(it.id) }
        val deps = SearchDeps(
            loadRecent = { historyScope?.let { graph.data.profileSettings.value(it, com.edde746.plezy.settings.ProfileSettings.recentSearches) }.orEmpty() },
            saveRecent = { terms -> historyScope?.let { graph.data.profileSettings.set(it, com.edde746.plezy.settings.ProfileSettings.recentSearches, terms) }; Unit },
            serverLabel = { id -> servers.manager.serverDisplayName(id) },
            search = { query, hidden ->
                servers.aggregation.searchAcrossServers(query, hiddenLibraryKeys = hidden, serverOrder = servers.libraries.librariesServerOrder)
            },
            hiddenLibrariesReady = { servers.hiddenLibraries.ensureInitialized() },
            hiddenLibraryKeys = { servers.hiddenLibraries.hiddenLibraryKeys },
            hiddenLibraryChanges = servers.hiddenLibraries.state.map { it.hiddenLibraryKeys },
            client = servers.manager::client,
            serverCount = { servers.store.state.value.totalServerCount },
            libraryLabel = servers.libraries::libraryLabelFor,
            cardOptions = { cardOptions.value },
            open = { mediaActions.open(it, playDirectly = false) },
            menu = { mediaActions.menu.open(it) },
            watchStates = servers.watchStates.events,
            edited = metadata.edited,
            fetchItem = { serverId, id -> servers.manager.client(serverId)?.fetchItem(id) },
            sessionExpired = servers.store.state.map { state -> state.authErrorServers.map { it.displayName } },
            // Fork: independently labelled free results use the active provider credentials.
            freeSearch = { query ->
                val enabled = graph.data.deviceSettings.observe(AppSettings.homeFreePlex).first()
                // Fork: read the bound source directly so Search works before the free destination is ever opened.
                val source = catalog.state.value.connected.filterIsInstance<PlexCatalogSource>().firstOrNull()
                if (enabled) source?.vodSource()?.search(query, 20).orEmpty() else emptyList()
            },
            requestSearch = { query ->
                val seerr = catalog.state.value.seerr as? com.edde746.plezy.catalog.seerr.SeerrCatalogSource
                // The saved value itself: a fresh StateFlow would still hold the default on its first read.
                val on = graph.data.deviceSettings.observe(AppSettings.searchSeerr).first()
                if (seerr == null || !on) emptyList() else seerr.searchRequestable(query, limit = 12)
            },
            openRequest = { navigator.navigate(Route.CatalogDetail(it)) },
        )
        return navigator.retain(route, SEARCH, { SearchStore(deps, scope) }, SearchStore::close)
    }

    /** Reload library metadata after an import or a settings sync pull. */
    private suspend fun reloadLibraries() {
        servers.hiddenLibraries.refresh()
        scope.launch { servers.libraries.refresh() }
    }

    /** What the settings pages read of this session: the libraries, the profiles and their accounts. */
    private inner class SessionSettings : SettingsSession {
        override val plexConnected: Flow<Boolean> get() = servers.manager.changes.map {
            servers.manager.visibleOnlineClients.values.any { it.backend == com.edde746.plezy.model.BackendKind.PLEX }
        }
        override val connectedTrackers: Flow<Set<String>> get() = this@AppSession.profiles.active.flatMapLatest { profile ->
            profile?.let { graph.trackers.accounts.observe(it.id).map { accounts -> accounts.map { it.service.id }.toSet() } } ?: flowOf(emptySet())
        }
        override val seerrConnected: Flow<Boolean> get() = seerr.client.map { it != null }.distinctUntilChanged()
        override val liveTvConnected: Flow<Boolean> get() = servers.store.state.map { it.liveTvServers.isNotEmpty() }.distinctUntilChanged()
        override val availableSidebarShortcuts: Flow<Set<SidebarShortcut>> get() = this@AppSession.availableSidebarShortcuts
        override val perks: StateFlow<ThemePerks> = supporter.unlocked
            .map { ThemePerks(available = supporter.available, unlocked = it) }
            .stateIn(scope, SharingStarted.Eagerly, ThemePerks(available = supporter.available, unlocked = supporter.unlocked.value))
        override val servicesSummary: StateFlow<String> get() = this@AppSession.servicesSummary
        override val hasLibraries: StateFlow<Boolean> = run {
            fun shown() = manageLibrariesShown(
                servers.libraries.state.value, servers.profiles.active.value != null,
                servers.profiles.bindState.value.unsettled, servers.store.state.value.totalServerCount,
            )
            combine(servers.libraries.state, servers.profiles.active, servers.profiles.bindState, servers.store.state) { _, _, _, _ -> shown() }
                .stateIn(scope, SharingStarted.Eagerly, shown())
        }
        override val hasCatalog: StateFlow<Boolean> =
            catalog.state.map { it.hasAnySource }.stateIn(scope, SharingStarted.Eagerly, catalog.state.value.hasAnySource)
        override val profiles: StateFlow<List<Profile>> get() = servers.profiles.profiles
        override val activeProfile: StateFlow<Profile?> get() = servers.profiles.active
        override val profileBinding: StateFlow<Boolean> = run {
            val profiles = servers.profiles
            fun binding() = !profiles.hydrated.value || (profiles.active.value != null && profiles.bindState.value.unsettled)
            combine(profiles.hydrated, profiles.active, profiles.bindState) { _, _, _ -> binding() }
                .stateIn(scope, SharingStarted.Eagerly, binding())
        }

        override val accountPreferences: AccountPreferencesController get() = this@AppSession.accountPreferences

        override suspend fun accountPreferenceAccounts(): List<AccountPreferenceAccount> = preferenceAccounts().first

        override suspend fun reloadLibraries() {
            this@AppSession.reloadLibraries()
        }

        override suspend fun resetDownloadLocation() {
            downloads?.controller?.resetDownloadLocation()
        }

        override val castSenders: Flow<List<CastPeerInfo>> get() = cast.senders.peers.map { peers -> peers.map { it.device } }

        override suspend fun forgetCastSender(id: String) = cast.senders.forget(id)

        override fun notifyError(text: String) = notify(text, isError = true)

        override val remoteControl: Flow<com.edde746.plezy.presentation.settings.RemoteControlInfo?> get() = remoteControlInfo

        override val sidebarLibraryChoices: Flow<List<LibraryShortcutUi>> get() = this@AppSession.sidebarLibraryChoices

        override suspend fun regenerateRemoteControlToken() {
            graph.secrets.put(CONTROL_TOKEN_KEY, newControlToken().encodeToByteArray())
            remoteControlInfo.value?.let { remoteControlInfo.value = it.copy(token = controlToken()) }
        }

        override suspend fun setWebUiPassword(password: String) {
            this@AppSession.changeWebUiPassword(password, null, requireCurrent = false)
        }

        override suspend fun signOutWebUiSessions() {
            this@AppSession.revokeWebUiSessions()
        }
    }

    // ---- Fork: the remote-control API ----

    private val remoteControlInfo = MutableStateFlow<com.edde746.plezy.presentation.settings.RemoteControlInfo?>(null)
    // Fork: merged LAN CouchGoblin peers from _couchgoblin._tcp and _plezy-cast._tcp (self excluded).
    private val discoveredControlServices = MutableStateFlow<List<com.edde746.plezy.cast.CastService>>(emptyList())
    private val discoveredCastServices = MutableStateFlow<List<com.edde746.plezy.cast.CastService>>(emptyList())
    private val selfInstallId = MutableStateFlow<String?>(null)
    private val lanControlPeers = MutableStateFlow<List<com.edde746.plezy.control.ControlPeer>>(emptyList())
    private var controlAdvertisement: AutoCloseable? = null
    private var controlServer: com.edde746.plezy.control.ControlServer? = null
    private val controlSelector by lazy { io.ktor.network.selector.SelectorManager(kotlinx.coroutines.Dispatchers.IO) }
    private val control by lazy { AppControl(this) }
    // Fork: peer credential store and HTTP client for "Continue on another device".
    internal val handoffCredentials by lazy { com.edde746.plezy.control.HandoffCredentialStore(graph.secrets) }
    private val handoffClient by lazy { com.edde746.plezy.control.HandoffClient(graph.http) }
    private val webUiPassword by lazy { WebUiPassword(graph.secrets) }
    private val webUiSessions by lazy {
        com.edde746.plezy.control.WebUiSessionGate(
            mode = { webUiLockMode() },
            verifyPin = { pin -> servers.libraryLocks.verifyForWebUi(pin) },
            verifyPassword = { password -> webUiPassword.verify(password) },
            hasTvPin = { servers.libraryLocks.snapshot().config.isSetUp },
        )
    }

    // Fork: remote-control listener settings observed together so advertisement stays current.
    private data class RemoteControlConfig(val enabled: Boolean, val port: Int, val webUiEnabled: Boolean, val name: String)

    init {
        startThreadSampler()
        platform.controlDiscovery?.let { discovery ->
            scope.launch { discovery.browse().collect { discoveredControlServices.value = it } }
        }
        platform.castDiscovery?.let { discovery ->
            scope.launch { discovery.browse().collect { discoveredCastServices.value = it } }
        }
        if (platform.controlDiscovery != null || platform.castDiscovery != null) {
            scope.launch {
                selfInstallId.value = try {
                    com.edde746.plezy.cast.CastPeers.installId(graph.secrets)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("RemoteControl", e) { "Couldn't read install id for peer filtering" }
                    null
                }
            }
            scope.launch {
                combine(discoveredControlServices, discoveredCastServices, selfInstallId) { controlServices, castServices, selfId ->
                    val local = (platform.controlDiscovery?.localAddresses().orEmpty() + platform.castDiscovery?.localAddresses().orEmpty())
                    com.edde746.plezy.control.mergeControlPeers(controlServices, castServices, selfId = selfId, localAddresses = local)
                }.collect { lanControlPeers.value = it }
            }
        }
        scope.launch {
            combine(
                graph.data.deviceSettings.observe(AppSettings.remoteControl),
                graph.data.deviceSettings.observe(AppSettings.remoteControlPort),
                graph.data.deviceSettings.observe(AppSettings.webUiEnabled),
                graph.data.deviceSettings.observe(AppSettings.remoteControlName),
            ) { on, port, webUi, name -> RemoteControlConfig(on, port, webUi, name.trim()) }.distinctUntilChanged().collect { (on, requestedPort, webUiEnabled, controlName) ->
                if (!on) {
                    controlAdvertisement?.close(); controlAdvertisement = null
                    controlServer?.close(); controlServer = null; remoteControlInfo.value = null
                    cast.receiver.updateAdvertisementTxt(emptyMap())
                    return@collect
                }
                // A rejected edit is written back to the live port below; do not try to bind over that listener.
                if (controlServer?.boundPort == requestedPort) {
                    remoteControlInfo.value = remoteControlInfo.value?.copy(error = null)
                    refreshControlAdvertisement(requestedPort, webUiEnabled, controlName)
                    return@collect
                }
                // Bind the replacement before retiring a healthy listener. A failed port change therefore leaves the
                // existing control endpoint reachable and returns the persisted setting to its known-good value.
                val server = com.edde746.plezy.control.ControlServer(
                    controlSelector, scope, token = ::controlToken, handle = control::handle, port = requestedPort,
                    webUiEnabled = { graph.data.deviceSettings.value(AppSettings.webUiEnabled) },
                    webUiSessions = webUiSessions,
                    webUiLockActive = { webUiLockMode() != "none" },
                )
                try {
                    val port = server.open()
                    controlServer?.close()
                    controlServer = server
                    remoteControlInfo.value = com.edde746.plezy.presentation.settings.RemoteControlInfo(port, controlToken(), kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.edde746.plezy.control.controlPairingHost() } ?: "127.0.0.1")
                    refreshControlAdvertisement(port, webUiEnabled, controlName)
                    Log.i("RemoteControl") { "Remote control API listening on port $port" }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    server.close()
                    val previous = controlServer?.boundPort
                    remoteControlInfo.value = remoteControlInfo.value?.copy(error = "Could not use port $requestedPort: ${e.message ?: "port is in use"}")
                    if (previous != null && previous != requestedPort) graph.data.deviceSettings.update(AppSettings.remoteControlPort) { previous }
                    if (previous != null) refreshControlAdvertisement(previous, webUiEnabled, controlName)
                    Log.w("RemoteControl", e) { "The remote control API couldn't listen on $requestedPort" }
                }
            }
        }
    }

    /** Fork: refreshes the pairing address on demand after DHCP or a network change. */
    fun settingsRemoteInfo() = remoteControlInfo.value

    /** Periodically logs a single-line thread census every 5 minutes only while video or music is playing. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun startThreadSampler() {
        scope.launch {
            val videoPlaying = playbacks.active.flatMapLatest { active ->
                if (active == null) flowOf(false) else active.store.state.map { !it.paused }
            }
            val musicPlaying = music.state.map {
                it.status == com.edde746.plezy.music.MusicPlaybackStatus.PLAYING ||
                    it.status == com.edde746.plezy.music.MusicPlaybackStatus.LOADING
            }
            com.edde746.plezy.log.ThreadSampler(
                playing = combine(videoPlaying, musicPlaying) { video, audio -> video || audio },
                capture = {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.edde746.plezy.log.ThreadDiagnostics.capture(limit = com.edde746.plezy.log.ThreadSampler.TOP_GROUPS)
                    }
                },
            ).run()
        }
    }

    /** A fresh TV PIN lock defaults the web manager to the same PIN until its own setting is explicitly configured. */
    private suspend fun webUiLockMode(): String {
        val stored = graph.data.deviceSettings.value(AppSettings.webUiLock)
        return if (stored == com.edde746.plezy.settings.WebUiLockMode.NONE && servers.libraryLocks.snapshot().config.isSetUp) "app_pin"
        else stored.name.lowercase()
    }

    // Fork: advertises _couchgoblin._tcp (when supported) and updates cast TXT metadata without leaking any token.
    private suspend fun refreshControlAdvertisement(port: Int, webUiEnabled: Boolean, controlName: String) {
        val displayName = controlName.ifBlank { platform.device.deviceName?.takeIf { it.isNotBlank() } ?: T.cast.unknownDevice }
        val extra = buildMap {
            put("controlPort", port.toString())
            put("webUi", if (webUiEnabled) "1" else "0")
            if (controlName.isNotBlank()) put("controlName", controlName)
        }
        cast.receiver.updateAdvertisementTxt(extra)
        controlAdvertisement?.close()
        controlAdvertisement = null
        val discovery = platform.controlDiscovery ?: return
        val id = selfInstallId.value ?: try {
            com.edde746.plezy.cast.CastPeers.installId(graph.secrets).also { selfInstallId.value = it }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("RemoteControl", e) { "Couldn't read install id for advertisement" }
            displayName
        }
        val kind = when (platform.formFactor) {
            FormFactor.TV -> com.edde746.plezy.presentation.cast.CastDeviceKind.TV
            FormFactor.DESKTOP -> com.edde746.plezy.presentation.cast.CastDeviceKind.DESKTOP
            FormFactor.HANDHELD -> com.edde746.plezy.presentation.cast.CastDeviceKind.HANDHELD
        }
        val txt = mapOf(
            "id" to id,
            "name" to displayName,
            "platform" to platform.device.platform,
            "kind" to kind.name,
            "controlPort" to port.toString(),
            "webUi" to if (webUiEnabled) "1" else "0",
        )
        controlAdvertisement = try {
            discovery.advertise(displayName, port, txt)
        } catch (e: Exception) {
            Log.w("RemoteControl", e) { "Couldn't advertise ${com.edde746.plezy.control.ControlServer.SERVICE_TYPE}" }
            null
        }
    }

    /** Physical-TV changes do not need the old password; remote changes do, whenever a verifier already exists. */
    internal suspend fun changeWebUiPassword(password: String, currentPassword: String?, requireCurrent: Boolean = true): Boolean {
        if (requireCurrent && webUiPassword.isSet() && (currentPassword == null || !webUiPassword.verify(currentPassword))) return false
        webUiPassword.set(password)
        webUiSessions.revokeAll()
        return true
    }

    internal suspend fun revokeWebUiSessions() = webUiSessions.revokeAll()

    /** Fork: LAN peers from _couchgoblin._tcp and CouchGoblin casting DNS-SD (self excluded, no tokens). */
    internal val lanPeers: StateFlow<List<com.edde746.plezy.control.ControlPeer>> get() = lanControlPeers

    /** LAN peers from DNS-SD. The endpoint deliberately exposes no token. */
    internal fun controlPeers(): List<com.edde746.plezy.control.ControlPeer> = lanControlPeers.value

    suspend fun refreshPairingHost() {
        val host = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.edde746.plezy.control.controlPairingHost() } ?: return
        remoteControlInfo.value?.let { remoteControlInfo.value = it.copy(host = host) }
    }

    /** The remote-control token, made on first use and kept in the secret store. */
    private suspend fun controlToken(): String =
        graph.secrets.get(CONTROL_TOKEN_KEY)?.decodeToString()?.takeIf { it.isNotEmpty() }
            ?: newControlToken().also { graph.secrets.put(CONTROL_TOKEN_KEY, it.encodeToByteArray()) }

    /** 16 characters in groups of 4 from an alphabet without look-alikes (80 bits): easy to read off a TV. */
    private fun newControlToken(): String {
        val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
        val bytes = dev.whyoleg.cryptography.random.CryptographyRandom.nextBytes(16)
        return bytes.map { alphabet[(it.toInt() and 0xFF) % alphabet.length] }.chunked(4).joinToString("-") { it.joinToString("") }
    }

    /**
     * The start is over and the main screen shows (set by [RootSession] as it shows the main screen; a development
     * session is primed from the start): returns from the background act only then.
     */
    internal var primed = true

    private val resumeGate = ResumeGate(graph.timeSource)

    init {
        scope.launch {
            // Visibility, not activation: a Mac window left in sight while another app is in front was never away.
            graph.visible.drop(1).collect { foreground ->
                if (!foreground) return@collect resumeGate.backgrounded(videoInSight = playbacks.videoStaysInSight)
                val resume = resumeGate.resumed() ?: return@collect
                if (!primed) return@collect
                scope.launch { seerr.refreshUser() }
                if (resume.staleRefresh && !offline && playbacks.active.value == null && servers.store.state.value.hasConnectedServers) {
                    Log.i(TAG) { "back after a long background: reloading the content" }
                    scope.launch { servers.libraries.refresh() }
                    refreshContentTabs()
                }
                val prompt = shouldPromptProfileOnResume(
                    resumedFromBackground = resume.prompt,
                    offline = offline,
                    pickerShown = navigator.backStack.value.any { it is Route.ProfilePicker },
                    desktop = platform.formFactor == FormFactor.DESKTOP,
                    castReceiving = castReceiver.state.value.castingFrom != null,
                )
                // The picker shows over an open player, which stays paused until a profile is chosen.
                if (prompt && !links.selectsProfile && profiles.requiresSelectionOnOpen()) {
                    scope.launch { playbacks.holdForProfilePick { onboarding.pickProfile() } }
                }
            }
        }
    }

    private companion object {
        const val TAG = "AppSession"

        /** How long a quit waits for each of its steps: the playback's last reports, the trackers' stop. */
        val EXIT_STEP_TIMEOUT = 3.seconds

        const val DETAIL = "detail"
        const val DETAIL_WATCHLIST = "detailWatchlist"
        const val SEARCH = "search"
        const val MUSIC = "music"
        const val SERVICES = "services"
        const val ACCOUNTS = "accounts"
        const val EXPLORE = "explore"
        const val CATALOG_SEARCH = "catalogSearch"
        const val EXPLORE_ROW = "exploreRow"
        const val CATALOG_DETAIL = "catalogDetail"
        const val SEERR_REQUEST = "seerrRequest"
        const val SEERR_PERSON = "seerrPerson"
        const val CONTROL_TOKEN_KEY = "fork.remoteControl.token"
        const val SEERR_REQUESTS = "seerrRequests"
        const val SEERR_CONNECT = "seerrConnect"
        const val SEERR_SETTINGS = "seerrSettings"
        const val LIVE_TV = "liveTv"
        const val YOUTUBE = "youtube"
        const val LIVE_TV_SCHEDULE = "liveTvSchedule"

        /** How long a show schedule opened without the Live TV screen's channels waits for its server's Live TV. */
        val SCHEDULE_SERVER_WAIT = 20.seconds
        const val HOME = "home"
        const val HUB_DETAIL = "hubDetail"
        const val PLAYLIST = "playlist"
        const val LIBRARIES = "libraries"

    }
}

/**
 * Shows the interface in the language [stored] in [AppSettings.appLocale]: none follows the device's languages
 * ([InterfaceLocale.setSystemLanguages]), a name this build doesn't know is English ([AppLocale.fromStored]). Where
 * the system keeps the app's language ([InterfaceLocale.systemSetting]), a language set there wins: it was picked in
 * the system's settings while the app wasn't running (every pick in the app is written there).
 */
internal fun applyInterfaceLanguage(stored: String?) {
    InterfaceLocale.setChosen(InterfaceLocale.systemSetting?.tag ?: AppLocale.fromStored(stored)?.tag)
}

/** A device without downloads (Apple TV): offline watch state finds nothing downloaded. */
internal object NothingDownloaded : OfflineWatchDownloads {
    override suspend fun downloadedClientScopeId(globalKey: String): String? = null

    override suspend fun ownedDownloads(profileId: String): List<DownloadedWatchItem> = emptyList()

    override suspend fun downloadedEpisodesForShow(showGlobalKey: String): List<MediaItem> = emptyList()

    override suspend fun metadata(globalKey: String): MediaItem? = null

    override suspend fun deleteWatchedDownload(globalKey: String) = Unit
}

private const val TAG = "AppSession"
