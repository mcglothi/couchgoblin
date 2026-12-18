package com.edde746.plezy.ui.settings

import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import com.edde746.plezy.ui.theme.scaledBy

import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.edde746.plezy.ui.focus.rememberKeyboardOnSelect
import dev.edde746.focus.remoteLeavesField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.rememberCoroutineScope
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.presentation.settings.SettingValueRow
import com.edde746.plezy.presentation.settings.SettingInspector
import com.edde746.plezy.ui.components.PlezyChip
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.MutableState
import androidx.compose.ui.input.key.*
import com.edde746.plezy.ui.components.SystemBackHandler
import androidx.compose.foundation.focusable
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import com.edde746.plezy.ui.components.LocalPaneRoot
import com.edde746.plezy.ui.onboarding.ProfileAvatar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.presentation.navigation.NavigationStacks
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.navigation.TopLevelDestination
import com.edde746.plezy.presentation.settings.LinkTrailing
import com.edde746.plezy.presentation.settings.SettingChecklistRow
import com.edde746.plezy.presentation.settings.SettingChoiceRow
import com.edde746.plezy.presentation.settings.SettingColorRow
import com.edde746.plezy.presentation.settings.SettingLinkRow
import com.edde746.plezy.presentation.settings.SettingNumberRow
import com.edde746.plezy.presentation.settings.SettingOptionRow
import com.edde746.plezy.presentation.settings.SettingRow
import com.edde746.plezy.presentation.settings.SettingSliderRow
import com.edde746.plezy.presentation.settings.SettingSlot
import com.edde746.plezy.presentation.settings.SettingSlotRow
import com.edde746.plezy.presentation.settings.SettingTextRow
import com.edde746.plezy.presentation.settings.SettingToggleRow
import com.edde746.plezy.presentation.settings.SettingsEvent
import com.edde746.plezy.presentation.settings.SettingsPageId
import com.edde746.plezy.presentation.settings.SettingsPageStore
import com.edde746.plezy.presentation.settings.SettingsEmptyState
import com.edde746.plezy.presentation.settings.settingKey
import com.edde746.plezy.presentation.settings.taskSection
import com.edde746.plezy.servers.LockGate
import com.edde746.plezy.settings.SettingsSections
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.adaptive.LocalWindowSize
import com.edde746.plezy.ui.adaptive.LocalWindowLayout
import com.edde746.plezy.ui.app.LocalPlezyPlatform
import com.edde746.plezy.ui.app.SaveResult
import com.edde746.plezy.ui.components.ButtonStyle
import com.edde746.plezy.ui.components.Chevron
import com.edde746.plezy.ui.components.ConfirmDialog
import com.edde746.plezy.ui.components.EmptyState
import com.edde746.plezy.ui.components.GroupRow
import com.edde746.plezy.ui.components.LoadingState
import com.edde746.plezy.ui.components.ModalOverlay
import com.edde746.plezy.ui.components.OverlayActions
import com.edde746.plezy.ui.components.PlezySurface
import com.edde746.plezy.ui.components.PlezyButton
import com.edde746.plezy.ui.components.IconButtonStyle
import com.edde746.plezy.ui.components.PlezyIconButton
import com.edde746.plezy.ui.components.ScreenHeader
import com.edde746.plezy.ui.components.ScrollRow
import com.edde746.plezy.ui.components.TimedToast
import com.edde746.plezy.ui.navigation.statusBarOverlap
import dev.edde746.focus.FocusMemory
import dev.edde746.focus.RestoreFocus
import dev.edde746.focus.rememberFocus
import com.edde746.plezy.ui.focus.enterSelected
import dev.edde746.focus.rememberFocusMemory
import com.edde746.plezy.ui.icons.PlezyIcons
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.LocalPlezyDimens
import com.edde746.plezy.ui.theme.PlezyColors
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import androidx.compose.ui.text.font.FontFamily
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import com.edde746.plezy.log.Log
import com.edde746.plezy.ui.updates.PlatformUpdates
import com.edde746.plezy.ui.downloads.DownloadLocationOverlay

/**
 * Settings: the hub ([Route.Settings], the tab's root) or a page pushed over it ([Route.SettingsPage]) of [app]. Row
 * pages draw through one renderer ([RowsPage]); Theme, Custom theme, mpv.conf, External player, Keyboard shortcuts,
 * Logs, Manage libraries and Licenses have screens of their own. On wide windows the hub stays beside the page
 * ([SettingsSplit]).
 */
@Composable
fun SettingsScreen(app: AppSession, route: Route, modifier: Modifier = Modifier) {
    val page = when (route) {
        Route.Settings -> SettingsPageId.HUB
        is Route.SettingsPage -> route.page
        else -> return
    }
    val arg = (route as? Route.SettingsPage)?.arg
    Box(modifier.fillMaxSize()) {
        SettingsSplit(app, route) {
            when (page) {
                SettingsPageId.HUB, SettingsPageId.GENERAL, SettingsPageId.APPEARANCE, SettingsPageId.VIDEO_PLAYBACK,
                SettingsPageId.SUBTITLE_STYLING, SettingsPageId.SUBTITLE_FONT, SettingsPageId.ABOUT, SettingsPageId.ACCOUNT_PREFERENCES,
                -> RowsPage(app, route, page, arg)
                SettingsPageId.THEME -> ThemePickerScreen(app, route)
                SettingsPageId.CUSTOM_THEME -> CustomThemeEditorScreen(app, route)
                SettingsPageId.MPV_CONFIG -> MpvConfigScreen(app, route)
                SettingsPageId.EXTERNAL_PLAYER -> ExternalPlayerScreen(app, route)
                SettingsPageId.KEYBOARD_SHORTCUTS -> KeyboardShortcutsScreen(app, route)
                SettingsPageId.LOGS -> LogsScreen(app, route)
                SettingsPageId.MANAGE_LIBRARIES -> ManageLibrariesPage(app)
                SettingsPageId.PIN_LOCK -> PinLockPage(app)
                SettingsPageId.SETTINGS_SYNC -> BackupSyncPage(app)
                SettingsPageId.SIDEBAR_EDITOR -> SidebarEditorScreen(app)
                SettingsPageId.LICENSES -> LicensesScreen(app, route, arg)
            }
        }
        SupporterSheetHost(app)
    }
}

/** Fork: the two adjacent settings levels visible on TV. */
private val LocalSettingsInfo = staticCompositionLocalOf<MutableState<String?>?> { null }

/** Fork: Back from the default General pane returns to the still mounted sections column. */
private class SettingsHubFocus {
    val requester = FocusRequester()
    var focused by mutableStateOf(false)
}
private val LocalSettingsHubFocus = staticCompositionLocalOf<SettingsHubFocus?> { null }


/**
 * Fork: a settings screen of [route] ([content]): alone on phones and medium windows; on TV and windows at least 840 dp wide (a
 * desktop, a tablet in landscape), with the hub's list kept at the start beside it while the Settings stack shows,
 * as a list and its detail, the hub's row of the open section marked. The hub alone shows General beside its list.
 * A row of the list beside a section replaces that section rather than piling up on it, at once ([swapsSettingsPane]),
 * and the section opened from the list has no back button ([LocalPaneRoot]); a page it opens in turn has. A screen
 * leaving (popped, given way to, its destination left) is drawn as it showed until it is gone ([drawnStack]). Wherever
 * the hub's list shows, so does the download location's dialog its row opens, and its outcome. Harness name
 * `settings.pane`.
 */
@Composable
internal fun SettingsSplit(app: AppSession, route: Route, content: @Composable () -> Unit) {
    val tv = LocalWindowLayout.current.formFactor == FormFactor.TV
    val stack = drawnStack(app, route)
    val info = remember(route) { mutableStateOf<String?>(null) }
    val hubFocus = remember { SettingsHubFocus() }
    CompositionLocalProvider(LocalSettingsInfo provides info, LocalSettingsHubFocus provides hubFocus) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val beside = listBeside(maxWidth, tv) && stack.firstOrNull() == Route.Settings && (!tv || stack.size <= 2)
        if (beside) {
            // About a third of the width, so a row's subtitle takes two lines at most where there is room.
            val listWidth = if (tv) 280.dp else (maxWidth * 0.32f).coerceIn(340.dp, 400.dp)
            Row(Modifier.fillMaxSize()) {
                // Focus comes to the list on the hub alone, to the section once one is open.
                Box(Modifier.width(if (tv && info.value != null) 0.dp else listWidth).fillMaxHeight().clipToBounds().focusRequester(hubFocus.requester).onFocusChanged { hubFocus.focused = it.hasFocus }.focusGroup()) { RowsPage(app, Route.Settings, SettingsPageId.HUB, null, beside = true, restore = route == Route.Settings) }
                Box(Modifier.weight(1f).fillMaxHeight().layoutProbe("settings.pane", reportsFocus = false)) {
                    CompositionLocalProvider(LocalPaneRoot provides (route == Route.Settings || stack.getOrNull(1) == route)) {
                        if (route == Route.Settings) DefaultPane(app) else content()
                    }
                }
            }
        } else {
            content()
        }
        if (beside || route == Route.Settings) {
            app.downloadLocation?.let { DownloadLocationOverlay(it, Modifier.align(Alignment.BottomCenter).padding(24.dp)) }
        }
    }
    }
}

