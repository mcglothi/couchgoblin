package com.edde746.plezy.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.presentation.settings.BackupStore
import com.edde746.plezy.presentation.settings.BackupView
import com.edde746.plezy.presentation.settings.backupTimeText
import com.edde746.plezy.presentation.settings.DestinationUi
import com.edde746.plezy.presentation.settings.SettingChoiceOption
import com.edde746.plezy.presentation.settings.SettingChoiceRow
import com.edde746.plezy.presentation.settings.SettingToggleRow
import com.edde746.plezy.settings.backup.DestinationKind
import com.edde746.plezy.settings.backup.smbSupported
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.ButtonStyle
import com.edde746.plezy.ui.components.PasswordField
import com.edde746.plezy.ui.components.PlezyButton
import com.edde746.plezy.ui.components.SystemBackHandler
import com.edde746.plezy.ui.focus.remoteLeavesField
import com.edde746.plezy.ui.focus.rememberKeyboardOnSelect
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.LocalPlezyDimens

/** Fork: a guided, remote-friendly replacement for the old raw Git Sync form. */
@Composable
internal fun BackupSyncPage(app: AppSession) {
    val store = app.backupStore
    val state by store.state.collectAsState()
    val view = state.view
    if (view !is BackupView.Main) SystemBackHandler { store.showMain() }
    SettingsPageFrame(T.backup.title, app, hub = false, toasts = remember { SettingsToasts() }, onBack = {
        if (view is BackupView.Main) app.navigator.back() else store.showMain()
    }) {
        when (view) {
            BackupView.Main -> BackupMain(store, state.destinations, state.schedule, state.autoDestinationId, state.lastBackup?.let {
                T.backup.lastBackup(it.timeText, it.destinationLabel)
            } ?: T.backup.noBackupsYet, state.gitConfigured, state.gitLabel, state.busy, state.message, state.error)
            is BackupView.Setup -> BackupSetup(store, view, state.busy, state.error)
            BackupView.BackUp -> BackupNow(store, state.destinations, state.busy, state.error)
            BackupView.RestorePick -> RestoreSource(store, state.destinations, state.busy, state.error)
            is BackupView.Snapshots -> SnapshotList(store, view, state.busy, state.error)
            is BackupView.RestorePreview -> RestorePreview(store, view, state.busy, state.error)
            is BackupView.Done -> DoneView(store, view.message)
        }
    }
}

