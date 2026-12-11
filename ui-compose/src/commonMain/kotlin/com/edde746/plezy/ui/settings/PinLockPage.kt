package com.edde746.plezy.ui.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.model.MediaLibrary
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.settings.SettingChoiceOption
import com.edde746.plezy.presentation.settings.SettingChoiceRow
import com.edde746.plezy.presentation.settings.SettingToggleRow
import com.edde746.plezy.presentation.settings.SettingsEvent
import com.edde746.plezy.presentation.settings.SettingsPageId
import com.edde746.plezy.servers.LOCK_IDLE_CHOICES
import com.edde746.plezy.servers.LibraryLockConfig
import com.edde746.plezy.servers.LibraryLockEligibility
import com.edde746.plezy.servers.LibraryLockState
import com.edde746.plezy.servers.LibraryUnlockResult
import com.edde746.plezy.servers.LockGate
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.icons.PlezyIcons
import com.edde746.plezy.ui.probe.layoutProbe
import kotlinx.coroutines.launch

/**
 * Fork: what the PIN lock's rows show and do, on its own page ([PinLockPane]) and in Manage libraries' "Requires PIN"
 * checkboxes. Both read [state] and write through the same store, so a change on one page shows on the other.
 */
internal class PinLockUi(
    val state: LibraryLockState,
    /** The master switch: on sets the lock up (asks for a PIN), off removes it (asks for the PIN first). */
    val onEnabled: (Boolean) -> Unit = {},
    val onUnlock: () -> Unit = {},
    val onChangePin: () -> Unit = {},
    val onUseProfilePin: () -> Unit = {},
    val onIdleMinutes: (Int) -> Unit = {},
    val onLocked: (globalKey: String, locked: Boolean) -> Unit = { _, _ -> },
    val onGate: (LockGate, Boolean) -> Unit = { _, _ -> },
    val onOpenPage: () -> Unit = {},
)

/** Fork: the PIN lock's rows over the device's lock store; messages go to [toasts]. */
@Composable
internal fun rememberLockUi(app: AppSession, toasts: SettingsToasts): PinLockUi {
    val locks = app.libraryLocks
    val state by locks.state.collectAsState()
    val scope = rememberCoroutineScope()
    fun report(result: LibraryUnlockResult) {
        lockMessage(result)?.let { toasts.show(SettingsEvent.Message(it, error = true)) }
    }
    return PinLockUi(
        state = state,
        onEnabled = { on -> scope.launch { report(locks.setEnabled(on)) } },
        onUnlock = { scope.launch { report(locks.unlock()) } },
        onChangePin = { scope.launch { report(locks.changePin()) } },
        onUseProfilePin = { scope.launch { report(locks.useProfilePin()) } },
        onIdleMinutes = { minutes -> scope.launch { locks.setIdleMinutes(minutes) } },
        onLocked = { key, locked -> scope.launch { locks.setLocked(key, locked) } },
        onGate = { gate, on -> scope.launch { locks.setGate(gate, on) } },
        onOpenPage = { app.navigator.navigate(Route.SettingsPage(SettingsPageId.PIN_LOCK)) },
    )
}

/** Fork: Settings › PIN Lock: everything the PIN can protect, in one place. */
@Composable
internal fun PinLockPage(app: AppSession) {
    val toasts = remember { SettingsToasts() }
    val list = rememberLazyListState()
    val lock = rememberLockUi(app, toasts)
    val store = remember { app.libraries() }
    val libraries = store?.state?.collectAsState()?.value?.libraries.orEmpty()
    SettingsPageFrame(T.libraries.locks.title, app, hub = false, toasts, scrolled = { list.canScrollBackward }) {
        PinLockPane(lock, libraries, list)
    }
}

/**
 * Fork: the PIN Lock page. The master switch (off by default), the PIN, auto-relock, the protected libraries and the
 * protected features. While the lock is off or closed, the lists show what they hold but take no change: turning the
 * lock on, or unlocking it, comes first.
 */
