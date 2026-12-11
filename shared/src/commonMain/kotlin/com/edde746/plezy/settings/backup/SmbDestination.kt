package com.edde746.plezy.settings.backup

import kotlinx.coroutines.CancellationException

/** Fork: the tiny SMB surface common code needs; platform code owns SMBJ and its blocking resources. */
interface SmbClient {
    suspend fun list(): List<Pair<String, Long>>
    suspend fun read(name: String): ByteArray
    suspend fun write(name: String, bytes: ByteArray)
    suspend fun delete(name: String)
    suspend fun check()
}

/** Returns null where SMB is not supported. The password is never retained outside the platform client. */
internal expect fun platformSmbClient(host: String, share: String, folder: String, domain: String, username: String, password: String): SmbClient?

/** Whether SMB destinations can run on this platform. */
expect val smbSupported: Boolean

/** Fork: an SMB2/3 backup folder. */
class SmbDestination(private val config: SmbConfig, private val client: SmbClient? = platformSmbClient(
    config.host, config.share, config.folder, config.domain, config.username, config.password,
)) : BackupDestination {
    override val kind = DestinationKind.SMB
    private fun client() = client ?: throw BackupError.Unsupported()

    override suspend fun check() = map { client().check() }
    override suspend fun list(): List<SnapshotInfo> = map { client().list().mapNotNull { SnapshotNames.parse(it.first, it.second) }.sortedByDescending { it.createdAt } }
    override suspend fun read(id: String): ByteArray = map { client().read(SnapshotNames.requireValid(id)) }
    override suspend fun write(info: SnapshotInfo, bytes: ByteArray): SnapshotInfo = map {
        client().write(SnapshotNames.requireValid(info.id), bytes); info.copy(sizeBytes = bytes.size.toLong())
    }
    override suspend fun delete(id: String) = map { client().delete(SnapshotNames.requireValid(id)) }

    private suspend fun <T> map(block: suspend () -> T): T = try { block() } catch (e: BackupError) { throw e }
    catch (e: CancellationException) { throw e }
    catch (_: Throwable) { throw BackupError.Network() }
}

/** Connection values for an SMB destination. */
data class SmbConfig(val host: String, val share: String, val folder: String = "CouchGoblin", val domain: String = "", val username: String, val password: String)
