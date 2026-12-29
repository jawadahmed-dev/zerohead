package app.zerohead.mobile.connect

import app.zerohead.mobile.crypto.AgreementKey
import app.zerohead.mobile.platform.Platform
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal val ConnectJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

/** Opens the encrypted channel to one computer. The real one is [ConnectHttp.relay]. */
fun interface Relay {
    suspend fun open(token: String, deviceId: String, computerId: String, key: AgreementKey, computerKey: ByteArray, hello: Hello): MessageChannel
}

/** Requests to the Connect service and its relay, with the platform's own HTTP under them. */
class ConnectHttp(platform: Platform) {
    /** As the trust list names the service: without a slash at the end. */
    val base = platform.serviceUrl.trimEnd('/')
    private val http = platform.httpClient {
        followRedirects = false
        expectSuccess = false
        install(HttpTimeout) { connectTimeoutMillis = 15_000 }
        install(WebSockets)
    }

    internal suspend fun send(method: HttpMethod, path: String, token: String?, body: JsonElement? = null): HttpResponse =
        http.request("$base$path") {
            this.method = method
            timeout { requestTimeoutMillis = 30_000 }
            if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }

    /** The service's own routes answer `{error: {code, message}}`, the account ones `{code, message}`. */
    internal suspend fun parse(response: HttpResponse): JsonElement {
        val body = runCatching { ConnectJson.parseToJsonElement(response.bodyAsText()) }.getOrDefault(JsonNull)
        if (response.status.isSuccess()) return body
        val fields = (body as? JsonObject)?.let { it["error"] as? JsonObject ?: it }
        throw ServiceError(
            status = response.status.value,
            code = (fields?.get("code") as? JsonPrimitive)?.contentOrNull ?: "request_failed",
            message = (fields?.get("message") as? JsonPrimitive)?.contentOrNull ?: "The service answered ${response.status.value}.",
            details = fields?.get("details") as? JsonObject,
        )
    }

    /** Opens the relay socket to a computer and says [hello] in the first message (PROTOCOL.md §9.3). */
    internal suspend fun relay(token: String, deviceId: String, computerId: String, key: AgreementKey, computerKey: ByteArray, hello: Hello): RelayChannel {
        val started = try {
            Session.start(key, computerKey, computerId, hello)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            throw ChannelClosed(ChannelClosed.DECRYPTION_FAILED, "invalid_computer_key")
        }
        try {
            val socket = http.webSocketSession(
                "${base.replaceFirst("http", "ws")}/v1/relay/device/${computerId.encodeURLPathPart()}?device_id=${deviceId.encodeURLParameter()}",
            ) {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            return RelayChannel(socket, started.session).also { it.sendHandshake(started.handshake) }
        } catch (error: Throwable) {
            started.session.wipe()
            throw error
        }
    }
}

/** Why no channel was opened, when the service refused before there was a socket. */
internal fun closeOf(error: ServiceError) = when {
    error.status == 401 && error.code == "device_removed" -> ChannelClosed(ChannelClosed.DEVICE_NOT_FOUND, error.code)
    error.status == 401 -> ChannelClosed(ChannelClosed.SIGNED_OUT, error.code)
    error.code == "device_not_found" || error.code == "device_not_registered" -> ChannelClosed(ChannelClosed.DEVICE_NOT_FOUND, error.code)
    error.code == "computer_not_found" -> ChannelClosed(ChannelClosed.COMPUTER_NOT_FOUND, error.code)
    else -> ChannelClosed(ChannelClosed.SERVICE_ERROR, error.code)
}