@Composable
private fun BackupMain(
    store: BackupStore, destinations: List<DestinationUi>, schedule: String, autoId: String?, last: String,
    gitConfigured: Boolean, gitLabel: String?, busy: Boolean, message: String?, error: String?,
) {
    var chooser by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    SettingsList {
        // The status is the group's heading, not a row: the remote lands on "Back up now", not on a line of text.
        settingsGroup("backup.status", last, listOf(
            SettingsItem("backup.now") { shape -> SettingsLinkRow(T.backup.backUpNow, null, null, store::startBackup, shape, Modifier.layoutProbe("settings.backup.now")) },
            SettingsItem("backup.restore") { shape -> SettingsLinkRow(T.backup.restore, null, null, store::startRestore, shape, Modifier.layoutProbe("settings.backup.restore")) },
        ))
        settingsGroup("backup.destinations", T.backup.where, buildList {
            destinations.filter { it.kind != DestinationKind.GIT }.forEach { destination ->
                add(SettingsItem("backup.destination.${destination.id}") { shape ->
                    SettingsLinkRow(destination.label, destination.subtitle, null, { selected = destination.id }, shape,
                        Modifier.layoutProbe("settings.backup.destination.${destination.id}"))
                })
            }
            add(SettingsItem("backup.git") { shape ->
                SettingsLinkRow(T.backup.git, if (gitConfigured) gitLabel else T.backup.setUp, null,
                    { if (gitConfigured) selected = "git" else store.addDestination(DestinationKind.GIT) }, shape, Modifier.layoutProbe("settings.backup.git"))
            })
            add(SettingsItem("backup.add") { shape -> SettingsLinkRow(T.backup.addPlace, null, null, { chooser = !chooser }, shape, Modifier.layoutProbe("settings.backup.add")) })
            if (chooser) {
                if (smbSupported) add(SettingsItem("backup.add.smb") { shape -> SettingsLinkRow(T.backup.networkShare, null, null, { store.addDestination(DestinationKind.SMB) }, shape, Modifier.layoutProbe("settings.backup.add.smb")) })
                add(SettingsItem("backup.add.webdav") { shape -> SettingsLinkRow(T.backup.webDav, null, null, { store.addDestination(DestinationKind.WEBDAV) }, shape, Modifier.layoutProbe("settings.backup.add.webdav")) })
                add(SettingsItem("backup.add.lan") { shape -> SettingsLinkRow(T.backup.anotherDevice, null, null, { store.addDestination(DestinationKind.LAN) }, shape, Modifier.layoutProbe("settings.backup.add.lan")) })
                add(SettingsItem("backup.add.git") { shape -> SettingsLinkRow(T.backup.gitRepository, null, null, { store.addDestination(DestinationKind.GIT) }, shape, Modifier.layoutProbe("settings.backup.add.git")) })
            }
            selected?.let { id ->
                val destination = destinations.firstOrNull { it.id == id }
                if (destination?.writable == true && id != "git") add(SettingsItem("backup.destination.$id.auto") { shape -> SettingsLinkRow(T.backup.useAutomatic, null, null, { store.setAutoDestination(id); selected = null }, shape, Modifier.layoutProbe("settings.backup.destination.$id.auto")) })
                if (id != "device") add(SettingsItem("backup.destination.$id.edit") { shape -> SettingsLinkRow(T.backup.edit, null, null, { if (id == "git") store.addDestination(DestinationKind.GIT) else store.editDestination(id) }, shape, Modifier.layoutProbe("settings.backup.destination.$id.edit")) })
                if (id != "device") add(SettingsItem("backup.destination.$id.remove") { shape -> SettingsLinkRow(T.backup.remove, null, null, { store.removeDestination(id); selected = null }, shape, Modifier.layoutProbe("settings.backup.destination.$id.remove")) })
            }
        })
        settingsGroup("backup.automatic", T.backup.automatic, listOf(
            SettingsItem("backup.schedule") { shape ->
                SettingChoiceItem(SettingChoiceRow("backupSchedule", T.backup.automatic, null, listOf(
                    SettingChoiceOption("off", T.backup.off, schedule == "off"), SettingChoiceOption("daily", T.backup.daily, schedule == "daily"),
                    SettingChoiceOption("change", T.backup.whenChanged, schedule == "change"),
                )), store::setSchedule, "settings.backup.schedule", shape)
            },
            SettingsItem("backup.autoDestination") { shape ->
                val options = destinations.filter { it.writable && it.kind != DestinationKind.GIT }.map { SettingChoiceOption(it.id, it.label, it.id == autoId) }
                SettingChoiceItem(SettingChoiceRow("backupDestination", T.backup.automaticDestination, null, options, enabled = options.isNotEmpty()), { store.setAutoDestination(it) }, "settings.backup.destination", shape)
            },
        ), footer = T.backup.automaticNote)
        message?.let { item("backup.message") { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.layoutProbe("settings.backup.message")) } }
        error?.let { item("backup.error") { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.layoutProbe("settings.backup.error")) } }
    }
}