@Composable
internal fun PinLockPane(lock: PinLockUi, libraries: List<MediaLibrary>, list: LazyListState = rememberLazyListState()) {
    val state = lock.state
    val on = state.config.isSetUp
    val open = state.unlocked
    val multiple = libraries.mapNotNullTo(HashSet()) { it.serverId }.size > 1
    SettingsList(state = list) {
        settingsGroup(
            "pinLock",
            null,
            listOf(
                SettingsItem("pinLock.enabled") { shape ->
                    SettingToggleItem(
                        SettingToggleRow(
                            "enabled", T.libraries.locks.title, pinLockSummary(state),
                            checked = on, enabled = state.eligibility != LibraryLockEligibility.NOT_ADMIN,
                        ),
                        lock.onEnabled, shape, Modifier.layoutProbe("settings.pinLock.enabled"),
                    )
                },
                if (!on || open) null else SettingsItem("pinLock.unlock") { shape ->
                    SettingsLinkRow(
                        T.libraries.locks.unlockToChange, null, null, lock.onUnlock, shape,
                        Modifier.layoutProbe("settings.pinLock.unlock"), icon = PlezyIcons.Lock,
                    )
                },
                if (!open) null else SettingsItem("pinLock.changePin") { shape ->
                    SettingsLinkRow(
                        T.libraries.locks.changePin,
                        if (state.config.appPin) T.libraries.locks.usesAppPin else T.libraries.locks.usesProfilePin,
                        null, lock.onChangePin, shape, Modifier.layoutProbe("settings.pinLock.changePin"),
                    )
                },
                if (!open || !state.config.appPin || state.eligibility != LibraryLockEligibility.PROFILE_PIN) null else SettingsItem("pinLock.profilePin") { shape ->
                    SettingsLinkRow(
                        T.libraries.locks.useProfilePin, null, null, lock.onUseProfilePin, shape,
                        Modifier.layoutProbe("settings.pinLock.profilePin"),
                    )
                },
            ),
            footer = T.libraries.locks.note,
        )
        settingsGroup(
            "pinLock.relock",
            T.libraries.locks.autoRelock,
            listOf(SettingsItem("pinLock.idle") { shape ->
                SettingChoiceItem(
                    SettingChoiceRow(
                        "idle", T.libraries.locks.idle, null,
                        LOCK_IDLE_CHOICES.map { minutes ->
                            SettingChoiceOption(minutes.toString(), idleLabel(minutes), minutes == state.config.idleMinutes)
                        },
                        enabled = open,
                    ),
                    { lock.onIdleMinutes(it.toInt()) }, "settings.pinLock.idle", shape,
                )
            }),
            footer = T.libraries.locks.relockBackground,
        )
        if (libraries.isNotEmpty()) {
            protectedLibrariesGroup("pinLock.libraries", T.libraries.locks.protectedLibraries, lock, libraries, multiple, footer = null)
        }
        settingsGroup(
            "pinLock.gates",
            T.libraries.locks.protectedFeatures,
            LockGate.entries.filter { it != LockGate.LIBRARIES }.map { gate ->
                SettingsItem("pinLock.gate.${gate.name}") { shape ->
                    val gateState = pinLockGateRowState(state.config, open, gate)
                    SettingToggleItem(
                        SettingToggleRow(
                            "gate.${gate.name}", gateLabel(gate),
                            when {
                                gate.alwaysOn -> T.libraries.locks.always
                                gateState.coveredByAllSettings -> T.libraries.locks.coveredByAllSettings
                                else -> null
                            },
                            checked = gateState.checked, enabled = gateState.enabled,
                        ),
                        { checked -> lock.onGate(gate, checked) }, shape,
                        Modifier.layoutProbe("settings.pinLock.gate.${gate.name.lowercase()}"),
                    )
                }
            },
            footer = if (on) null else T.libraries.locks.suggested,
        )
    }
}

/**
 * The state a protected-feature row displays. All of Settings temporarily covers its Settings sections without
 * changing their stored values, which become visible again as soon as that gate is off.
 */
internal data class PinLockGateRowState(
    val checked: Boolean,
    val enabled: Boolean,
    val coveredByAllSettings: Boolean,
)

