package com.edde746.plezy.ui.settings

import com.edde746.plezy.ui.components.PasswordField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.ButtonStyle
import com.edde746.plezy.ui.components.ConfirmDialog
import com.edde746.plezy.ui.components.PlezyButton
import com.edde746.plezy.ui.focus.remoteLeavesField
import com.edde746.plezy.ui.focus.rememberKeyboardOnSelect
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.LocalPlezyDimens

/** Fork: settings backup through a private GitHub or Forgejo repository, including a reviewable pull. */
@Composable
internal fun SettingsSyncPage(app: AppSession) {
    val store = app.settingsSyncStore
    val state by store.state.collectAsState()
    val keyboard = rememberKeyboardOnSelect()
    val provider = remember { TextFieldState() }
    val baseUrl = remember { TextFieldState() }
    val owner = remember { TextFieldState() }
    val repo = remember { TextFieldState() }
    val branch = remember { TextFieldState() }
    val prefix = remember { TextFieldState() }
    val token = remember { TextFieldState() }
    var confirmOff by remember { mutableStateOf(false) }
    LaunchedEffect(state.enabled, state.owner, state.repo) {
        provider.setTextAndPlaceCursorAtEnd(state.provider)
        baseUrl.setTextAndPlaceCursorAtEnd(state.baseUrl)
        owner.setTextAndPlaceCursorAtEnd(state.owner)
        repo.setTextAndPlaceCursorAtEnd(state.repo)
        branch.setTextAndPlaceCursorAtEnd(state.branch)
        prefix.setTextAndPlaceCursorAtEnd(state.pathPrefix)
    }
    val save = {
        store.save(provider.text.toString(), baseUrl.text.toString(), owner.text.toString(), repo.text.toString(), branch.text.toString(), prefix.text.toString(), token.text.toString().takeIf { it.isNotBlank() })
    }
    SettingsPageFrame(T.settingsSync.title, app, hub = false, toasts = remember { SettingsToasts() }) {
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = LocalPlezyDimens.current.screenPadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(T.settingsSync.description, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlezyButton(T.settingsSync.github, { provider.setTextAndPlaceCursorAtEnd("github") }, style = if (provider.text.toString() == "github") ButtonStyle.PRIMARY else ButtonStyle.SECONDARY, grows = false)
                PlezyButton(T.settingsSync.forgejo, { provider.setTextAndPlaceCursorAtEnd("forgejo") }, style = if (provider.text.toString() == "forgejo") ButtonStyle.PRIMARY else ButtonStyle.SECONDARY, grows = false)
            }
            if (provider.text.toString() == "forgejo") SyncField(T.settingsSync.forgejoUrl, baseUrl, keyboard, "settings.sync.baseUrl")
            SyncField(T.settingsSync.owner, owner, keyboard, "settings.sync.owner")
            SyncField(T.settingsSync.repository, repo, keyboard, "settings.sync.repo")
            SyncField(T.settingsSync.branch, branch, keyboard, "settings.sync.branch")
            SyncField(T.settingsSync.pathPrefix, prefix, keyboard, "settings.sync.prefix")
            PasswordField(
                state = token, label = T.settingsSync.token, readOnly = keyboard.readOnly,
                modifier = Modifier.fillMaxWidth().then(keyboard.modifier).remoteLeavesField(token).layoutProbe("settings.sync.token"),
            )
            Text(if (state.hasToken) T.settingsSync.tokenSaved else T.settingsSync.tokenHelp, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlezyButton(T.settingsSync.save, save, style = ButtonStyle.PRIMARY, busy = state.busy, enabled = !state.busy, modifier = Modifier.layoutProbe("settings.sync.save"))
                PlezyButton(T.settingsSync.test, store::testConnection, busy = state.busy, enabled = !state.busy, modifier = Modifier.layoutProbe("settings.sync.test"))
            }
            if (state.enabled) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlezyButton(T.settingsSync.push, store::push, busy = state.busy, enabled = !state.busy, modifier = Modifier.layoutProbe("settings.sync.push"))
                PlezyButton(T.settingsSync.pull, store::preparePull, busy = state.busy, enabled = !state.busy, modifier = Modifier.layoutProbe("settings.sync.pull"))
            }
            state.preview?.let { preview ->
                Text(T.settingsSync.preview, style = MaterialTheme.typography.titleMedium)
                preview.rows.forEach { row ->
                    Column(Modifier.fillMaxWidth().layoutProbe("settings.sync.preview.${row.key}")) {
                        Text(row.label, style = MaterialTheme.typography.titleSmall)
                        val blocked = row.blockedReason
                        when {
                            blocked != null -> Text(T.settingsSync.blocked(blocked))
                            row.conflict -> Text(T.settingsSync.conflictWinner(row.winner.orEmpty()))
                            row.outgoing -> Text(T.settingsSync.keptHere("${row.from} → ${row.to}"))
                            else -> Text("${row.from} → ${row.to}")
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlezyButton(T.settingsSync.apply, store::applyPull, style = ButtonStyle.PRIMARY, busy = state.busy, enabled = !state.busy, modifier = Modifier.layoutProbe("settings.sync.apply"))
                    PlezyButton(T.settingsSync.cancel, store::cancelPull, enabled = !state.busy, modifier = Modifier.layoutProbe("settings.sync.cancel"))
                }
            }
            state.lastResult?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (state.enabled) PlezyButton(T.settingsSync.turnOff, { confirmOff = true }, style = ButtonStyle.DESTRUCTIVE, modifier = Modifier.layoutProbe("settings.sync.disable"))
        }
    }
    if (confirmOff) {
        ConfirmDialog(
            T.settingsSync.turnOffTitle,
            T.settingsSync.turnOffMessage,
            T.settingsSync.turnOff,
            {
                store.disable()
                confirmOff = false
            },
            { confirmOff = false },
            "settings.sync.disable",
        )
    }
}

@Composable
private fun SyncField(label: String, state: TextFieldState, keyboard: com.edde746.plezy.ui.focus.KeyboardOnSelect, probe: String) {
    OutlinedTextField(
        state = state, readOnly = keyboard.readOnly, label = { Text(label) }, lineLimits = TextFieldLineLimits.SingleLine,
        modifier = Modifier.fillMaxWidth().then(keyboard.modifier).remoteLeavesField(state).layoutProbe(probe),
    )
}