/** The narrowest window that keeps the hub's list beside a section. */
private val SplitWidth = 840.dp

/** Screens [width] wide keep the hub's list beside the Settings stack's pages ([SettingsSplit]). */
internal fun listBeside(width: Dp, tv: Boolean): Boolean = tv || width >= SplitWidth

/**
 * Beside the hub's list ([listBeside]), the screens [to] take the place of [from] at once, as a list's detail changes
 * with no transition: both are the hub alone or one screen opened from its list (a section, Services, the profiles,
 * a connection), drawn in the pane ([SettingsSplit]). A page pushed over a section, and anything leaving Settings,
 * moves as any screen does.
 */
internal fun swapsSettingsPane(from: List<Route>, to: List<Route>): Boolean = from.paneRoot() && to.paneRoot()

private fun List<Route>.paneRoot(): Boolean =
    size <= 2 && first() == Route.Settings && last().let { TopLevelDestination.owner(it) == TopLevelDestination.SETTINGS || it is Route.ProfilePicker }

/**
 * The stack [route]'s screen is drawn on: the one holding it ([NavigationStacks.stackOf]), shown or not; once it is on
 * none (popped, given way to: it animates out), the last that held it, so the screen leaves as it showed rather than as
 * a page pushed over another.
 */
@Composable
private fun drawnStack(app: AppSession, route: Route): List<Route> {
    val stacks by app.navigator.stacks.collectAsState()
    val held = remember(route) { HeldStack() }
    return (stacks.stackOf(route) ?: held.routes ?: stacks.current).also { held.routes = it }
}

/** The stack a screen was last drawn on ([drawnStack]). */
private class HeldStack {
    var routes: List<Route>? = null
}

/**
 * The hub's row that opened the section beside it ([SettingsSplit]) and where the hub's list there is scrolled, kept
 * with the hub: each screen of the Settings stack draws the list anew.
 */
private class HubSelection {
    var id by mutableStateOf<String?>(HubGeneral)
    var firstItem = 0
    var firstItemOffset = 0
}

/**
 * The stores of the row pages ([RowPages]) the hub's list beside them opened, each made and loaded before its page takes
 * the pane ([prepare]), so the page shows its rows from its first frame rather than its loading state; the page takes
 * its store as it shows ([take]). Kept with the hub, which releases those never taken.
 */
private class PreparedPages {
    private val stores = HashMap<Route, SettingsPageStore>()

    /** Makes [route]'s store and waits, at most [PREPARE_MILLIS], until it has loaded; nothing for a page shown already. */
    suspend fun prepare(app: AppSession, route: Route.SettingsPage) {
        if (route.page !in RowPages || route in app.navigator.backStack.value) return
        val store = app.settings.page(route.page, route.arg)
        stores.put(route, store)?.release()
        withTimeoutOrNull(PREPARE_MILLIS) { store.state.first { !it.loading } }
    }

    fun take(route: Route): SettingsPageStore? = stores.remove(route)

    fun release() {
        stores.values.forEach { it.release() }
        stores.clear()
    }
}

@Composable
private fun preparedPages(app: AppSession): PreparedPages =
    checkNotNull(retainedStore(app, Route.Settings, "settings.prepared", ::PreparedPages, PreparedPages::release))

/** The pages drawn from rows, besides the hub ([RowsPage]). */
private val RowPages = setOf(
    SettingsPageId.GENERAL, SettingsPageId.APPEARANCE, SettingsPageId.VIDEO_PLAYBACK, SettingsPageId.SUBTITLE_STYLING,
    SettingsPageId.SUBTITLE_FONT, SettingsPageId.ABOUT, SettingsPageId.ACCOUNT_PREFERENCES,
)

/** The longest a section waits to load before it shows anyway (its loading state: a real wait, an account's preferences). */
private const val PREPARE_MILLIS = 300L

/** The hub's General row: the section shown beside the hub before any is opened. */
private const val HubGeneral = "section/appearance"

/** General beside the hub before a section is opened: its own store, released when the pane goes. */
@Composable
private fun DefaultPane(app: AppSession) {
    val store = retainedStore(app, Route.Settings, "settings.default", { app.settings.page(SettingsPageId.GENERAL, "section/appearance") }, SettingsPageStore::release) ?: return
    RowsPageContent(app, Route.Settings, SettingsPageId.GENERAL, store, beside = false, restore = false)
}

/**
 * The running profile at the top of the hub: its avatar and name over Switch Profile, the whole card the button that
 * opens the profile picker through [place] (the hub's Manage profiles row opens it too, to manage them). Nothing before
 * a profile is active. Harness name `settings.profile.switch`.
 */
@Composable
private fun ProfileCard(app: AppSession, place: (show: () -> Unit) -> Unit, modifier: Modifier = Modifier) {
    val active = app.userMenu.state.collectAsState().value.active ?: return
    GroupRow(
        active.name,
        onClick = { place { app.navigator.navigate(Route.ProfilePicker(required = false)) } },
        modifier = modifier.layoutProbe("settings.profile.switch"),
        subtitle = T.screens.switchProfile,
        leading = { ProfileAvatar(active.name, active.avatarUrl, 48.dp, locked = active.locked) },
        trailing = { Chevron() },
    )
}

/**
 * The store [create] makes for [route], kept while the route is on a stack ([com.edde746.plezy.presentation.navigation.PlezyNavigator.retain])
 * and released by [release] once it leaves; null while the route is on none (it animates out).
 */
@Composable
internal fun <S : Any> retainedStore(app: AppSession, route: Route, key: String, create: () -> S, release: (S) -> Unit): S? =
    remember(route) { app.navigator.retain(route, key, create, release) }

/** Calls [onResumed] each time [route] shows again after something covered it: back from a page, the tab shown again. */
@Composable
internal fun ResumeOnReturn(app: AppSession, route: Route, onResumed: () -> Unit) {
    val current by rememberUpdatedState(onResumed)
    LaunchedEffect(route) {
        app.navigator.covered(route).drop(1).filter { !it }.collect { current() }
    }
}

/** The one-off messages a settings page shows at its foot ([SettingsEvent.Message]), one at a time. */
@Stable
internal class SettingsToasts {
    var current by mutableStateOf<SettingsEvent.Message?>(null)

    fun show(message: SettingsEvent.Message) {
        current = message
    }
}

/** A settings page of [app] ([SettingsPageFrame]); Back pops it unless [onBack] says otherwise (null: no back button). */
@Composable
internal fun SettingsPageFrame(
    title: String,
    app: AppSession,
    hub: Boolean,
    toasts: SettingsToasts,
    onBack: (() -> Unit)? = { app.navigator.back() },
    modifier: Modifier = Modifier,
    actions: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? = null,
    scrolled: () -> Boolean = { false },
    content: @Composable ColumnScope.() -> Unit,
) = SettingsPageFrame(title, hub, toasts, onBack, modifier, actions, scrolled, content)

/**
 * A settings page: a pushed page's pinned title with a back button beside it running [onBack]; the hub, a top-level
 * screen, has no title (the selected navigation item names it), only its [actions] at the end of a row below the status
 * bar. Then [content] and the page's [toasts] at its foot; [modifier] on the whole page. Harness names:
 * `settings.title`, `settings.toast`.
 */
@Composable
internal fun SettingsPageFrame(
    title: String,
    hub: Boolean,
    toasts: SettingsToasts,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    actions: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? = null,
    scrolled: () -> Boolean = { false },
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (hub) {
                Row(
                    Modifier.fillMaxWidth().padding(start = LocalPlezyDimens.current.screenPadding, end = LocalPlezyDimens.current.screenPadding, top = statusBarOverlap + 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) { actions?.invoke(this) }
            } else {
                ScreenHeader(title, Modifier.layoutProbe("settings.title", reportsFocus = false), onBack = onBack, actions = actions, scrolled = scrolled)
            }
            content()
        }
        toasts.current?.let { message ->
            TimedToast(
                message.text,
                "settings.toast",
                onShown = { if (toasts.current === message) toasts.current = null },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = LocalPlezyDimens.current.sectionSpacing),
            )
        }
    }
}

