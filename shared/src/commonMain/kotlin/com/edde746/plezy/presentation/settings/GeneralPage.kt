package com.edde746.plezy.presentation.settings

import kotlinx.coroutines.launch
import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.presentation.navigation.NavigationTabs
import com.edde746.plezy.settings.AppLocale
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.WebUiLockMode
import com.edde746.plezy.settings.StartupSection
import com.edde746.plezy.strings.InterfaceLocale
import com.edde746.plezy.strings.Locales
import com.edde746.plezy.strings.T
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/**
 * Settings → General: the interface language, the startup section, the profile prompt (with more than
 * one profile), Force TV mode (Android and desktop systems) and fullscreen at launch (desktop systems).
 */
internal class GeneralPage(
    settings: DeviceSettingsRepository,
    private val session: SettingsSession,
    private val facts: StateFlow<SettingsFacts>,
    parentScope: CoroutineScope,
) : RowPageStore(settings, parentScope, { T.settings.general }) {
    private var profileCount = 0
    private var remoteControl: RemoteControlInfo? = null

    init {
        follow(session.profiles) { profileCount = it.size }
        follow(InterfaceLocale.tag) {}
        follow(session.remoteControl) { remoteControl = it }
        start(
            listOf(AppSettings.appLocale, AppSettings.startupSection, AppSettings.requireProfileSelectionOnOpen, AppSettings.forceTvMode, AppSettings.startInFullscreen, AppSettings.remoteControl, AppSettings.webUiEnabled, AppSettings.webUiLock, AppSettings.remoteControlPort, AppSettings.remoteControlName),
        )
    }

    override fun build(rows: Rows): List<SettingsGroup> {
        val facts = facts.value
        return listOfNotNull(
            SettingsGroup("language", T.settings.languageAndRegion, listOf(languageRow(rows))),
            SettingsGroup(
                "startup",
                T.settings.startup,
                listOfNotNull(
                    rows.choice(
                        STARTUP_SECTION,
                        AppSettings.startupSection,
                        T.settings.startupSection,
                        choices(StartupSection.entries, { NavigationTabs.startupOf(it).label }),
                        SettingIcon.HOME,
                    ),
                    if (profileCount > 1) {
                        rows.toggle(
                            REQUIRE_PROFILE_SELECTION,
                            AppSettings.requireProfileSelectionOnOpen,
                            T.settings.requireProfileSelectionOnOpen,
                            T.settings.requireProfileSelectionOnOpenDescription,
                            SettingIcon.PERSON,
                        )
                    } else {
                        null
                    },
                    if (facts.android || facts.desktopOs) {
                        rows.toggle(FORCE_TV_MODE, AppSettings.forceTvMode, T.settings.forceTvMode, T.settings.forceTvModeDescription, SettingIcon.TV)
                    } else {
                        null
                    },
                ),
            ),
            // Fork: the remote-control API, off by default.
            if (facts.android || facts.desktopOs) {
                SettingsGroup(
                    "remoteControl",
                    T.settings.remoteControlGroup,
                    listOfNotNull(
                        rows.toggle(REMOTE_CONTROL, AppSettings.remoteControl, T.settings.remoteControl, T.settings.remoteControlDescription, SettingIcon.TV),
                        rows.toggle(WEB_CONFIGURATION, AppSettings.webUiEnabled, T.settings.webConfiguration,
                            if (value(AppSettings.remoteControl)) T.settings.webConfigurationDescription else T.settings.webConfigurationRequiresRemote,
                            SettingIcon.TV, enabled = value(AppSettings.remoteControl)),
                        if (value(AppSettings.webUiEnabled)) rows.choice(
                            WEB_CONFIGURATION_LOCK,
                            AppSettings.webUiLock,
                            T.settings.webConfigurationLock,
                            choices(WebUiLockMode.entries, ::webUiLockLabel),
                            SettingIcon.LOCK,
                        ) else null,
                        if (value(AppSettings.webUiEnabled) && value(AppSettings.webUiLock) == WebUiLockMode.PASSWORD) rows.text(
                            WEB_CONFIGURATION_PASSWORD,
                            T.settings.webConfigurationPassword,
                            T.settings.webConfigurationPasswordDescription,
                            "",
                            T.settings.webConfigurationPassword,
                            T.settings.webConfigurationPasswordHint,
                            null,
                            SettingIcon.LOCK,
                            secret = true,
                        ) { typed ->
                            if (typed.isBlank()) T.settings.webConfigurationPasswordRequired else {
                                scope.launch {
                                    session.setWebUiPassword(typed)
                                    emit(SettingsEvent.Message(T.settings.webConfigurationPasswordSaved))
                                }
                                null
                            }
                        } else null,
                        if (value(AppSettings.webUiEnabled) && value(AppSettings.webUiLock) != WebUiLockMode.NONE) rows.link(
                            WEB_CONFIGURATION_SIGN_OUT,
                            T.settings.webConfigurationSignOutAll,
                            T.settings.webConfigurationSignOutAllDescription,
                            SettingIcon.LOGOUT,
                        ) {
                            confirmFirst(WEB_CONFIGURATION_SIGN_OUT, T.settings.webConfigurationSignOutAll, T.settings.webConfigurationSignOutAllConfirm, T.common.confirm, true) {
                                scope.launch {
                                    session.signOutWebUiSessions()
                                    emit(SettingsEvent.Message(T.settings.webConfigurationSignedOut))
                                }
                            }
                        } else null,
                        remoteControl?.let { info ->
                            rows.number(REMOTE_CONTROL_PORT, AppSettings.remoteControlPort, T.settings.remoteControlPort,
                                { it.toString() }, "Port", "", SettingIcon.TUNE)
                        },
                        remoteControl?.let {
                            val name = value(AppSettings.remoteControlName)
                            rows.text(
                                REMOTE_CONTROL_NAME,
                                T.settings.remoteControlName,
                                name.ifEmpty { T.settings.remoteControlNameUnset },
                                name,
                                T.settings.remoteControlName,
                                T.settings.remoteControlNameHint,
                                null,
                                SettingIcon.TV,
                            ) { typed ->
                                write(AppSettings.remoteControlName, typed.trim().take(40))
                                null
                            }
                        },
                        remoteControl?.let { info ->
                            rows.link(
                                REMOTE_CONTROL_TOKEN,
                                T.settings.remoteControlToken,
                                T.settings.remoteControlTokenCaption(info.port.toString()),
                                SettingIcon.MANAGE_ACCOUNTS,
                                trailing = LinkTrailing.NONE,
                                subtitleLines = 3,
                            ) { emit(SettingsEvent.PairRemote(info)) }
                        },
                        remoteControl?.error?.let { error ->
                            rows.link("remote_control_port_error", T.settings.remoteControlPort, error, SettingIcon.INFO, trailing = LinkTrailing.NONE) {}
                        },
                        remoteControl?.let {
                            rows.link("remote_control_revoke", T.settings.remoteRotateToken, null, SettingIcon.MANAGE_ACCOUNTS) {
                                confirmFirst("remote_control_revoke", T.settings.remoteRotateToken, T.settingsSections.remoteRevokeConfirm, T.common.confirm, true) {
                                    scope.launch {
                                        session.regenerateRemoteControlToken()
                                        emit(SettingsEvent.Message(T.settingsSections.remoteRevoked))
                                    }
                                }
                            }
                        },
                    ),
                )
            } else {
                null
            },
            if (facts.desktopOs) {
                SettingsGroup(
                    "window",
                    T.settings.window,
                    listOf(rows.toggle(START_IN_FULLSCREEN, AppSettings.startInFullscreen, T.settings.startInFullscreen, T.settings.startInFullscreenDescription, SettingIcon.FULLSCREEN)),
                )
            } else {
                null
            },
        )
    }

    /**
     * The interface language: every language named in itself, the one in use shown and marked in the menu (the
     * device's while none was chosen); a pick switches the interface at once. No "system" option: only Reset returns to
     * the device's languages.
     */
    private fun languageRow(rows: Rows): SettingChoiceRow {
        val stored = AppLocale.fromStored(value(AppSettings.appLocale))
        val shown = Locales.resolve(T.locale).let { tag -> LANGUAGE_CHOICES.firstOrNull { (locale, _) -> locale.tag == tag } }
        return rows.choice(
            LANGUAGE,
            T.settings.language,
            LANGUAGE_CHOICES.map { (locale, name) -> Choice<AppLocale?>(locale, locale.storedName, name) },
            stored ?: shown?.first,
            SettingIcon.LANGUAGE,
            unselectedLabel = shown?.second.orEmpty(),
        ) { picked ->
            val locale = checkNotNull(picked)
            InterfaceLocale.setChosen(locale.tag)
            write(AppSettings.appLocale, locale.storedName)
        }
    }

    companion object {
        const val REMOTE_CONTROL = "remote_control"
        const val WEB_CONFIGURATION = "web_ui_enabled"
        const val WEB_CONFIGURATION_LOCK = "web_ui_lock"
        const val WEB_CONFIGURATION_PASSWORD = "web_ui_password"
        const val WEB_CONFIGURATION_SIGN_OUT = "web_ui_sign_out_all"
        const val REMOTE_CONTROL_PORT = "remote_control_port"
        const val REMOTE_CONTROL_TOKEN = "remote_control_token"
        const val REMOTE_CONTROL_NAME = "remote_control_name"
        const val LANGUAGE = "language"
        const val STARTUP_SECTION = "startup_section"
        const val REQUIRE_PROFILE_SELECTION = "require_profile_selection_on_open"
        const val FORCE_TV_MODE = "force_tv_mode"
        const val START_IN_FULLSCREEN = "start_in_fullscreen"
    }

    private fun webUiLockLabel(mode: WebUiLockMode): String = when (mode) {
        WebUiLockMode.NONE -> T.settings.webConfigurationLockNone
        WebUiLockMode.APP_PIN -> T.settings.webConfigurationLockAppPin
        WebUiLockMode.PASSWORD -> T.settings.webConfigurationLockPassword
    }
}
