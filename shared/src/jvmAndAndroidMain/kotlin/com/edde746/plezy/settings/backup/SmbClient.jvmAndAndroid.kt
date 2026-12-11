package com.edde746.plezy.settings.backup

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig as SmbjConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

actual val smbSupported: Boolean = true

/** SMBJ is blocking, so every connection and stream stays on the I/O dispatcher and is closed before returning. */
internal actual fun platformSmbClient(host: String, share: String, folder: String, domain: String, username: String, password: String): SmbClient? =
    SmbjClient(host, share, folder.trim('/'), domain, username, password)

private class SmbjClient(
    private val host: String,
    private val shareName: String,
    private val folder: String,
    private val domain: String,
    private val username: String,
    private val password: String,
) : SmbClient {
    override suspend fun check() = connected { share -> ensureFolder(share) }

    override suspend fun list(): List<Pair<String, Long>> = connected { share ->
        ensureFolder(share)
        share.list(folder).filter { it.fileName !in setOf(".", "..") }.map { it.fileName to it.endOfFile }
    }

    override suspend fun read(name: String): ByteArray = connected { share ->
        share.openFile(nameAtFolder(name), setOf(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null).use { file ->
            file.inputStream.use { it.readBytes() }
        }
    }

    override suspend fun write(name: String, bytes: ByteArray) = connected { share ->
        ensureFolder(share)
        share.openFile(nameAtFolder(name), setOf(AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OVERWRITE_IF, null).use { file ->
            file.outputStream.use { it.write(bytes) }
        }
    }

    override suspend fun delete(name: String) = connected { share ->
        try { share.rm(nameAtFolder(name)) } catch (e: com.hierynomus.mssmb2.SMBApiException) {
            if (!e.status.toString().contains("OBJECT_NAME_NOT_FOUND")) throw e
        }
    }

    private suspend fun <T> connected(block: (DiskShare) -> T): T = withContext(Dispatchers.IO) {
        try {
            SMBClient(SmbjConfig.builder().withSoTimeout(15, java.util.concurrent.TimeUnit.SECONDS).withTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()).use { client ->
                client.connect(host).use { connection ->
                    connection.authenticate(AuthenticationContext(username, password.toCharArray(), domain)).use { session ->
                        (session.connectShare(shareName) as? DiskShare ?: throw BackupError.NotFound("SMB share")).use(block)
                    }
                }
            }
        } catch (e: BackupError) { throw e }
        catch (e: com.hierynomus.mssmb2.SMBApiException) { throw map(e) }
        catch (e: IOException) { throw BackupError.Network(e) }
    }

    private fun ensureFolder(share: DiskShare) {
        var path = ""
        for (part in folder.split('/').filter(String::isNotBlank)) {
            path = if (path.isEmpty()) part else "$path/$part"
            if (!share.folderExists(path)) share.mkdir(path)
        }
    }

    private fun nameAtFolder(name: String) = if (folder.isEmpty()) name else "$folder/$name"

    private fun map(error: com.hierynomus.mssmb2.SMBApiException): BackupError = when {
        error.status.toString().contains("LOGON_FAILURE") -> BackupError.Auth()
        error.status.toString().contains("ACCESS_DENIED") -> BackupError.NotWritable()
        error.status.toString().contains("BAD_NETWORK_NAME") || error.status.toString().contains("OBJECT_NAME_NOT_FOUND") ||
            error.status.toString().contains("OBJECT_PATH_NOT_FOUND") -> BackupError.NotFound()
        else -> BackupError.Network(error)
    }
}