@Composable
private fun BackupSetup(store: BackupStore, setup: BackupView.Setup, busy: Boolean, outerError: String?) {
    val keyboard = rememberKeyboardOnSelect()
    val fields = remember(setup.kind, setup.editingId) { SetupFields(setup.values) }
    LaunchedEffect(setup.values) { fields.set(setup.values) }
    var advanced by remember { mutableStateOf(false) }
    val title = when (setup.kind) {
        DestinationKind.SMB -> if (setup.step == 1) T.backup.whereStep else if (setup.step == 2) T.backup.signInStep else T.backup.nameStep
        DestinationKind.WEBDAV -> if (setup.step == 1) T.backup.addressStep else if (setup.step == 2) T.backup.signInStep else T.backup.nameStep
        DestinationKind.LAN -> if (setup.step == 1) T.backup.addressStep else if (setup.step == 2) T.backup.codeStep else T.backup.nameStep
        DestinationKind.GIT -> if (setup.step == 1) T.backup.hostStep else if (setup.step == 2) T.backup.repositoryStep else T.backup.tokenStep
        DestinationKind.DEVICE -> T.backup.nameStep
    }
    Column(Modifier.fillMaxWidth().fillMaxHeight().verticalScroll(rememberScrollState()).padding(LocalPlezyDimens.current.screenPadding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(T.backup.step(setup.step.toString(), title), style = MaterialTheme.typography.titleMedium)
        when (setup.kind) {
            DestinationKind.SMB -> when (setup.step) {
                1 -> { FormField(T.backup.host, T.backup.smbHostHelp, fields.host, keyboard, "settings.backup.setup.host"); FormField(T.backup.share, T.backup.smbShareHelp, fields.share, keyboard, "settings.backup.setup.share") }
                2 -> { FormField(T.backup.username, T.backup.smbUserHelp, fields.username, keyboard, "settings.backup.setup.username"); SecretField(T.backup.password, T.backup.passwordHelp, fields.secret, keyboard, "settings.backup.setup.password") }
                else -> { FormField(T.backup.name, T.backup.nameHelp, fields.label, keyboard, "settings.backup.setup.label") }
            }
            DestinationKind.WEBDAV -> when (setup.step) {
                1 -> FormField(T.backup.url, T.backup.webDavHelp, fields.url, keyboard, "settings.backup.setup.url")
                2 -> { FormField(T.backup.username, T.backup.webDavUserHelp, fields.username, keyboard, "settings.backup.setup.username"); SecretField(T.backup.password, T.backup.passwordHelp, fields.secret, keyboard, "settings.backup.setup.password") }
                else -> FormField(T.backup.name, T.backup.nameHelp, fields.label, keyboard, "settings.backup.setup.label")
            }
            DestinationKind.LAN -> when (setup.step) {
                1 -> FormField(T.backup.host, T.backup.lanHelp, fields.host, keyboard, "settings.backup.setup.host")
                2 -> SecretField(T.backup.code, T.backup.lanHelp, fields.secret, keyboard, "settings.backup.setup.code")
                else -> FormField(T.backup.name, T.backup.nameHelp, fields.label, keyboard, "settings.backup.setup.label")
            }
            DestinationKind.GIT -> when (setup.step) {
                1 -> {
                    Text(T.backup.gitHostHelp, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlezyButton(T.settingsSync.github, { fields.provider.setTextAndPlaceCursorAtEnd("github") }, style = if (fields.provider.text.toString() == "github") ButtonStyle.PRIMARY else ButtonStyle.SECONDARY, modifier = Modifier.layoutProbe("settings.backup.setup.github"), grows = false)
                        PlezyButton(T.settingsSync.forgejo, { fields.provider.setTextAndPlaceCursorAtEnd("forgejo") }, style = if (fields.provider.text.toString() == "forgejo") ButtonStyle.PRIMARY else ButtonStyle.SECONDARY, modifier = Modifier.layoutProbe("settings.backup.setup.forgejoProvider"), grows = false)
                    }
                    if (fields.provider.text.toString() == "forgejo") FormField(T.backup.forgejoUrl, T.backup.forgejoHelp, fields.baseUrl, keyboard, "settings.backup.setup.forgejo")
                }
                2 -> { FormField(T.backup.owner, T.backup.gitOwnerHelp, fields.owner, keyboard, "settings.backup.setup.owner"); FormField(T.backup.repository, T.backup.gitRepositoryHelp, fields.repo, keyboard, "settings.backup.setup.repo") }
                else -> SecretField(T.backup.token, T.backup.tokenHelp, fields.secret, keyboard, "settings.backup.setup.token")
            }
            DestinationKind.DEVICE -> Unit
        }
        if (setup.kind in setOf(DestinationKind.SMB, DestinationKind.LAN, DestinationKind.GIT)) {
            PlezyButton(T.backup.advanced, { advanced = !advanced }, modifier = Modifier.layoutProbe("settings.backup.setup.advanced"), grows = false)
            if (advanced) when (setup.kind) {
                DestinationKind.SMB -> { FormField(T.backup.domain, T.backup.domainHelp, fields.domain, keyboard, "settings.backup.setup.domain"); FormField(T.backup.folder, T.backup.folderHelp, fields.folder, keyboard, "settings.backup.setup.folder") }
                DestinationKind.LAN -> FormField(T.backup.port, T.backup.portHelp, fields.port, keyboard, "settings.backup.setup.port")
                DestinationKind.GIT -> { FormField(T.backup.branch, T.backup.branchHelp, fields.branch, keyboard, "settings.backup.setup.branch"); FormField(T.backup.pathPrefix, T.backup.pathPrefixHelp, fields.prefix, keyboard, "settings.backup.setup.prefix") }
                else -> Unit
            }
        }
        (setup.error ?: outerError)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlezyButton(T.backup.back, { store.setupBack(fields.values()) }, enabled = !busy, modifier = Modifier.layoutProbe("settings.backup.setup.back"), grows = false)
            if (setup.step < 3) PlezyButton(T.backup.next, { store.setupNext(fields.values()) }, style = ButtonStyle.PRIMARY, enabled = !busy, modifier = Modifier.layoutProbe("settings.backup.setup.next"), grows = false)
            else PlezyButton(if (setup.error != null) T.backup.retry else T.backup.save, { if (setup.error != null) store.retrySetup() else store.saveSetup(fields.values(), fields.secret.text.toString()) }, style = ButtonStyle.PRIMARY, busy = busy, enabled = !busy, modifier = Modifier.layoutProbe("settings.backup.setup.save"), grows = false)
        }
    }
}