/**
 * A page drawn from rows ([SettingsPageId.rows]) of [route], its store kept with the route ([RowsPageContent]), the one
 * made for it ahead if any ([PreparedPages]); [beside]: the hub's list beside a section ([SettingsSplit]).
 */
@Composable
private fun RowsPage(app: AppSession, route: Route, id: SettingsPageId, arg: String?, beside: Boolean = false, restore: Boolean = true) {
    val prepared = preparedPages(app)
    val store = retainedStore(app, route, "settings.page", { prepared.take(route) ?: app.settings.page(id, arg) }, SettingsPageStore::release) ?: return
    if (id == SettingsPageId.SUBTITLE_STYLING || id == SettingsPageId.SUBTITLE_FONT) {
        // Fork: the Subtitle pages preview the style as it is saved, and each change before it is.
        val settings = app.graph.data.deviceSettings
        val subtitles by remember(settings) { settings.observe().map<com.edde746.plezy.data.settings.DeviceSettings, com.edde746.plezy.data.settings.SubtitleAppearance?> { it.subtitles } }.collectAsState(null)
        val context = subtitles?.let { s -> remember(s) { SubtitlePreviewContext(s, app::subtitleFontFile) } }
        CompositionLocalProvider(LocalSubtitlePreview provides context) { RowsPageContent(app, route, id, store, beside, restore = restore) }
    } else {
        RowsPageContent(app, route, id, store, beside, restore = restore)
    }
}

/**
 * A page drawn from rows of [store]: its groups as grouped lists, each row bound to its store by id; the hub starts
 * with the profile ([ProfileCard]). The store's events act here (pages pushed, questions asked, files saved and opened,
 * messages, links); the hub's list [beside] a section opens a page in that section's place, made ready first
 * ([PreparedPages]), marks the row that opened it (none for the profile's buttons) and stays scrolled where it was
 * through the sections it opens. Focus comes back to the row that had it last when the page shows again (the tab
 * re-entered, back from a page), else to the first row; the title takes none.
 */
