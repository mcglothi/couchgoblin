package com.edde746.plezy.updates

import com.edde746.plezy.app.BuildFlavor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** How this install of the app is updated from inside the app. */
enum class Updater {
    /** Not from inside the app: a store build, or a Microsoft Store (MSIX) install, whose package the Store owns. */
    NONE,

    /**
     * The platform's own updater downloads and installs the update: Sparkle in the Mac's DMG install, the installer
     * updater in a Windows copy installed by Plezy's installer.
     */
    NATIVE,

    /** The check of the latest GitHub release ([AppUpdates]), whose dialog opens the release's page. */
    GITHUB,
}

/** Where the running app is installed, as far as its updater depends on it. */
sealed interface Installation {
    /**
     * Windows: the executable's path, whether Plezy's installer's uninstaller (`unins000.exe`) is beside it, and
     * whether the installer's `.winget` marker is (an install made by WinGet, which updates it).
     */
    data class Windows(val executablePath: String, val hasUninstaller: Boolean, val hasWingetMarker: Boolean) : Installation

    /** macOS: the app bundle's path. */
    data class Mac(val bundlePath: String) : Installation

    /** Linux, Android, iOS: the GitHub check is the only updater there. */
    data object Other : Installation

    /** An Android APK installed outside a store: PackageInstaller replaces it in place. */
    data object Android : Installation
}

/**
 * The updater of [installation] in a [flavor] build. Only the GitHub release's builds ([BuildFlavor.SIDELOADED]) update
 * themselves, and never inside an MSIX package (its executable is under `\WindowsApps\`). Of those, the Mac uses Sparkle
 * unless Homebrew installed it (the bundle under `/Caskroom/` or `/homebrew/`), and Windows its installer updater in a
 * copy Plezy's installer installed (the uninstaller beside the executable) unless WinGet did; everything else (Linux, a
 * portable Windows copy, a Homebrew or WinGet install, Android's APKs, the IPA) checks the GitHub release.
 */
fun updaterFor(flavor: BuildFlavor, installation: Installation): Updater {
    if (flavor != BuildFlavor.SIDELOADED) return Updater.NONE
    return when (installation) {
        is Installation.Windows -> when {
            "\\windowsapps\\" in installation.executablePath.lowercase() -> Updater.NONE
            installation.hasUninstaller && !installation.hasWingetMarker -> Updater.NATIVE
            else -> Updater.GITHUB
        }
        is Installation.Mac ->
            if ("/Caskroom/" in installation.bundlePath || "/homebrew/" in installation.bundlePath) Updater.GITHUB else Updater.NATIVE
        Installation.Android -> Updater.NATIVE
        Installation.Other -> Updater.GITHUB
    }
}

/** A release attachment needed to install an Android APK. */
data class ReleaseAsset(val name: String, val url: String, val size: Long)

/**
 * Chooses the APK for the first ABI Android says it supports; a universal APK is the safe fallback. Release names
 * use the ABI verbatim (`arm64-v8a`, `armeabi-v7a`, `x86_64`) and include `universal` for the fallback.
 */
fun selectApkAsset(assets: List<ReleaseAsset>, supportedAbis: List<String>): ReleaseAsset? {
    val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
    for (abi in supportedAbis) {
        apks.firstOrNull { "-${abi.lowercase()}" in it.name.lowercase() || "_${abi.lowercase()}" in it.name.lowercase() }?.let { return it }
    }
    return apks.firstOrNull { "universal" in it.name.lowercase() }
}

/** Result of parsing GitHub's `releases/latest` response for an Android APK install. */
data class ApkReleaseCheck(
    val latestVersion: String?,
    val notesUrl: String? = null,
    val asset: ReleaseAsset? = null,
    val checksumsUrl: String? = null,
    val available: Boolean = false,
)

/**
 * Interprets the HTTP response from GitHub's `releases/latest` endpoint for an APK install.
 * HTTP 404 means the repository has no published releases yet (not an error).
 * Any other non-2xx status throws [IllegalStateException].
 */
fun parseLatestApkRelease(
    statusCode: Int,
    body: String?,
    currentVersion: String,
    supportedAbis: List<String>,
): ApkReleaseCheck {
    if (statusCode == 404) return ApkReleaseCheck(latestVersion = null, available = false)
    if (statusCode !in 200..299) error("Update check answered HTTP $statusCode")
    val json = Json.parseToJsonElement(body.orEmpty()).jsonObject
    val version = json["tag_name"]?.jsonPrimitive?.content?.removePrefix("v")?.takeIf { it.isNotBlank() }
        ?: return ApkReleaseCheck(latestVersion = null, available = false)
    val notesUrl = json["html_url"]?.jsonPrimitive?.content
    if (!isNewerVersion(version, currentVersion)) {
        return ApkReleaseCheck(latestVersion = version, notesUrl = notesUrl, available = false)
    }
    val assets = json["assets"]?.jsonArray.orEmpty().mapNotNull { asset ->
        val item = asset.jsonObject
        val name = item["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
        val url = item["browser_download_url"]?.jsonPrimitive?.content ?: return@mapNotNull null
        val size = item["size"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
        ReleaseAsset(name, url, size)
    }
    val apk = selectApkAsset(assets, supportedAbis)
    val sumsAsset = assets.firstOrNull { it.name.equals("SHA256SUMS", ignoreCase = true) }
    return ApkReleaseCheck(
        latestVersion = version,
        notesUrl = notesUrl,
        asset = apk,
        checksumsUrl = sumsAsset?.url,
        available = apk != null,
    )
}