internal fun pinLockGateRowState(
    config: LibraryLockConfig,
    unlocked: Boolean,
    gate: LockGate,
): PinLockGateRowState {
    val coveredByAllSettings = gate.section && !gate.alwaysOn && config.gateOn(LockGate.SETTINGS)
    return PinLockGateRowState(
        checked = coveredByAllSettings || config.gateOn(gate),
        enabled = unlocked && !gate.alwaysOn && !coveredByAllSettings,
        coveredByAllSettings = coveredByAllSettings,
    )
}

/**
 * Fork: one checkbox per library for "needs the PIN", on the PIN Lock page and in Manage libraries: both write the
 * lock's one stored set. Changes need the lock on and open.
 */
internal fun LazyListScope.protectedLibrariesGroup(
    key: String,
    header: String,
    lock: PinLockUi,
    libraries: List<MediaLibrary>,
    multiple: Boolean,
    footer: String?,
) {
    settingsGroup(
        key,
        header,
        libraries.map { library ->
            SettingsItem("$key.${library.globalKey}") { shape ->
                SettingToggleItem(
                    SettingToggleRow(
                        "requiresPin.${library.globalKey}", library.title, library.serverName.takeIf { multiple },
                        checked = library.globalKey in lock.state.config.lockedKeys, enabled = lock.state.unlocked,
                    ),
                    { checked -> lock.onLocked(library.globalKey, checked) }, shape,
                    Modifier.layoutProbe("$key.${library.globalKey}"),
                    contentTitle = true,
                    tickBox = true,
                )
            }
        },
        footer = footer,
    )
}

/** Fork: the lock's state in a line: off, on and locked, or on and open. */
internal fun pinLockSummary(state: LibraryLockState): String = when {
    !state.config.isSetUp -> T.libraries.locks.statusOff
    state.unlocked -> T.libraries.locks.statusOpen
    state.eligibility == LibraryLockEligibility.NOT_ADMIN -> T.libraries.locks.notAdmin
    else -> T.libraries.locks.statusClosed
}

/** Fork: why a lock action didn't happen, or null when there's nothing to say (it worked, or the user cancelled). */
internal fun lockMessage(result: LibraryUnlockResult): String? = when (result) {
    LibraryUnlockResult.UNLOCKED, LibraryUnlockResult.CANCELLED, LibraryUnlockResult.NOT_SET_UP -> null
    LibraryUnlockResult.FAILED -> T.libraries.locks.unlockFailed
    LibraryUnlockResult.NOT_OWNER -> T.libraries.locks.notOwner
    LibraryUnlockResult.NOT_ELIGIBLE -> T.libraries.locks.notAdmin
}

/** Fork: a gate's name in "Protected features". */
internal fun gateLabel(gate: LockGate): String = when (gate) {
    LockGate.LIBRARIES -> T.libraries.locks.gates.libraries
    LockGate.SETTINGS -> T.libraries.locks.gates.settings
    LockGate.SETTINGS_APPEARANCE -> T.libraries.locks.gates.settingsAppearance
    LockGate.SETTINGS_PLAYBACK -> T.libraries.locks.gates.settingsPlayback
    LockGate.SETTINGS_CONNECTIONS -> T.libraries.locks.gates.settingsConnections
    LockGate.SETTINGS_PROFILES_AND_LOCK -> T.libraries.locks.gates.settingsProfilesAndLock
    LockGate.SEERR_REQUEST -> T.libraries.locks.gates.seerrRequest
    LockGate.SEERR_MANAGE -> T.libraries.locks.gates.seerrManage
    LockGate.MEDIA_MANAGER -> T.libraries.locks.gates.mediaManager
    LockGate.CALENDAR -> T.libraries.locks.gates.calendar
    LockGate.DELETE_MEDIA -> T.libraries.locks.gates.deleteMedia
}

private fun idleLabel(minutes: Int): String = when {
    minutes <= 0 -> T.libraries.locks.idleNever
    minutes % 60 == 0 -> T.libraries.locks.idleHours((minutes / 60).toString())
    else -> T.libraries.locks.idleMinutes(minutes.toString())
}