@Composable
private fun RowsPageContent(app: AppSession, route: Route, id: SettingsPageId, store: SettingsPageStore, beside: Boolean, restore: Boolean) {
    val state by store.state.collectAsState()
    val tv = LocalWindowLayout.current.formFactor == FormFactor.TV
    val deviceSettings = app.graph.data.deviceSettings
    val advanced by remember(deviceSettings) { deviceSettings.observe(AppSettings.advancedSettings) }.collectAsState(AppSettings.advancedSettings.default)
    val coroutine = rememberCoroutineScope()
    val windowInfo = LocalSettingsInfo.current
    val infoId = windowInfo?.value
    val infoRow = state.groups.flatMap { it.rows }.firstOrNull { it.id == infoId }
    val detail = state.inspector[infoRow?.id]

    val homeSection = tv && (route as? Route.SettingsPage)?.arg?.substringBefore("#") == "section/home"
    var editingHome by remember(route) { mutableStateOf(false) }
    val locks by app.libraryLocks.state.collectAsState()
    val viewsSection = tv && (route as? Route.SettingsPage)?.arg?.substringBefore("#") in
        setOf("section/appearance", "section/libraries", "section/playback") &&
        !locks.blocksSettings(LockGate.SETTINGS_APPEARANCE) && !locks.blocksSettings(LockGate.SETTINGS_PLAYBACK)
    var showViews by remember(route) { mutableStateOf(false) }
    if (viewsSection && showViews) ViewsEditor(app) { showViews = false }
    var showQuickSettings by remember(route) { mutableStateOf(false) }
    val searchPage = (route as? Route.SettingsPage)?.arg?.substringBefore("#") == "section/search"
    val query = remember { TextFieldState() }
    var changedOnly by remember { mutableStateOf(false) }
    val changedFocus = remember { FocusRequester() }
    val keyboard = rememberKeyboardOnSelect()
    val showHomeEditor = homeSection || (tv && searchPage && !changedOnly &&
        query.text.toString().trim().lowercase() in setOf("home", "edit home", T.common.home.lowercase(), T.homeEditor.title.lowercase()))
    if (editingHome) com.edde746.plezy.ui.home.HomeEditor(app) { editingHome = false }
    val searchIdle = searchPage && query.text.isBlank() && !changedOnly
    LaunchedEffect(store, query.text.toString(), changedOnly) { store.search(query.text.toString(), changedOnly || searchIdle) }
    val searchFocus = remember { FocusRequester() }
    val pickSuggestion: (String) -> Unit = { term ->
        searchFocus.requestFocus()
        query.setTextAndPlaceCursorAtEnd(term)
    }
    val toasts = remember { SettingsToasts() }
    val dialogs = remember { SettingsDialogs() }
    val memory = rememberFocusMemory()
    val closeInfo = {
        val key = infoId
        dialogs.row = null
        windowInfo?.value = null
        // Fork: wait until the editor's focus boundary has left and the section list is laid out again.
        coroutine.launch {
            repeat(3) {
                androidx.compose.runtime.withFrameNanos { }
                if (changedOnly && changedFocus.requestFocus()) return@launch
                if (key != null && memory.focus(key)) return@launch
            }
        }
        Unit
    }
    val hubFocus = LocalSettingsHubFocus.current
    SystemBackHandler(enabled = tv && route == Route.Settings && id != SettingsPageId.HUB && infoId == null && hubFocus?.focused == false) {
        hubFocus?.requester?.requestFocus()
    }
    SystemBackHandler(enabled = tv && infoId != null, onBack = closeInfo)
    val selection = if (beside) retainedStore(app, Route.Settings, "settings.selection", ::HubSelection) {} else null
    val stack = drawnStack(app, route)
    val selectedSection = (stack.getOrNull(1) as? Route.SettingsPage)?.arg?.substringBefore("#")?.takeIf { it.startsWith("section/") }
    val showLevel = id == SettingsPageId.HUB || !tv && state.inspector.isNotEmpty()
    val place: (show: () -> Unit) -> Unit = if (beside) {
        { show ->
            // The section beside the list gives way to the next one.
            app.navigator.backStack.value.getOrNull(1)?.let { app.navigator.pop(it) }
            show()
        }
    } else {
        { show -> show() }
    }
    if (showQuickSettings && !locks.blocksSettings(null)) {
        QuickSettingsOverlay(app, onClose = { showQuickSettings = false }) { task, rowId ->
            showQuickSettings = false
            place { app.navigator.navigate(Route.SettingsPage(SettingsPageId.GENERAL, "section/$task#$rowId")) }
        }
    }
    val prepared = preparedPages(app)
    SettingsEvents(app, store.events, toasts, dialogs, store, place, prepare = if (beside) { page -> prepared.prepare(app, page) } else null)
    ResumeOnReturn(app, route, store::resumed)
    val appearanceEditor = tv && !changedOnly &&
        (route as? Route.SettingsPage)?.arg?.substringBefore("#") == "section/appearance" &&
        !locks.blocksSettings(LockGate.SETTINGS_APPEARANCE)
    val shown = state.groups.map { group ->
        val rows = group.rows.filter { it !is SettingSlotRow || slotShown(it.slot, app) }
        group to if (appearanceEditor && group.id == "sizes") {
            listOf(SettingLinkRow("edit_home", T.homeEditor.title, null)) + rows
        } else rows
    }
    val list = if (selection != null) remember { LazyListState(selection.firstItem, selection.firstItemOffset) } else rememberLazyListState()
    if (selection != null) {
        LaunchedEffect(list) {
            snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.collect { (item, offset) ->
                selection.firstItem = item
                selection.firstItemOffset = offset
            }
        }
    }
    // Fork: Deep links may target a lazy row below the viewport; place it before restoring focus.
    val target = (route as? Route.SettingsPage)?.arg?.substringAfter("#", "")?.takeIf { it.isNotEmpty() }
    var targetReady by remember(route) { mutableStateOf(target == null) }
    LaunchedEffect(state.loading, target, shown) {
        if (!state.loading && !targetReady && target != null) {
            var index = if (state.header != null) 1 else 0
            for ((group, rows) in shown) {
                if (rows.isEmpty()) continue
                val position = rows.indexOfFirst { it.id == target }
                if (position >= 0) {
                    list.scrollToItem(index + 1 + position)
                    break
                }
                index += 1 + rows.size + if (group.footer != null) 1 else 0
            }
            targetReady = true
        }
    }
    SettingsPageFrame(state.title, app, hub = id == SettingsPageId.HUB, toasts, scrolled = { list.canScrollBackward }) {
        if (showLevel || state.inspector.isNotEmpty() && id != SettingsPageId.HUB) {
            Row(Modifier.fillMaxWidth().padding(start = LocalPlezyDimens.current.screenPadding, end = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (viewsSection) PlezyChip(T.homeEditor.views, false, { showViews = true }, Modifier.layoutProbe("settings.views"))
                if (showHomeEditor) PlezyChip(T.homeEditor.title, false, { editingHome = true }, Modifier.layoutProbe("settings.editHome"))
                if (showLevel) PlezyChip(if (advanced) T.settingsSections.advanced else T.settingsSections.basic, selected = advanced,
                    onClick = { coroutine.launch { deviceSettings.set(AppSettings.advancedSettings, !advanced) } })
                if (id != SettingsPageId.HUB) PlezyChip(T.settingsSections.changed, selected = changedOnly, onClick = { changedOnly = !changedOnly }, modifier = Modifier.focusRequester(changedFocus))
                if (tv && id == SettingsPageId.HUB) PlezyChip(T.homeEditor.pins, selected = false, onClick = { showQuickSettings = true }, modifier = Modifier.layoutProbe("settings.quickPins.open"))
            }
        }
        if (searchPage) {
            OutlinedTextField(state = query, readOnly = keyboard.readOnly, lineLimits = TextFieldLineLimits.SingleLine,
                label = { Text(T.settingsSections.search) }, modifier = Modifier.fillMaxWidth().padding(start = LocalPlezyDimens.current.screenPadding, end = 16.dp).focusRequester(searchFocus).then(keyboard.modifier).remoteLeavesField(query, keyboard))
            if (searchIdle) SearchSuggestions(memory, pickSuggestion)
        }
        // Fork: Left from the section beside the hub lands on the hub row that opened it, not the row level with focus.
        val selectedKey = selection?.let { if (stack.size > 1) selectedSection ?: it.id else HubGeneral }
        // Left from the section's pane lands on the hub row that opened it, scrolled back into view if needed.
        val enterSelected = Modifier.enterSelected(
            memory = memory,
            key = { selectedKey },
            list = list,
            index = {
                var index = if (state.header != null) 1 else 0
                var found: Int? = null
                for ((group, rows) in shown) {
                    if (rows.isEmpty()) continue
                    val position = rows.indexOfFirst { it.id == selectedKey }
                    if (position >= 0) {
                        found = index + 1 + position
                        break
                    }
                    index += 1 + rows.size + if (group.footer != null) 1 else 0
                }
                found
            },
            enabled = tv,
        )
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Box(Modifier.weight(1f).fillMaxHeight().then(enterSelected)) {
                val empty = state.empty
                when {
                    state.loading -> LoadingState()
                    empty != null && searchIdle -> SettingsNote(T.settingsSections.searchHint, Modifier.padding(start = LocalPlezyDimens.current.screenPadding))
                    empty != null -> EmptyState(empty.body ?: "", title = empty.title, icon = empty.icon.vector) {
                        empty.retryLabel?.let { PlezyButton(it, { store.activate(SettingsEmptyState.RETRY_ID) }, Modifier.layoutProbe("settings.retry"), style = ButtonStyle.PRIMARY) }
                    }
                    else -> SettingsList(state = list, compact = beside || tv) {
                        if (id == SettingsPageId.HUB && !tv) {
                            item(key = "profile") {
                                val card: (show: () -> Unit) -> Unit = { show ->
                                    place {
                                        selection?.id = null
                                        show()
                                    }
                                }
                                ProfileCard(app, card, Modifier.padding(bottom = 4.dp))
                            }
                        }
                        if (id == SettingsPageId.SUBTITLE_STYLING && !tv) item(key = "subtitle.preview") { SubtitlePreviewHeader(Modifier.padding(bottom = 4.dp)) }
                        state.header?.let { header -> item(key = "header") { if (id == SettingsPageId.ABOUT) AboutHeader(header) else SettingsNote(header) } }
                        if (searchIdle) item(key = "search.idle.changed") { SettingsNote(T.settingsSections.changed) }
                        for ((group, rows) in shown) {
                            settingsGroup(
                                group.id,
                                group.header,
                                rows.map { row ->
                                    SettingsItem(row.id) { shape ->
                                        Column {
                                            // Fork: the More info mark shows on the focused row only; Right still reaches it on every row.
                                            var rowFocused by remember { mutableStateOf(false) }
                                            Row(Modifier.onFocusChanged { rowFocused = it.hasFocus }, verticalAlignment = Alignment.CenterVertically) {
                                            Box(Modifier.weight(1f)) {
                                            if (row is SettingLinkRow && row.id == "edit_home") {
                                                LinkItem(row, { editingHome = true }, shape,
                                                    Modifier.rememberFocus(memory, row.id).layoutProbe("settings.row.edit_home"),
                                                    false, false)
                                            } else SettingRowItem(
                                                if (tv) tvFlagged(row, state.inspector[row.id]) else inspectorRow(row, state.inspector[row.id]), store, shape, memory, onOpen = { dialogs.row = it; if (tv) windowInfo?.value = row.id },
                                                selected = selection != null && row.id == (if (stack.size > 1) selectedSection ?: selection.id else HubGeneral),
                                                beside = selection != null,
                                                onActivated = { selection?.id = row.id },
                                            ) { slot, slotShape, slotModifier -> SettingSlotContent(slot.slot, app, slotShape, toasts, slotModifier) }
                                            }
                                            if (tv && state.inspector[row.id] != null) {
                                                PlezyIconButton(PlezyIcons.Info, T.settingsSections.moreInfoFor(row.title), {
                                                    windowInfo?.value = row.id
                                                }, Modifier.alpha(if (rowFocused) 1f else 0f).rememberFocus(memory, "info/${row.id}").layoutProbe("settings.info.${row.id}"), style = IconButtonStyle.PLAIN)
                                            }
                                            }
                                            val info = state.inspector[row.id]
                                            if (!tv && info != null && (info.reason != null || info.modified)) {
                                                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    if (info.reason != null) PlezyButton(T.settingsSections.setup(info.dependencyTitle.orEmpty()), {
                                                        memory.focus(row.id)
                                                        openSettingDependency(info, app)
                                                    }, style = ButtonStyle.TEXT)
                                                    if (info.modified) PlezyButton(T.settings.resetToDefault, { if (changedOnly) changedFocus.requestFocus() else memory.focus(row.id); store.activate("reset/${row.id}") }, style = ButtonStyle.TEXT)
                                                }
                                            }
                                        }
                                    }
                                },
                                group.footer,
                            )
                        }
                    }
                }
            }
            if (tv && id == SettingsPageId.SUBTITLE_STYLING && infoRow == null) {
                // Fork: on a TV the live picture stays beside the list, so every row's change shows while it is focused.
                Box(Modifier.weight(0.85f).fillMaxHeight().padding(top = 16.dp, end = LocalPlezyDimens.current.screenPadding)) {
                    SubtitlePreviewHeader()
                }
            }
            if (tv && dialogs.row != null && infoRow != null) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    CompositionLocalProvider(com.edde746.plezy.ui.components.LocalInlineOverlay provides true) {
                        val current = state.groups.flatMap { it.rows }.firstOrNull { it.id == dialogs.row?.id } ?: infoRow
                        RowOverlay(current, store, closeInfo)
                    }
                }
            } else if (tv && infoRow != null && detail != null) {
                androidx.compose.runtime.key(infoId) {
                    SettingsInfoPane(closeInfo, Modifier.weight(1f).fillMaxHeight()) {
                        FocusInspector(infoRow, detail, store, app, closeInfo, Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
    if (restore) RestoreFocus(memory, ready = !state.loading && targetReady && (id == SettingsPageId.HUB || infoId == null), fallback = target ?: if (id == SettingsPageId.HUB && beside) HubGeneral else firstFocusRow(shown.map { (_, rows) -> rows }))
    SettingsDialogsContent(dialogs, app, store, inlineRows = tv)
}

/**
 * Settings Search before anything is typed: a few terms worth trying, each a one-press shortcut into a real search
 * ([onPick] sets the query text so the result list below is the normal search, not a special idle view).
 */
@Composable
private fun SearchSuggestions(memory: FocusMemory, onPick: (String) -> Unit) {
    val suggestions = listOf(
        T.settings.subtitles to "subtitles",
        T.common.home to "home",
        T.settings.sidebar to "sidebar",
        T.settings.homeTrailerPreviews to "trailer",
        T.settings.audio to "audio",
    )
    ScrollRow(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).layoutProbe("settings.search.suggestions", reportsFocus = false),
        contentPadding = PaddingValues(horizontal = LocalPlezyDimens.current.screenPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((label, term) in suggestions) {
            item(key = "suggestion/$term") {
                PlezyChip(
                    label,
                    selected = false,
                    onClick = { onPick(term) },
                    modifier = Modifier.rememberFocus(memory, "search.suggestion.$term").layoutProbe("settings.search.suggestion.$term"),
                )
            }
        }
    }
}

/**
 * The pinned controls ([AppSettings.quickPins]), each row's current title and value probed from its owning task
 * section ([taskSection]); empty hints at pinning one from its info panel ([FocusInspector]). Selecting one jumps to
 * it there, closing this overlay first.
 */
@Composable
private fun QuickSettingsOverlay(app: AppSession, onClose: () -> Unit, onSelect: (task: String, rowId: String) -> Unit) {
    val deviceSettings = app.graph.data.deviceSettings
    val pins by remember(deviceSettings) { deviceSettings.observe(AppSettings.quickPins) }.collectAsState(AppSettings.quickPins.default)
    var resolved by remember { mutableStateOf<Map<String, Pair<String, SettingRow>>?>(null) }
    val locks by app.libraryLocks.state.collectAsState()
    LaunchedEffect(pins, locks) {
        if (pins.isEmpty()) {
            resolved = emptyMap()
        } else {
            resolved = null
            val page = app.settings.page(SettingsPageId.GENERAL, "section/quick")
            try {
                val found = mutableMapOf<String, Pair<String, SettingRow>>()
                for (group in page.state.first { !it.loading }.groups) {
                    for (row in group.rows) {
                        val key = settingKey(row.id)
                        if (key in pins && key !in found && !locks.blocksSettings(SettingsSections.gate(key))) {
                            found[key] = taskSection(row.id, group.id) to row
                        }
                    }
                }
                resolved = found
            } finally {
                page.release()
            }
        }
    }
    ModalOverlay(T.homeEditor.quick, onClose) {
        val current = resolved
        when {
            pins.isEmpty() || current?.isEmpty() == true -> SettingsNote(T.homeEditor.emptyPins)
            current == null -> LoadingState()
            else -> Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (key in pins) {
                    val (task, row) = current[key] ?: continue
                    GroupRow(row.title, onClick = { onSelect(task, row.id) }, value = rowValueLabel(row), valueBeside = true, trailing = { Chevron() })
                }
            }
        }
        PlezyButton(T.common.close, onClose, style = ButtonStyle.TEXT)
    }
}

/** Fork: the inspector owns a clipped viewport below Back, outside the button's focus bounds. */
@Composable
internal fun SettingsInfoPane(onClose: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val close = remember { FocusRequester() }
    Column(modifier.padding(8.dp).onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionLeft) { onClose(); true } else false
    }) {
        PlezyButton(T.common.back, onClose, Modifier.focusRequester(close).testTag("settings.info.back"), grows = false)
        Spacer(Modifier.height(12.dp))
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().testTag("settings.info.viewport")) { content() }
    }
    LaunchedEffect(Unit) { close.requestFocus() }
}

