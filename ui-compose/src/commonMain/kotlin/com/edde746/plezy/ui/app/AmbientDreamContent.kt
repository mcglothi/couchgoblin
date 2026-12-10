package com.edde746.plezy.ui.app

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.edde746.plezy.app.RootScreen
import com.edde746.plezy.app.RootSession
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.ui.ambient.AmbientScreensaver
import com.edde746.plezy.ui.ambient.AmbientView

/** Fork: the Android Dream uses the shared renderer and image budget, without navigation or a second app session. */
@Composable
fun AmbientDreamContent(root: RootSession, platform: PlezyPlatform) {
    val screen by root.screen.collectAsState()
    val startup by root.startupAppearance.collectAsState()
    val app = (screen as? RootScreen.Main)?.app
    val appearance = app?.appearance?.collectAsState()?.value ?: startup
    PlezyFrame(root.graph, platform, appearance, Modifier) {
        if (app == null) {
            AmbientView(emptyList())
        } else {
            val stack by app.navigator.backStack.collectAsState()
            val pin by app.onboarding.pin.request.collectAsState()
            // A screensaver must never reveal the previous profile's titles through an account/PIN gate.
            val locked = stack.firstOrNull() == Route.SignIn || stack.any { it is Route.ProfilePicker } || pin != null
            if (locked) AmbientView(emptyList()) else key(app.profileSession.collectAsState().value) { AmbientScreensaver(app) }
        }
    }
}