@Composable
private fun BackupNow(store: BackupStore, destinations: List<DestinationUi>, busy: Boolean, error: String?) {
    var id by remember { mutableStateOf((destinations.firstOrNull { it.writable && it.isAuto } ?: destinations.firstOrNull { it.writable })?.id.orEmpty()) }
    var include by remember { mutableStateOf(false) }
    val keyboard = rememberKeyboardOnSelect(); val passphrase = remember { TextFieldState() }; val confirm = remember { TextFieldState() }
    Column(Modifier.fillMaxWidth().fillMaxHeight().verticalScroll(rememberScrollState()).padding(LocalPlezyDimens.current.screenPadding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(T.backup.chooseDestination, style = MaterialTheme.typography.titleMedium)
        destinations.filter { it.writable }.forEach { destination -> PlezyButton(destination.label, { id = destination.id }, style = if (id == destination.id) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY, modifier = Modifier.layoutProbe("settings.backup.now.${destination.id}"), grows = false) }
        if (id == "git") Text(T.backup.gitNoSecrets) else {
            SettingToggleItem(SettingToggleRow("includeSecrets", T.backup.includeSignIns, T.backup.includeSignInsHelp, include), { include = it }, androidx.compose.foundation.shape.RoundedCornerShape(12.dp), Modifier.layoutProbe("settings.backup.now.secrets"))
            if (include) { SecretField(T.backup.passphrase, passphrase, keyboard, "settings.backup.now.passphrase"); SecretField(T.backup.confirmPassphrase, confirm, keyboard, "settings.backup.now.passphraseConfirm") }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        PlezyButton(T.backup.backUpNow, { store.backUpNow(id, include, passphrase.text.toString(), confirm.text.toString()) }, style = ButtonStyle.PRIMARY, busy = busy, enabled = id.isNotBlank() && !busy, modifier = Modifier.layoutProbe("settings.backup.now.confirm"), grows = false)
    }
}

@Composable
private fun RestoreSource(store: BackupStore, destinations: List<DestinationUi>, busy: Boolean, error: String?) = SettingsList {
    settingsGroup("backup.restore.sources", T.backup.chooseRestoreSource, destinations.map { destination -> SettingsItem("backup.restore.${destination.id}") { shape -> SettingsLinkRow(destination.label, destination.subtitle, null, { store.pickRestoreSource(destination.id) }, shape, Modifier.layoutProbe("settings.backup.restore.${destination.id}")) } })
    error?.let { item("backup.restore.error") { Text(it, color = MaterialTheme.colorScheme.error) } }
}

@Composable
private fun SnapshotList(store: BackupStore, view: BackupView.Snapshots, busy: Boolean, error: String?) = SettingsList {
    settingsGroup("backup.snapshots", view.destinationLabel, view.snapshots.map { snapshot -> SettingsItem("backup.snapshot.${snapshot.id}") { shape -> SettingsLinkRow("${backupTimeText(snapshot.createdAt)} · ${snapshot.deviceName}", null, null, { store.pickSnapshot(snapshot.id) }, shape, Modifier.layoutProbe("settings.backup.snapshot.${snapshot.id}")) } })
    error?.let { item("backup.snapshots.error") { Text(it, color = MaterialTheme.colorScheme.error) } }
}

@Composable
private fun RestorePreview(store: BackupStore, view: BackupView.RestorePreview, busy: Boolean, error: String?) {
    var include by remember { mutableStateOf(false) }; val keyboard = rememberKeyboardOnSelect(); val passphrase = remember { TextFieldState() }
    SettingsList {
        settingsGroup("backup.preview", T.backup.whatWillChange, view.rows.map { row -> SettingsItem("backup.preview.${row.key}") { shape -> SettingsLinkRow(row.label, "${row.from} → ${row.to}", null, {}, shape, Modifier.layoutProbe("settings.backup.preview.${row.key}")) } })
        if (view.skippedDeviceClassKeys > 0) item("backup.preview.skipped") { SettingsNote(T.backup.skippedDeviceKeys, Modifier.layoutProbe("settings.backup.preview.skipped")) }
        if (view.hasSecrets && !view.git) settingsGroup("backup.preview.secrets", T.backup.includesSignIns, listOf(
            SettingsItem("backup.preview.unlock") { shape -> SettingsLinkRow(T.backup.unlock, null, null, { store.unlockSecrets(passphrase.text.toString()) }, shape, Modifier.layoutProbe("settings.backup.preview.unlock")) },
            SettingsItem("backup.preview.include") { shape -> SettingToggleItem(SettingToggleRow("restoreSecrets", T.backup.alsoRestoreSignIns, null, include), { include = it }, shape, Modifier.layoutProbe("settings.backup.preview.include")) },
        ))
        if (view.hasSecrets && !view.git && view.secretsSummary == null) item("backup.preview.passphrase") { SecretField(T.backup.passphrase, passphrase, keyboard, "settings.backup.preview.passphrase") }
        view.secretsSummary?.let { summary -> item("backup.preview.names") { Text("${T.backup.signInsInBackup}: ${(summary.servers + summary.profiles + summary.services).joinToString()}", modifier = Modifier.layoutProbe("settings.backup.preview.names")) } }
        item("backup.preview.apply") { PlezyButton(T.backup.apply, { store.applyRestore(include, passphrase.text.toString()) }, style = ButtonStyle.PRIMARY, busy = busy, enabled = !busy, modifier = Modifier.layoutProbe("settings.backup.preview.apply"), grows = false) }
        error?.let { item("backup.preview.error") { Text(it, color = MaterialTheme.colorScheme.error) } }
    }
}

@Composable
private fun DoneView(store: BackupStore, message: String) = Column(Modifier.fillMaxWidth().padding(LocalPlezyDimens.current.screenPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(message, style = MaterialTheme.typography.titleMedium)
    PlezyButton(T.backup.done, store::showMain, style = ButtonStyle.PRIMARY, modifier = Modifier.layoutProbe("settings.backup.done"), grows = false)
}

@Composable
private fun FormField(label: String, help: String, state: TextFieldState, keyboard: com.edde746.plezy.ui.focus.KeyboardOnSelect, probe: String) {
    OutlinedTextField(state, readOnly = keyboard.readOnly, label = { Text(label) }, lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth().then(keyboard.modifier).remoteLeavesField(state).layoutProbe(probe))
    Text(help, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun SecretField(label: String, state: TextFieldState, keyboard: com.edde746.plezy.ui.focus.KeyboardOnSelect, probe: String) = SecretField(label, null, state, keyboard, probe)

@Composable
private fun SecretField(label: String, help: String?, state: TextFieldState, keyboard: com.edde746.plezy.ui.focus.KeyboardOnSelect, probe: String) {
    PasswordField(state, label, readOnly = keyboard.readOnly, modifier = Modifier.fillMaxWidth().then(keyboard.modifier).remoteLeavesField(state).layoutProbe(probe))
    help?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

private class SetupFields(values: Map<String, String>) {
    val host = TextFieldState(values["host"].orEmpty()); val share = TextFieldState(values["share"].orEmpty()); val username = TextFieldState(values["username"].orEmpty())
    val domain = TextFieldState(values["domain"].orEmpty()); val folder = TextFieldState(values["folder"].orEmpty()); val label = TextFieldState(values["label"].orEmpty())
    val url = TextFieldState(values["url"].orEmpty()); val port = TextFieldState(values["port"].orEmpty()); val provider = TextFieldState(values["provider"].orEmpty())
    val baseUrl = TextFieldState(values["baseUrl"].orEmpty()); val owner = TextFieldState(values["owner"].orEmpty()); val repo = TextFieldState(values["repo"].orEmpty())
    val branch = TextFieldState(values["branch"].orEmpty()); val prefix = TextFieldState(values["prefix"].orEmpty()); val secret = TextFieldState()
    fun set(values: Map<String, String>) { listOf("host" to host, "share" to share, "username" to username, "domain" to domain, "folder" to folder, "label" to label, "url" to url, "port" to port, "provider" to provider, "baseUrl" to baseUrl, "owner" to owner, "repo" to repo, "branch" to branch, "prefix" to prefix).forEach { (key, field) -> if (field.text.toString() != values[key].orEmpty()) field.setTextAndPlaceCursorAtEnd(values[key].orEmpty()) } }
    fun values(): Map<String, String> = mapOf("host" to host, "share" to share, "username" to username, "domain" to domain, "folder" to folder, "label" to label, "url" to url, "port" to port, "provider" to provider, "baseUrl" to baseUrl, "owner" to owner, "repo" to repo, "branch" to branch, "prefix" to prefix).mapValues { it.value.text.toString() }
}