/**
 * The row a settings page focuses when no row had focus before: its first, past the Support Plezy offer that heads the
 * hub (a press there opens a purchase or a donation page, not a setting).
 */
internal fun firstFocusRow(groups: List<List<SettingRow>>): String? =
    groups.firstNotNullOfOrNull { rows -> rows.firstOrNull { !(it is SettingSlotRow && it.slot == SettingSlot.SUPPORTER) }?.id }

/**
 * The dialogs a settings page's events open ([SettingsEvents]): a question, a text field, a found update, an uploaded
 * log; and the overlay of the row ([row]: a number, text, checklist or colour row) the user opened. That one is kept
 * with the page, not in the row, so it stays open while its row leaves the list: the keyboard it raises shrinks the
 * window, and a row low on the page scrolls out of the shorter list.
 */
@Stable
internal class SettingsDialogs {
    var confirm by mutableStateOf<SettingsEvent.Confirm?>(null)
    var editText by mutableStateOf<SettingTextRow?>(null)
    var update by mutableStateOf<SettingsEvent.UpdateAvailable?>(null)
    var uploaded by mutableStateOf<String?>(null)
    var pairing by mutableStateOf<com.edde746.plezy.presentation.settings.RemoteControlInfo?>(null)
    var row by mutableStateOf<SettingRow?>(null)
}

/**
 * Acts on a settings store's [events]: opens pages and other features' screens, each shown through [place] (beside the
 * hub's list: in the place of the section open there) once [prepare] has made a page ready, opens [dialogs], saves and
 * opens files through the platform's dialogs for [store] (where the platform has none, nothing opens), clears the image
 * caches, shows messages in [toasts] and opens links.
 */
@Composable
internal fun SettingsEvents(
    app: AppSession,
    events: Flow<SettingsEvent>,
    toasts: SettingsToasts,
    dialogs: SettingsDialogs,
    store: SettingsPageStore?,
    place: (show: () -> Unit) -> Unit = { show -> show() },
    prepare: (suspend (Route.SettingsPage) -> Unit)? = null,
) {
    val platform = LocalPlezyPlatform.current
    val images = LocalPlatformContext.current
    val placer by rememberUpdatedState(place)
    val preparer by rememberUpdatedState(prepare)
    LaunchedEffect(events) {
        events.collect { event ->
            when (event) {
                is SettingsEvent.Open -> {
                    val route = Route.SettingsPage(event.page, event.arg)
                    preparer?.invoke(route)
                    placer { app.navigator.navigate(route) }
                }
                is SettingsEvent.PairRemote -> {
                    app.refreshPairingHost()
                    dialogs.pairing = app.settingsRemoteInfo() ?: event.info
                }
                is SettingsEvent.OpenExternal -> openExternal(event.target, app, placer)
                is SettingsEvent.Confirm -> dialogs.confirm = event
                is SettingsEvent.EditText -> dialogs.editText = event.row
                is SettingsEvent.SaveFile -> if (platform.hasFileDialogs) {
                    platform.saveFile(event.fileName, event.bytes.decodeToString()) { result ->
                        store?.exported(result == SaveResult.SAVED, if (result == SaveResult.FAILED) T.settings.saveFailed else null)
                    }
                } else {
                    store?.exported(false)
                }
                SettingsEvent.OpenFile -> if (platform.hasFileDialogs) {
                    platform.openFile(
                        opened = { _, text -> store?.imported(text.encodeToByteArray()) },
                        failed = { toasts.show(SettingsEvent.Message(T.settings.importSettingsInvalidFile, error = true)) },
                    )
                } else {
                    store?.imported(null)
                }
                SettingsEvent.OpenFontFile -> if (platform.hasFileDialogs) {
                    platform.openFont(
                        opened = { bytes -> store?.imported(bytes) },
                        failed = { toasts.show(SettingsEvent.Message(T.subtitlingStyling.notAFont, error = true)) },
                    )
                } else {
                    store?.imported(null)
                }
                SettingsEvent.ClearImageCache -> {
                    val loader = SingletonImageLoader.get(images)
                    loader.memoryCache?.clear()
                    withContext(Dispatchers.Default) { loader.diskCache?.clear() }
                }
                is SettingsEvent.Message -> toasts.show(event)
                is SettingsEvent.OpenUrl -> app.openUrl(event.url)
                is SettingsEvent.UpdateAvailable -> dialogs.update = event
                SettingsEvent.NativeUpdateCheck -> platform.updates?.let { updates -> launch { checkInstaller(updates, toasts) } }
                is SettingsEvent.LogsUploaded -> dialogs.uploaded = event.id
            }
        }
    }
}

/** The installer updater's check the user asked for: its dialog when the feed has an update, else a message. */
private suspend fun checkInstaller(updates: PlatformUpdates, toasts: SettingsToasts) {
    val found = try {
        updates.checkInstallerNow()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("settings", e) { "the installer updater's check failed" }
        toasts.show(SettingsEvent.Message(T.update.checkFailed, error = true))
        return
    }
    if (!found) toasts.show(SettingsEvent.Message(T.update.latestVersion))
}

