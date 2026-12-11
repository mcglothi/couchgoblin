package com.edde746.plezy.settings.sync

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** GitHub's Contents API implementation for settings sync. */
@OptIn(ExperimentalEncodingApi::class)
class GitHubContents(
    private val http: HttpClient,
    private val owner: String,
    private val repo: String,
    private val branch: String,
    private val token: String,
    private val apiBase: String = "https://api.github.com",
) : GitContents {
    override suspend fun get(path: String): RemoteFile? {
        val response = network {
            http.get(url(path, "ref=${branch.encodeURLParameter()}")) {
                headers()
            }
        }
        if (response.status == HttpStatusCode.NotFound) return null
        check(response)

        val body = responseObject(response.bodyAsText(), "GitHub")
        val content = body["content"]?.jsonPrimitive?.contentOrNull
            ?: throw SyncError.Invalid("GitHub response has no content")
        val sha = body["sha"]?.jsonPrimitive?.contentOrNull
            ?: throw SyncError.Invalid("GitHub response has no sha")
        val bytes = try {
            Base64.decode(content.filterNot(Char::isWhitespace))
        } catch (_: Exception) {
            throw SyncError.Invalid("GitHub content is not base64")
        }
        return RemoteFile(bytes, sha)
    }

    override suspend fun put(path: String, bytes: ByteArray, sha: String?, message: String): String {
        val body = buildJsonObject {
            put("message", message)
            put("content", Base64.encode(bytes))
            put("branch", branch)
            if (sha != null) {
                put("sha", sha)
            }
        }
        val response = network {
            http.put(url(path)) {
                headers()
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }
        if (response.status == HttpStatusCode.Conflict || response.status == HttpStatusCode.UnprocessableEntity) {
            throw SyncConflictException()
        }
        check(response)
        return responseSha(response.bodyAsText(), "GitHub")
    }

    override suspend fun checkAccess() {
        val response = network {
            http.get("${apiBase.trimEnd('/')}/repos/${owner.encodeURLPathPart()}/${repo.encodeURLPathPart()}/branches/${branch.encodedPath()}") {
                headers()
            }
        }
        check(response)
    }

    private fun url(path: String, query: String = "") =
        "${apiBase.trimEnd('/')}/repos/${owner.encodeURLPathPart()}/${repo.encodeURLPathPart()}/contents/${path.encodedPath()}" +
            if (query.isEmpty()) "" else "?$query"

    private fun io.ktor.client.request.HttpRequestBuilder.headers() {
        header("Authorization", "Bearer $token")
        header("Accept", "application/vnd.github+json")
        header("X-GitHub-Api-Version", "2022-11-28")
    }
}

/** Forgejo's Contents API implementation for settings sync. */
@OptIn(ExperimentalEncodingApi::class)
class ForgejoContents(
    private val http: HttpClient,
    private val baseUrl: String,
    private val owner: String,
    private val repo: String,
    private val branch: String,
    private val token: String,
) : GitContents {
    override suspend fun get(path: String): RemoteFile? {
        val response = network {
            http.get(url(path, "ref=${branch.encodeURLParameter()}")) {
                header("Authorization", "token $token")
            }
        }
        if (response.status == HttpStatusCode.NotFound) return null
        check(response)

        val body = responseObject(response.bodyAsText(), "Forgejo")
        val content = body["content"]?.jsonPrimitive?.contentOrNull
            ?: throw SyncError.Invalid("Forgejo response has no content")
        val resultSha = body["sha"]?.jsonPrimitive?.contentOrNull
            ?: throw SyncError.Invalid("Forgejo response has no sha")
        val bytes = try {
            Base64.decode(content.filterNot(Char::isWhitespace))
        } catch (_: Exception) {
            throw SyncError.Invalid("Forgejo content is not base64")
        }
        return RemoteFile(bytes, resultSha)
    }

    override suspend fun put(path: String, bytes: ByteArray, sha: String?, message: String): String {
        val body = buildJsonObject {
            put("content", Base64.encode(bytes))
            put("message", message)
            put("branch", branch)
            if (sha != null) {
                put("sha", sha)
            }
        }
        val response = network {
            if (sha == null) {
                http.post(url(path)) {
                    header("Authorization", "token $token")
                    contentType(ContentType.Application.Json)
                    setBody(body.toString())
                }
            } else {
                http.put(url(path)) {
                    header("Authorization", "token $token")
                    contentType(ContentType.Application.Json)
                    setBody(body.toString())
                }
            }
        }
        if (response.status == HttpStatusCode.Conflict || response.status == HttpStatusCode.UnprocessableEntity) {
            throw SyncConflictException()
        }
        check(response)
        return responseSha(response.bodyAsText(), "Forgejo")
    }

    override suspend fun checkAccess() {
        val response = network {
            http.get("${baseUrl.trimEnd('/')}/api/v1/repos/${owner.encodeURLPathPart()}/${repo.encodeURLPathPart()}/branches/${branch.encodedPath()}") {
                header("Authorization", "token $token")
            }
        }
        check(response)
    }

    private fun url(path: String, query: String = "") =
        "${baseUrl.trimEnd('/')}/api/v1/repos/${owner.encodeURLPathPart()}/${repo.encodeURLPathPart()}/contents/${path.encodedPath()}" +
            if (query.isEmpty()) "" else "?$query"
}

private fun String.encodedPath() = split('/').joinToString("/") { it.encodeURLPathPart() }

private fun check(response: HttpResponse) {
    when (response.status) {
        HttpStatusCode.Unauthorized,
        HttpStatusCode.Forbidden,
        -> throw SyncError.Auth()

        HttpStatusCode.NotFound -> throw SyncError.NotFound()
        else -> if (!response.status.isSuccess()) {
            throw SyncError.Network(IllegalStateException("HTTP ${response.status.value}"))
        }
    }
}

private suspend fun <T> network(block: suspend () -> T): T = try {
    block()
} catch (error: CancellationException) {
    throw error
} catch (error: SyncError) {
    throw error
} catch (error: SyncConflictException) {
    throw error
} catch (error: Throwable) {
    throw SyncError.Network(error)
}

private fun responseSha(body: String, provider: String): String = try {
    Json.parseToJsonElement(body).jsonObject["content"]?.jsonObject?.get("sha")?.jsonPrimitive?.contentOrNull
        ?: throw SyncError.Invalid("$provider response has no content sha")
} catch (error: SyncError) {
    throw error
} catch (_: Exception) {
    throw SyncError.Invalid("Invalid $provider response")
}

private fun responseObject(body: String, provider: String) = try {
    Json.parseToJsonElement(body).jsonObject
} catch (_: Exception) {
    throw SyncError.Invalid("Invalid $provider response")
}
