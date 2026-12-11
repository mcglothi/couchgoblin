package com.edde746.plezy.updates

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.edde746.plezy.BuildConfig
import com.edde746.plezy.ui.updates.InstallerUpdate
import com.edde746.plezy.ui.updates.InstallerUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** The sideloaded APK updater. Store builds never construct this class. */
internal class AndroidApkUpdater(private val context: Context) : InstallerUpdater, UpdateInstallerControl {
    private var found: ApkUpdate? = null

    override suspend fun check(): InstallerUpdate? = withContext(Dispatchers.IO) {
        val release = getText(LATEST_RELEASE_URL)
        val json = Json.parseToJsonElement(release).jsonObject
        val version = json["tag_name"]?.jsonPrimitive?.content?.removePrefix("v") ?: return@withContext null
        if (!isNewerVersion(version, BuildConfig.VERSION_NAME)) return@withContext null
        val assets = json["assets"]?.jsonArray.orEmpty().mapNotNull { asset ->
            val item = asset.jsonObject
            val name = item["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val url = item["browser_download_url"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val size = item["size"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            ReleaseAsset(name, url, size)
        }
        val apk = selectApkAsset(assets, Build.SUPPORTED_ABIS.toList()) ?: return@withContext null
        val sumsAsset = assets.firstOrNull { it.name.equals("SHA256SUMS", ignoreCase = true) }
        val sha256 = sumsAsset?.let { checksums(it.url)[apk.name] ?: error("SHA256SUMS has no checksum for ${apk.name}") }
        ApkUpdate(version, json["html_url"]?.jsonPrimitive?.content, apk, sha256).also { found = it }
    }

    override suspend fun updateStatus(): UpdateStatus {
        val update = check() as? ApkUpdate
        return UpdateStatus(BuildConfig.VERSION_NAME, update?.version, update != null)
    }

    override suspend fun installUpdate(): UpdateStatus {
        val update = (found ?: check() as? ApkUpdate)
        if (update != null) install(update) {}
        return UpdateStatus(BuildConfig.VERSION_NAME, update?.version, update != null)
    }

    override suspend fun install(update: InstallerUpdate, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val apkUpdate = update as? ApkUpdate ?: error("Android received another platform's update")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            error("Allow CouchGoblin to install unknown apps, then try again")
        }
        val file = File(context.cacheDir, "update-${apkUpdate.version}.apk")
        try {
            download(apkUpdate.asset, file, progress)
            if (file.length() != apkUpdate.asset.size) error("Downloaded APK size did not match the release")
            apkUpdate.sha256?.let { expected ->
                val actual = file.inputStream().use { input -> MessageDigest.getInstance("SHA-256").digest(input.readBytes()).joinToString("") { "%02x".format(it) } }
                if (!actual.equals(expected, ignoreCase = true)) error("Downloaded APK checksum did not match SHA256SUMS")
            }
            install(file)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    private fun checksums(url: String): Map<String, String> = getText(url).lineSequence().mapNotNull { line ->
        val parts = line.trim().split(Regex("\\s+"), limit = 2)
        if (parts.size == 2 && parts[0].matches(Regex("[0-9a-fA-F]{64}"))) parts[1].removePrefix("*") to parts[0] else null
    }.toMap()

    private fun download(asset: ReleaseAsset, file: File, progress: (Float) -> Unit) {
        connection(asset.url).let { connection -> try {
            if (connection.responseCode !in 200..299) error("APK download answered HTTP ${connection.responseCode}")
            var copied = 0L
            connection.inputStream.use { input -> file.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    copied += count
                    progress((copied.toFloat() / asset.size).coerceIn(0f, 1f))
                }
            } }
        } finally { connection.disconnect() } }
    }

    private fun install(file: File) {
        val installer = context.packageManager.packageInstaller
        val session = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        try {
            installer.openSession(session).use { open -> file.inputStream().use { input -> open.openWrite("update.apk", 0, file.length()).use { output -> input.copyTo(output); open.fsync(output) } }
                val callback = Intent(context, UpdateInstallReceiver::class.java).putExtra(UpdateInstallReceiver.EXTRA_APK, file.absolutePath)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                open.commit(PendingIntent.getBroadcast(context, session, callback, flags).intentSender)
            }
        } catch (e: Exception) { installer.abandonSession(session); throw e }
    }

    private fun getText(url: String): String = connection(url).let { connection -> try {
        if (connection.responseCode !in 200..299) error("Update check answered HTTP ${connection.responseCode}")
        connection.inputStream.bufferedReader().use { it.readText() }
    } finally { connection.disconnect() } }

    private fun connection(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = TIMEOUT_MS; readTimeout = TIMEOUT_MS; setRequestProperty("Accept", "application/vnd.github+json")
    }

    private data class ApkUpdate(override val version: String, override val notesUrl: String?, val asset: ReleaseAsset, val sha256: String?) : InstallerUpdate

    private companion object {
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/mcglothi/couchgoblin/releases/latest"
        const val TIMEOUT_MS = 30_000
    }
}