/** The dialogs [dialogs] has open, acting on [store] (a question confirmed, a text stored, a row's value set). */
@Composable
internal fun SettingsDialogsContent(dialogs: SettingsDialogs, app: AppSession, store: SettingsPageStore?, inlineRows: Boolean = false) {
    dialogs.confirm?.let { question ->
        ConfirmDialog(
            question.title,
            question.message,
            question.confirmLabel,
            onConfirm = {
                dialogs.confirm = null
                store?.confirm(question.id)
            },
            onCancel = { dialogs.confirm = null },
            probe = "settings.confirm",
            destructive = question.destructive,
            confirmProbe = "settings.confirm.ok",
        )
    }
    dialogs.editText?.let { row ->
        TextOverlay(row, onSave = { store?.submitText(row.id, it) }, onReset = { store?.resetText(row.id) }, onDismiss = { dialogs.editText = null })
    }
    dialogs.update?.let { found -> UpdateDialog(found, app, onDismiss = { dialogs.update = null }) }
    dialogs.uploaded?.let { id -> UploadedDialog(id, onDismiss = { dialogs.uploaded = null }) }
    dialogs.pairing?.let { info ->
        com.edde746.plezy.ui.components.ModalOverlay(T.settings.remoteControlToken, { dialogs.pairing = null }) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Web configuration", style = MaterialTheme.typography.titleMedium)
                com.edde746.plezy.ui.components.QrCodeImage(info.webConfigUrl(), "Open web configuration", com.edde746.plezy.ui.components.qrSize(), Modifier.layoutProbe("settings.remote.web.qr"))
                androidx.compose.foundation.text.selection.SelectionContainer { Text(info.webConfigUrl(), style = MaterialTheme.typography.bodySmall) }
                Text(T.settings.remotePairHint(info.host), color = PlezyColors.TextMuted)
                Text("Remote-client pairing JSON", style = MaterialTheme.typography.titleMedium)
                com.edde746.plezy.ui.components.QrCodeImage(info.pairingJson(), T.settings.remoteControlToken, com.edde746.plezy.ui.components.qrSize(), Modifier.layoutProbe("settings.remote.qr"))
                androidx.compose.foundation.text.selection.SelectionContainer { Text(info.pairingJson(), style = MaterialTheme.typography.bodySmall) }
            }
            PlezyButton(T.common.close, { dialogs.pairing = null })
        }
    }
    val row = dialogs.row
    if (row != null && store != null && !inlineRows) {
        val page by store.state.collectAsState()
        val current = page.groups.flatMap { it.rows }.firstOrNull { it.id == row.id } ?: row
        RowOverlay(current, store, close = { dialogs.row = null })
    }
}

/** The overlay a number, checklist, text or colour row opens, storing through [store]; [close] ends it. */
@Composable
private fun RowOverlay(row: SettingRow, store: SettingsPageStore, close: () -> Unit) {
    when (row) {
        is SettingChoiceRow -> ModalOverlay(row.title, close) {
            // Fork: a visual setting previews the option under focus before it is chosen.
            var previewed by remember(row.id) { mutableStateOf(row.options.firstOrNull { it.selected }?.id) }
            // Fork: one full-width option per line with room between them, the chosen one marked, as menus are.
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                row.options.forEach { option ->
                    PlezySurface(
                        onClick = { store.choose(row.id, option.id); close() },
                        modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) previewed = option.id },
                        shape = RoundedCornerShape(12.dp),
                        color = if (option.selected) PlezyColors.SurfaceHigh else Color.Transparent,
                        selected = option.selected,
                        grows = false,
                    ) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                                if (option.selected) Icon(PlezyIcons.Check, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                            }
                            Text(option.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                SettingPreview(row.id, previewed, null, Modifier.padding(top = 12.dp))
            }
            PlezyButton(T.common.cancel, close, style = ButtonStyle.TEXT)
        }
        is SettingSliderRow -> SliderOverlay(row, { store.setSlider(row.id, it) }, close)
        is SettingNumberRow -> NumberOverlay(row, onSave = { store.setNumber(row.id, it) }, validate = { store.checkNumber(row.id, it) }, onDismiss = close)
        is SettingChecklistRow -> ChecklistSheet(row, onSave = { store.setChecked(row.id, it) }, onDismiss = close)
        is SettingTextRow -> TextOverlay(
            row,
            onSave = { store.submitText(row.id, it) },
            onReset = { store.resetText(row.id) },
            onDismiss = close,
            validate = { store.checkText(row.id, it) },
        )
        is SettingColorRow -> ColorSheet(row, onSave = { store.setColor(row.id, it) }, onDismiss = close)
        else -> Unit
    }
}

/** A found update: its version and notes, Close, and View Release (its page) where it has one. */
@Composable
private fun UpdateDialog(found: SettingsEvent.UpdateAvailable, app: AppSession, onDismiss: () -> Unit) {
    ModalOverlay(T.settings.updateAvailable, onDismiss) {
        Text(T.update.versionAvailable(found.version), style = MaterialTheme.typography.bodyLarge)
        found.notes?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = PlezyColors.TextMuted) }
        OverlayActions {
            PlezyButton(T.common.close, onDismiss, style = ButtonStyle.TEXT)
            found.url?.let { url ->
                PlezyButton(
                    T.update.viewRelease,
                    {
                        onDismiss()
                        app.openUrl(url)
                    },
                    style = ButtonStyle.PRIMARY,
                )
            }
        }
    }
}

