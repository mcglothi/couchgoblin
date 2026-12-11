package com.edde746.plezy.app

/** The paired remote can inspect or start only the sideloaded APK installer. */
internal class UpdatesControl(private val control: AppControl) {
    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("GET", "/updates", "Current and latest sideloaded app version") { status() },
        ControlRoute("POST", "/updates/install", "Downloads and installs the available sideloaded APK", gate = ControlGate.Settings(null)) { install() },
    )

    private suspend fun status() = control.app.controlPlatform.updateInstaller?.updateStatus()?.let {
        ok(obj("currentVersion" to it.currentVersion, "latestVersion" to it.latestVersion, "available" to it.available))
    } ?: ok(obj("currentVersion" to control.app.graph.appVersion, "latestVersion" to null, "available" to false))

    private suspend fun install() = control.app.controlPlatform.updateInstaller?.installUpdate()?.let {
        ok(obj("currentVersion" to it.currentVersion, "latestVersion" to it.latestVersion, "available" to it.available))
    } ?: com.edde746.plezy.control.ControlResponse.error(409, "This build is updated by its store")
}
