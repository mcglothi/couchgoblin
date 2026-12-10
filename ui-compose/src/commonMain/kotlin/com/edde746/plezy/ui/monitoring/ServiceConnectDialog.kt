package com.edde746.plezy.ui.monitoring

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.edde746.plezy.arr.normalizeArrUrl
import com.edde746.plezy.monitoring.MonitorService
import com.edde746.plezy.monitoring.ServiceConnection
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.*
import com.edde746.plezy.ui.focus.rememberKeyboardOnSelect
import com.edde746.plezy.ui.probe.layoutProbe

/** Fork: TV entry follows Arr's URL-first flow; saved credentials are never loaded into the editor. */
@Composable
internal fun ServiceConnectDialog(service: MonitorService, onSave: (String, String, String, String) -> Unit, onDismiss: () -> Unit) {
    val url = remember(service) { TextFieldState() }
    val username = remember(service) { TextFieldState() }
    val secret = remember(service) { TextFieldState() }
    var step by remember(service) { mutableStateOf(0) }
    var error by remember(service) { mutableStateOf<String?>(null) }
    val transmission = service == MonitorService.TRANSMISSION
    when (step) {
        0 -> TextFieldDialog(service.title, url, {
            if (runCatching { normalizeArrUrl(it) }.isSuccess) { error = null; step = if (transmission) 1 else 2 }
            else error = T.monitoring.invalidConnection
        }, onDismiss, "monitor.url", label = T.arr.url, message = T.arr.connectionHelp, error = error)
        1 -> TextFieldDialog(service.title, username, { step = 2; error = null }, onDismiss,
            "monitor.username", label = T.monitoring.username, message = T.monitoring.credentialsHelp)
        else -> {
            val focus = remember { FocusRequester() }
            val keyboard = rememberKeyboardOnSelect()
            ModalOverlay(service.title, { step = if (transmission) 1 else 0 }, initialFocus = focus) {
                Text(if (transmission) T.monitoring.credentialsHelp else T.monitoring.keyHelp)
                PasswordField(state = secret, label = if (transmission) T.monitoring.password else T.arr.apiKey,
                    error = error, readOnly = keyboard.readOnly,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).then(keyboard.modifier).layoutProbe("monitor.secret"))
                OverlayActions {
                    PlezyButton(T.common.cancel, onDismiss, style = ButtonStyle.TEXT)
                    PlezyButton(T.common.save, {
                        val key = if (transmission) "" else secret.text.toString()
                        val user = if (transmission) username.text.toString() else ""
                        val password = if (transmission) secret.text.toString() else ""
                        if (runCatching { ServiceConnection(url.text.toString(), key, user, password).validate(service) }.isSuccess)
                            onSave(url.text.toString(), key, user, password)
                        else error = T.monitoring.invalidConnection
                    }, Modifier.layoutProbe("monitor.save"))
                }
            }
        }
    }
}