/** The About page's head: the app's name over the store's [header] (its version, then what it is), centred. */
@Composable
private fun AboutHeader(header: String) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 16.dp).layoutProbe("settings.about.header", reportsFocus = false),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CouchGoblinLogo(Modifier.size(104.dp, 79.dp))
        Text(T.app.name, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
        for (line in header.lines()) {
            Text(line, style = MaterialTheme.typography.bodyMedium, color = PlezyColors.TextMuted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

/** The log was uploaded: its id, to quote in a report, with Copy. Harness names: `settings.uploaded.<id|copy>`. */
@Composable
private fun UploadedDialog(id: String, onDismiss: () -> Unit) {
    val platform = LocalPlezyPlatform.current
    ModalOverlay(T.messages.logsUploaded, onDismiss) {
        Text(T.messages.logId, style = MaterialTheme.typography.bodyMedium, color = PlezyColors.TextMuted)
        Text(id, Modifier.layoutProbe("settings.uploaded.id"), style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace))
        OverlayActions {
            PlezyButton(T.common.close, onDismiss, style = ButtonStyle.TEXT)
            PlezyButton(T.deepLinks.copy, { platform.setClipboardText(id) }, Modifier.layoutProbe("settings.uploaded.copy"), style = ButtonStyle.PRIMARY, icon = SettingSymbols.ContentCopy)
        }
    }
}

/**
 * One row of a row page, bound to [store] by its id, in [shape] (its place in its group), its focus kept in [memory]
 * under its id; a slot row is drawn by [slot]. A number, checklist, text or colour row hands itself to [onOpen], which
 * shows its overlay outside the list ([SettingsDialogs.row]). A link row that is [selected] is marked (the hub's row of
 * the section shown beside it) and tells [onActivated] as it acts; [beside] (the hub's list beside a section, a third of
 * the width) gives its subtitle two lines. Harness name: `settings.row.<id>`.
 */
@Composable
internal fun SettingRowItem(
    row: SettingRow,
    store: SettingsPageStore,
    shape: Shape,
    memory: FocusMemory,
    onOpen: (SettingRow) -> Unit,
    selected: Boolean = false,
    beside: Boolean = false,
    onActivated: () -> Unit = {},
    slot: @Composable (SettingSlotRow, Shape, Modifier) -> Unit,
) {
    val probe = "settings.row.${row.id}"
    val focus = Modifier.rememberFocus(memory, row.id)
    if (com.edde746.plezy.ui.theme.LocalAppearance.current.tv && row !is SettingSlotRow && row !is SettingOptionRow && row !is SettingLinkRow) {
        CompactTvRow(row, store, shape, focus.layoutProbe(probe), onOpen, onActivated)
        return
    }
    when (row) {
        is SettingToggleRow -> SettingToggleItem(row, { store.toggle(row.id, it) }, shape, focus.layoutProbe(probe))
        is SettingChoiceRow -> SettingChoiceItem(row, { store.choose(row.id, it) }, probe, shape, focus)
        is SettingNumberRow -> OverlayRow(row, shape, focus.layoutProbe(probe), subtitle = row.subtitle, onOpen = onOpen, value = row.trailingValue)
        is SettingSliderRow -> SliderItem(row, { store.setSlider(row.id, it) }, shape, focus, probe, onOpen)
        is SettingLinkRow -> if (row.id.startsWith("section/") && row.icon == null) SectionNavItem(row, selected, focus.layoutProbe(probe)) {
            onActivated()
            store.activate(row.id)
        } else LinkItem(row, {
            if (row.trailing == LinkTrailing.CHEVRON || row.id.startsWith("section/")) onActivated()
            store.activate(row.id)
        }, shape, focus.layoutProbe(probe), selected, beside)
        is SettingChecklistRow -> OverlayRow(row, shape, focus.layoutProbe(probe), subtitle = row.subtitle, onOpen = onOpen, value = row.trailingValue)
        is SettingTextRow -> OverlayRow(row, shape, focus.layoutProbe(probe), subtitle = row.subtitle, onOpen = onOpen, value = row.trailingValue, monospace = row.monospace)
        is SettingColorRow -> OverlayRow(row, shape, focus.layoutProbe(probe), subtitle = row.hex, onOpen = onOpen, trailing = { ColorDot(parseHex(row.hex), 28) })
        is SettingOptionRow -> OptionItem(row, { store.activate(row.id) }, { store.remove(row.id) }, shape, focus.layoutProbe(probe), probe)
        is SettingSlotRow -> slot(row, shape, focus.layoutProbe(probe))
    }
}

/**
 * A row that opens its overlay ([onOpen]): its title, [subtitle] ([monospace]: a pattern's), [value] and a chevron, or
 * [trailing].
 */
@Composable
private fun OverlayRow(
    row: SettingRow,
    shape: Shape,
    modifier: Modifier,
    subtitle: String?,
    onOpen: (SettingRow) -> Unit,
    value: String? = null,
    monospace: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    GroupRow(
        row.title, onClick = { onOpen(row) }, modifier = modifier, shape = shape, subtitle = subtitle, value = value, icon = row.icon?.vector,
        subtitleMonospace = monospace,
        trailing = { if (trailing != null) trailing() else Chevron() },
    )
}

/**
 * A row that acts when activated: its icon (the warning colour when [SettingLinkRow.accent]), title, the setting's
 * value beside it while short ([SettingLinkRow.trailingValue]), subtitle (at most [SettingLinkRow.subtitleLines] lines)
 * and a chevron, an external-link mark or nothing at its end; while [SettingLinkRow.busy] a spinner there, and a click
 * does nothing.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LinkItem(row: SettingLinkRow, onActivate: () -> Unit, shape: Shape, modifier: Modifier, selected: Boolean, beside: Boolean) {
    val trailing: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? = when {
        row.busy -> { { LoadingIndicator(Modifier.size(20.dp), color = LocalContentColor.current) } }
        row.trailing == LinkTrailing.CHEVRON -> { { Chevron() } }
        row.trailing == LinkTrailing.EXTERNAL -> { { Icon(PlezyIcons.OpenInNew, contentDescription = null, tint = PlezyColors.MutedContent) } }
        else -> null
    }
    GroupRow(
        row.title,
        onClick = { if (!row.busy) onActivate() },
        modifier = modifier,
        shape = shape,
        subtitle = row.subtitle,
        value = row.trailingValue,
        valueBeside = row.valueBeside,
        // Fork: TV rows carry no icons (CompactTvRow); a link row keeps one only when it warns.
        icon = row.icon?.vector?.takeIf { !com.edde746.plezy.ui.theme.LocalAppearance.current.tv || row.accent },
        enabled = row.enabled,
        selected = selected,
        destructive = row.destructive,
        iconTint = if (row.accent) PlezyColors.Warning else null,
        subtitleLines = if (beside) maxOf(row.subtitleLines, 2) else row.subtitleLines,
        trailing = trailing,
    )
}

/**
 * Fork: one entry of the settings sections' list: its name alone, slim, a soft accent pill and bar while it is the
 * open section, and a small warning dot with its note while something in it needs setup.
 */
@Composable
private fun SectionNavItem(row: SettingLinkRow, selected: Boolean, modifier: Modifier, onActivate: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    PlezySurface(
        onClick = onActivate,
        modifier = modifier.fillMaxWidth().semantics { this.selected = selected },
        shape = RoundedCornerShape(12.dp),
        color = if (selected) accent.copy(alpha = 0.14f) else Color.Transparent,
        selected = selected,
        grows = false,
    ) {
        Row(Modifier.heightIn(min = 44.dp).padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.padding(start = 4.dp, end = 10.dp).width(3.dp).height(20.dp).background(if (selected) accent else Color.Transparent, RoundedCornerShape(2.dp)))
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(
                    row.title,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                row.subtitle?.let {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(6.dp).background(PlezyColors.Warning, CircleShape))
                        Text(it, style = MaterialTheme.typography.labelLarge, color = PlezyColors.Warning, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/**
 * One value of a list ([SettingOptionRow]): its title and subtitle, a check while it is the chosen one (a click picks
 * it), and with [SettingOptionRow.removeLabel] a Delete button at its end, inside the row ([onRemove]). Harness name of
 * the button: `[probe].remove`.
 */
@Composable
private fun OptionItem(row: SettingOptionRow, onPick: () -> Unit, onRemove: () -> Unit, shape: Shape, modifier: Modifier, probe: String) {
    val remove = row.removeLabel
    val family = row.previewFamily?.let { f -> remember(f, row.previewFile) { previewFontFamily(f, row.previewFile) } }
    GroupRow(
        row.title,
        textFont = family,
        onClick = onPick,
        modifier = modifier.semantics { selected = row.selected },
        shape = shape,
        subtitle = row.subtitle,
        icon = row.icon?.vector,
        trailing = if (row.selected || remove != null) {
            {
                if (row.selected) Icon(PlezyIcons.Check, contentDescription = null, Modifier.size(22.dp))
                if (remove != null) PlezyIconButton(SettingSymbols.Delete, remove, onRemove, Modifier.layoutProbe("$probe.remove"), style = IconButtonStyle.PLAIN)
            }
        } else {
            null
        },
    )
}

/** The warning colour: an update waiting. */


/**
 * A continuous setting: the row's title and value over a slider (the D-pad's left and right move it), its end labels
 * under it. Every move writes. Harness name: `[probe]` on the slider.
 */
@Composable
private fun SliderItem(row: SettingSliderRow, onChange: (Double) -> Unit, shape: Shape, focus: Modifier, probe: String, onOpen: (SettingRow) -> Unit) {
    // The slider follows the finger at once; the store's value, once written, replaces it.
    var value by remember(row.value) { mutableFloatStateOf(row.value.toFloat()) }
    val tv = LocalWindowLayout.current.formFactor == FormFactor.TV
    // Fork: The page owns the dialog so recycling this lazy row cannot dismiss it.
    if (tv) {
        PlezySurface(onClick = { onOpen(row) }, modifier = focus.layoutProbe(probe).fillMaxWidth(), shape = shape, color = PlezyColors.SurfaceHigh, grows = false) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                RowHeading(row.title, T.settingsSections.adjustSlider, row.icon?.vector, Modifier.weight(1f))
                row.valueLabel?.let { Text(it, color = PlezyColors.MutedContent) }
            }
        }
        return
    }
    RowSurface(shape) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RowHeading(row.title, null, row.icon?.vector, Modifier.weight(1f))
            row.valueLabel?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = PlezyColors.MutedContent) }
        }
        PlezySlider(
            value,
            {
                value = it
                onChange(it.toDouble())
            },
            row.min.toFloat()..row.max.toFloat(),
            steps = (row.steps - 1).coerceAtLeast(0),
            label = row.title,
            modifier = focus.layoutProbe(probe),
        )
        if (row.startLabel != null || row.endLabel != null) {
            Row {
                Text(row.startLabel.orEmpty(), style = MaterialTheme.typography.bodySmall, color = PlezyColors.MutedContent, modifier = Modifier.weight(1f))
                Text(row.endLabel.orEmpty(), style = MaterialTheme.typography.bodySmall, color = PlezyColors.MutedContent)
            }
        }
    }
}

