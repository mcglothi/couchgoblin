package com.edde746.plezy.settings.backup

import com.edde746.plezy.net.readBody
import com.edde746.plezy.control.ControlServer
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Instant

/** Configuration for another CouchGoblin's read-only backup endpoint. */
data class LanConfig(val host: String, val port: Int = ControlServer.PORT, val token: String)

/** Fork: another CouchGoblin's `/backup` endpoint, a restore-only source. */
class LanDestination(private val http: HttpClient, private val config: LanConfig) : BackupDestination {
    override val kind = DestinationKind.LAN
    override val writable = false
    private var cached: Pair<String, ByteArray>? = null

    override suspend fun check() { fetchInfo() }

    override suspend fun list(): List<SnapshotInfo> = listOf(fetchInfo())

    override suspend fun read(id: String): ByteArray {
        val fetched = cached ?: fetchInfo().let { cached ?: error("backup cache missing") }
        if (id != fetched.first) throw BackupError.NotFound()
        return fetched.second.copyOf()
    }

    override suspend fun write(info: SnapshotInfo, bytes: ByteArray): SnapshotInfo = throw BackupError.NotWritable()

    override suspend fun delete(id: String): Unit = throw BackupError.NotWritable()

    private suspend fun fetchInfo(): SnapshotInfo {
        val body = try {
            http.prepareGet("http://${config.host}:${config.port}/backup") {
                header(HttpHeaders.Authorization, "Bearer ${config.token}")
            }.execute { response ->
                when (response.status.value) {
                    401 -> throw BackupError.Auth()
                    403 -> throw BackupError.Invalid("Unlock CouchGoblin on the other device")
                }
                if (response.status.value !in 200..299) throw BackupError.Network()
                val bytes = response.readBody { it.readBuffer(MAX_BYTES + 1) }.readByteArray()
                if (bytes.size > MAX_BYTES) throw BackupError.Invalid("Snapshot is larger than 5 MB")
                bytes
            }
        } catch (e: BackupError) { throw e } catch (e: CancellationException) { throw e } catch (_: Throwable) { throw BackupError.Network() }
        val root = try { Json.parseToJsonElement(body.decodeToString()) as? JsonObject } catch (_: Throwable) { null }
            ?: throw BackupError.Invalid("The other device returned an invalid backup")
        val deviceName = root.string("deviceName").orEmpty()
        val deviceClass = root.string("deviceClass").orEmpty().lowercase().takeIf { it.matches(Regex("[a-z]+")) } ?: "device"
        val exportedAt = root.string("exportedAt")?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: Instant.DISTANT_PAST
        val id = SnapshotNames.name(deviceClass, deviceName, exportedAt)
        cached = id to body
        return SnapshotInfo(id, exportedAt, SnapshotNames.slug(deviceName), deviceClass, body.size.toLong())
    }

    private fun JsonObject.string(name: String) = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private companion object { const val MAX_BYTES = 5 * 1024 * 1024 }
}
