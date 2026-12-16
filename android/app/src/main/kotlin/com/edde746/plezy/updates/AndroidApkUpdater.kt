package com.edde746.plezy.updates

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.edde746.plezy.BuildConfig
import com.edde746.plezy.net.PlezyHttpClient
import com.edde746.plezy.ui.updates.InstallerUpdate
import com.edde746.plezy.ui.updates.InstallerUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.time.Clock

/** The sideloaded APK updater. Store builds never construct this class. */
internal class AndroidApkUpdater(private val context: Context) : InstallerUpdater, UpdateInstallerControl {
    @Volatile
    private var found: ApkUpdate? = null

    @Volatile
    private var lastStatus: UpdateStatus? = null

    override fun cachedStatus(): UpdateStatus? = lastStatus

    override suspend fun check(): InstallerUpdate? = checkRelease().second

    override suspend fun updateStatus(): UpdateStatus = checkRelease().first

    override suspend fun installUpdate(): UpdateStatus {
        val update = found ?: checkRelease().second
        if (update != null) install(update) {}
        return lastStatus ?: UpdateStatus(BuildConfig.VERSION_NAME, update?.version, update != null)
    }

    private suspend fun checkRelease(): Pair<UpdateStatus, ApkUpdate?> = withContext(Dispatchers.IO) {
        val (statusCode, body) = getResponse(LATEST_RELEASE_URL)
        val parsed = parseLatestApkRelease(statusCode, body, BuildConfig.VERSION_NAME, Build.SUPPORTED_ABIS.toList())
        val asset = parsed.asset
        val latest = parsed.latestVersion
        val update = if (parsed.available && asset != null && latest != null) {
            val sha256 = parsed.checksumsUrl?.let { url ->
                checksums(url)[asset.name] ?: error("SHA256SUMS has no checksum for ${asset.name}")
            }
            ApkUpdate(latest, parsed.notesUrl, asset, sha256)
        } else {
            null
        }
        found = update
        val status = UpdateStatus(
            currentVersion = BuildConfig.VERSION_NAME,
            latestVersion = parsed.latestVersion,
            available = update != null,
            checkedAt = Clock.System.now().toString(),
        )
        lastStatus = status
        status to update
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
                val digest = MessageDigest.getInstance("SHA-256")
                file.inputStream().use { input -> val buf = ByteArray(1 shl 16); while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) } }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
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
        // Fork: drop sessions an earlier attempt left sealed, so they don't pile up in /data/app.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val session = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        try {
            installer.openSession(session).use { open -> file.inputStream().use { input -> open.openWrite("update.apk", 0, file.length()).use { output -> input.copyTo(output); open.fsync(output) } }
                val callback = Intent(context, UpdateInstallReceiver::class.java).putExtra(UpdateInstallReceiver.EXTRA_APK, file.absolutePath)
                // Fork: must be mutable. PackageInstaller adds EXTRA_STATUS and the confirm-install intent to this
                // PendingIntent; an immutable one reaches UpdateInstallReceiver without them, so the receiver read
                // "failure", deleted the APK and the session sat sealed forever waiting for a prompt nobody showed.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                open.commit(PendingIntent.getBroadcast(context, session, callback, flags).intentSender)
            }
        } catch (e: Exception) { installer.abandonSession(session); throw e }
    }

    private fun getResponse(url: String): Pair<Int, String?> = connection(url).let { connection ->
        try {
            val code = connection.responseCode
            val body = if (code in 200..299) connection.inputStream.bufferedReader().use { it.readText() } else null
            code to body
        } finally {
            connection.disconnect()
        }
    }

    private fun getText(url: String): String = connection(url).let { connection -> try {
        if (connection.responseCode !in 200..299) error("Update check answered HTTP ${connection.responseCode}")
        connection.inputStream.bufferedReader().use { it.readText() }
    } finally { connection.disconnect() } }

    private fun connection(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = TIMEOUT_MS
        readTimeout = TIMEOUT_MS
        setRequestProperty("Accept", "application/vnd.github+json")
        setRequestProperty("User-Agent", PlezyHttpClient.userAgent(BuildConfig.VERSION_NAME))
    }

    private data class ApkUpdate(override val version: String, override val notesUrl: String?, val asset: ReleaseAsset, val sha256: String?) : InstallerUpdate

    private companion object {
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/mcglothi/couchgoblin/releases/latest"
        const val TIMEOUT_MS = 30_000
    }
}
