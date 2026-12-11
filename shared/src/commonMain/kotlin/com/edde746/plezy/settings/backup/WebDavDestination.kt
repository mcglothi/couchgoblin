package com.edde746.plezy.settings.backup

import com.edde746.plezy.net.readBody
import io.ktor.client.HttpClient
import io.ktor.client.request.basicAuth
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.http.contentLength
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray

/** Configuration for a WebDAV folder. Basic authentication is also allowed for `http` LAN servers. */
data class WebDavConfig(val baseUrl: String, val username: String, val password: String)

/** Fork: a WebDAV folder destination. Passwords are supplied from [SecretStore], never stored here. */
class WebDavDestination(private val http: HttpClient, private val config: WebDavConfig) : BackupDestination {
    override val kind = DestinationKind.WEBDAV
    private val folder = validateUrl(config.baseUrl)

    override suspend fun check() {
        val listed = request(HttpMethod("PROPFIND"), folder, depth = "0").status
        if (listed == 404) {
            val made = request(HttpMethod("MKCOL"), folder).status
            if (made !in 200..299 && made != 405) throwFor(made, write = true)
            throwFor(request(HttpMethod("PROPFIND"), folder, depth = "0").status)
        } else {
            throwFor(listed)
        }
        val probe = url("couchgoblin-probe.json")
        try {
            throwFor(request(HttpMethod.Put, probe, bytes = "{}".encodeToByteArray()).status, write = true)
        } finally {
            val deleted = request(HttpMethod.Delete, probe).status
            if (deleted !in 200..299 && deleted != 404) throwFor(deleted, write = true)
        }
    }

    override suspend fun list(): List<SnapshotInfo> {
        val response = request(HttpMethod("PROPFIND"), folder, depth = "1", read = true)
        throwFor(response.status)
        return hrefs(response.body).mapNotNull { (href, size) ->
            val name = href.substringBefore('?').substringAfterLast('/').decodeUrlSegment()
            SnapshotNames.parse(name, size)
        }.sortedByDescending { it.createdAt }
    }

    override suspend fun read(id: String): ByteArray {
        val response = request(HttpMethod.Get, url(SnapshotNames.requireValid(id)), read = true)
        throwFor(response.status)
        return response.body
    }

    override suspend fun write(info: SnapshotInfo, bytes: ByteArray): SnapshotInfo {
        SnapshotNames.requireValid(info.id)
        throwFor(request(HttpMethod.Put, url(info.id), bytes = bytes).status, write = true)
        return info.copy(sizeBytes = bytes.size.toLong())
    }

    override suspend fun delete(id: String) {
        val status = request(HttpMethod.Delete, url(SnapshotNames.requireValid(id))).status
        if (status != 404) throwFor(status, write = true)
    }

    private data class Result(val status: Int, val body: ByteArray = byteArrayOf())

    private suspend fun request(method: HttpMethod, url: String, depth: String? = null, bytes: ByteArray? = null, read: Boolean = false): Result = try {
        http.prepareRequest(url) {
            this.method = method
            basicAuth(config.username, config.password)
            depth?.let { header("Depth", it) }
            if (bytes != null) setBody(bytes)
        }.execute { response ->
            if (!read) return@execute Result(response.status.value)
            if (response.contentLength()?.let { it > MAX_BYTES } == true) throw BackupError.Invalid("Snapshot is larger than 5 MB")
            val body = response.readBody { it.readBuffer(MAX_BYTES + 1) }.readByteArray()
            if (body.size > MAX_BYTES) throw BackupError.Invalid("Snapshot is larger than 5 MB")
            Result(response.status.value, body)
        }
    } catch (e: BackupError) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        throw BackupError.Network()
    }

    private fun throwFor(status: Int, write: Boolean = false) {
        when {
            status in 200..299 -> Unit
            status == 401 || status == 403 -> throw BackupError.Auth()
            status == 404 -> throw BackupError.NotFound()
            write && status in setOf(405, 507) -> throw BackupError.NotWritable()
            else -> throw BackupError.Network()
        }
    }

    private fun url(id: String): String = "$folder/${id.encodeUrlPathSegment()}"

    private fun validateUrl(value: String): String {
        val parsed = try { Url(value) } catch (_: Throwable) { throw BackupError.Invalid("WebDAV URL is invalid") }
        if (parsed.protocol.name !in setOf("http", "https") || parsed.host.isBlank() || !parsed.user.isNullOrEmpty() ||
            !parsed.password.isNullOrEmpty() || !parsed.parameters.isEmpty() || parsed.fragment.isNotEmpty()) {
            throw BackupError.Invalid("WebDAV URL must be an http(s) folder URL")
        }
        return value.trimEnd('/').ifEmpty { throw BackupError.Invalid("WebDAV URL is invalid") }
    }

    private fun hrefs(xml: ByteArray): List<Pair<String, Long?>> {
        val text = xml.decodeToString()
        val responses = Regex("""(?is)<(?:[A-Za-z0-9_]+:)?response\b.*?</(?:[A-Za-z0-9_]+:)?response>""").findAll(text)
        return responses.mapNotNull { response ->
            val href = Regex("""(?is)<(?:[A-Za-z0-9_]+:)?href\b[^>]*>\s*(.*?)\s*</(?:[A-Za-z0-9_]+:)?href>""")
                .find(response.value)?.groupValues?.get(1)?.replace("&amp;", "&") ?: return@mapNotNull null
            val size = Regex("""(?is)<(?:[A-Za-z0-9_]+:)?getcontentlength\b[^>]*>\s*(\d+)\s*</(?:[A-Za-z0-9_]+:)?getcontentlength>""")
                .find(response.value)?.groupValues?.get(1)?.toLongOrNull()
            href to size
        }.toList()
    }

    private fun String.decodeUrlSegment(): String = replace(Regex("%([0-9A-Fa-f]{2})")) { match ->
        match.groupValues[1].toInt(16).toChar().toString()
    }

    private fun String.encodeUrlPathSegment(): String = buildString {
        for (byte in encodeToByteArray()) {
            val c = byte.toInt() and 0xff
            if ((c in 'a'.code..'z'.code) || (c in 'A'.code..'Z'.code) || (c in '0'.code..'9'.code) || c in listOf('-'.code, '_'.code, '.'.code, '~'.code)) append(c.toChar())
            else append('%').append(c.toString(16).uppercase().padStart(2, '0'))
        }
    }

    private companion object { const val MAX_BYTES = 5 * 1024 * 1024 }
}