/** Fork: A TV slider dialog is owned by the page and enters on its adjustment control. */
@Composable
private fun SliderOverlay(row: SettingSliderRow, onChange: (Double) -> Unit, onDismiss: () -> Unit) {
    var value by remember(row.id) { mutableFloatStateOf(row.value.toFloat()) }
    val sliderFocus = remember { FocusRequester() }
    com.edde746.plezy.ui.components.ModalOverlay(row.title, onDismiss, initialFocus = sliderFocus) {
        PlezySlider(value, { value = it; onChange(it.toDouble()) }, row.min.toFloat()..row.max.toFloat(),
            steps = (row.steps - 1).coerceAtLeast(0), label = row.title, modifier = Modifier.focusRequester(sliderFocus))
        Text(row.valueLabel ?: value.toInt().toString(), color = PlezyColors.MutedContent)
        SettingPreview(row.id, null, value)
        PlezyButton(T.common.close, onDismiss, style = ButtonStyle.TEXT)
    }
}

/** A row that isn't one control: the grouped row's fill in [shape], [content] inside its padding. */
@Composable
private fun RowSurface(shape: Shape, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().background(PlezyColors.SurfaceHigh, shape).padding(horizontal = 16.dp, vertical = 12.dp), content = content)
}

/** A row's icon, title and subtitle, as [GroupRow] lays them out. */
@Composable
private fun RowHeading(title: String, subtitle: String?, icon: androidx.compose.ui.graphics.vector.ImageVector?, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        icon?.let { Icon(it, contentDescription = null, Modifier.size(22.dp), tint = PlezyColors.MutedContent) }
        RowText(title, subtitle)
    }
}

/** Fork: The inspector stays outside the scrolling list so a remote can reach setup and reset directly. */
@Composable
private fun FocusInspector(row: SettingRow, detail: SettingInspector, store: SettingsPageStore, app: AppSession, beforeSetup: () -> Unit, modifier: Modifier) {
    Column(modifier.clipToBounds().verticalScroll(rememberScrollState()).background(PlezyColors.Surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (detail.profile) T.settingsSections.scopeProfile else T.settingsSections.scopeDevice, Modifier.background(PlezyColors.SurfaceHigh, MaterialTheme.shapes.small).padding(horizontal = 8.dp, vertical = 4.dp), color = PlezyColors.TextMuted, style = MaterialTheme.typography.labelMedium)
        if (detail.advanced) Text(T.settingsSections.advanced, color = PlezyColors.PrimaryText, style = MaterialTheme.typography.labelMedium)
        Text(row.title, style = MaterialTheme.typography.titleLarge)
        val description = detail.description ?: when (row) {
            is SettingToggleRow -> row.subtitle
            is SettingChoiceRow -> row.caption
            is SettingLinkRow -> row.caption
            is SettingChecklistRow -> row.caption
            is SettingTextRow -> row.caption
            is SettingValueRow -> row.subtitle
            else -> null
        }
        description?.let { Text(it, color = PlezyColors.TextMuted, style = MaterialTheme.typography.bodyMedium) }
        // Fork: what a visual setting does, drawn at its current value.
        SettingPreviews.current(row).let { (option, value) -> SettingPreview(row.id, option, value) }
        Text(T.settingsSections.actsOn(detail.area), style = MaterialTheme.typography.labelLarge)
        detail.reason?.let { reason ->
            Text(T.settingsSections.inactive(reason), color = PlezyColors.Warning)
            PlezyButton(T.settingsSections.setup(detail.dependencyTitle.orEmpty()), {
                beforeSetup()
                openSettingDependency(detail, app)
            }, style = ButtonStyle.TEXT)
        }
        if (detail.modified) {
            Text("● " + T.settingsSections.modified, color = PlezyColors.PrimaryText, style = MaterialTheme.typography.labelMedium)
            PlezyButton(T.settings.resetToDefault, { beforeSetup(); store.activate("reset/${row.id}") }, style = ButtonStyle.TEXT)
        }
        val pinKey = settingKey(row.id)
        if (!row.id.startsWith("size/") && AppSettings.all.any { it.key == pinKey && it.policy.export }) {
            val deviceSettings = app.graph.data.deviceSettings
            val pins by remember(deviceSettings) { deviceSettings.observe(AppSettings.quickPins) }.collectAsState(AppSettings.quickPins.default)
            val pinned = pinKey in pins
            val coroutine = rememberCoroutineScope()
            PlezyButton(if (pinned) T.homeEditor.unpin else T.homeEditor.pin, {
                coroutine.launch { deviceSettings.update(AppSettings.quickPins) { if (pinned) it - pinKey else it + pinKey } }
            }, style = ButtonStyle.TEXT)
        }
    }
}

/** Fork: The stored toggle value remains legible beside the reason it currently has no effect. */
/** Fork: on TV a row that needs setup says so in its title, so a section's "needs setup" count points somewhere. */
private fun tvFlagged(row: SettingRow, detail: SettingInspector?): SettingRow {
    // Fork: only a missing connection is flagged; a row waiting on another option says why in its caption alone.
    if (detail?.reason == null || detail.dependency !in setOf("seerr", "tracker", "server")) return row
    val flag = "⚠ "
    return when (row) {
        is SettingToggleRow -> row.copy(title = flag + row.title, subtitle = T.settingsSections.inactive(detail.reason!!))
        is SettingChoiceRow -> row.copy(title = flag + row.title, caption = T.settingsSections.inactive(detail.reason!!))
        is SettingNumberRow -> row.copy(title = flag + row.title)
        is SettingSliderRow -> row.copy(title = flag + row.title)
        is SettingChecklistRow -> row.copy(title = flag + row.title, caption = T.settingsSections.inactive(detail.reason!!))
        is SettingLinkRow -> row.copy(title = flag + row.title)
        is SettingTextRow -> row.copy(title = flag + row.title)
        else -> row
    }
}

private fun inspectorRow(row: SettingRow, detail: SettingInspector?): SettingRow {
    val dot = if (detail?.modified == true) " ●" else ""
    val inactive = detail?.reason?.let { T.settingsSections.inactive(it) }
    return when (row) {
        is SettingToggleRow -> row.copy(title = row.title + dot, subtitle = inactive ?: row.subtitle)
        is SettingChoiceRow -> row.copy(title = row.title + dot, caption = inactive ?: row.caption)
        is SettingNumberRow -> row.copy(title = row.title + dot)
        is SettingSliderRow -> row.copy(title = row.title + dot)
        is SettingChecklistRow -> row.copy(title = row.title + dot, caption = inactive ?: row.caption)
        is SettingLinkRow -> row.copy(title = row.title + dot, icon = if (row.id.startsWith("section/")) null else row.icon, trailing = if (row.id.startsWith("section/")) LinkTrailing.NONE else row.trailing)
        is SettingTextRow -> row.copy(title = row.title + dot)
        else -> row
    }
}

/** Fork: Every setup action pushes its prerequisite so Back returns to the row that explained it. */
private fun openSettingDependency(detail: SettingInspector, app: AppSession) {
    when (val target = detail.dependency) {
        "seerr" -> app.navigator.navigate(Route.SeerrConnect)
        "server" -> app.onboarding.addConnection()
        "tracker" -> app.navigator.navigate(Route.Services)
        null -> Unit
        else -> app.navigator.navigate(Route.SettingsPage(SettingsPageId.GENERAL, "section/$target"))
    }
}

/** A row's current value, read for display without opening it: [CompactTvRow] and [QuickSettingsOverlay] share this. */
private fun rowValueLabel(row: SettingRow): String? = when (row) {
    is SettingToggleRow -> if (row.checked) T.player.options.on else T.common.off
    is SettingChoiceRow -> row.valueLabel
    is SettingNumberRow -> row.valueLabel
    is SettingSliderRow -> row.valueLabel
    is SettingChecklistRow -> row.valueLabel
    is SettingTextRow -> if (row.secret) null else row.value
    is SettingColorRow -> row.hex
    is SettingLinkRow -> row.valueLabel
    else -> null
}

/** Fork: TV settings expose a single title and current value; explanations live behind More info. */
@Composable
private fun CompactTvRow(row: SettingRow, store: SettingsPageStore, shape: Shape, modifier: Modifier, onOpen: (SettingRow) -> Unit, onActivated: () -> Unit) {
    val value = rowValueLabel(row)
    val enabled = when (row) {
        is SettingToggleRow -> row.enabled
        is SettingChoiceRow -> row.enabled
        is SettingLinkRow -> row.enabled && !row.busy
        else -> true
    }
    GroupRow(row.title, {
        when (row) {
            is SettingToggleRow -> store.toggle(row.id, !row.checked)
            is SettingChoiceRow -> onOpen(row)
            is SettingLinkRow -> { onActivated(); store.activate(row.id) }
            is SettingOptionRow -> store.activate(row.id)
            else -> onOpen(row)
        }
    }, modifier, shape, value = value, valueBeside = true, enabled = enabled, singleLineTitle = true)
}
