package app.zerohead.mobile.desktop

import app.zerohead.mobile.connect.ChannelClosed
import app.zerohead.mobile.connect.MessageChannel
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.Proxy
import kotlin.time.Duration.Companion.seconds

/** The largest message the server takes (`crates/server/src/ws.rs`). */
private const val MOST_BYTES = 2 * 1024 * 1024
private const val LOGIN = "login"

/** For the socket on this computer: never through a proxy. */
internal fun localHttp(): HttpClient = HttpClient(OkHttp) {
    install(WebSockets)
    engine { config { proxy(Proxy.NO_PROXY) } }
}

/**
 * Opens the socket of the zerohead that [source] knows and logs in with its token. A restart makes a
 * new token, so when one is refused the source is asked once more, and tried again if it changed.
 */
internal suspend fun openLocal(source: AccessSource, http: HttpClient): MessageChannel {
    val access = source.read() ?: throw ChannelClosed(ChannelClosed.NOT_RUNNING)
    connect(access, http)?.let { return it }
    val again = source.read() ?: throw ChannelClosed(ChannelClosed.NOT_RUNNING)
    if (again.token == access.token) throw ChannelClosed(ChannelClosed.NOT_LET_IN)
    return connect(again, http) ?: throw ChannelClosed(ChannelClosed.NOT_LET_IN)
}

/** Null when the token was refused. */
private suspend fun connect(access: Access, http: HttpClient): MessageChannel? {
    val address = access.socket ?: throw ChannelClosed(ChannelClosed.NOT_LET_IN, "not_local")
    val socket = try {
        http.webSocketSession(address)
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        // The file of one that was killed is still there.
        throw ChannelClosed(ChannelClosed.NOT_RUNNING)
    }
    val early = mutableListOf<String>()
    val answer = try {
        socket.send(Frame.Text(buildJsonObject {
            put("id", LOGIN)
            put("method", "auth.login")
            put("params", buildJsonObject { put("token", access.token) })
        }.toString()))
        withTimeoutOrNull(10.seconds) { socket.answer(early) }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }
    if (answer == true) return LocalChannel(socket, early)
    val _ = runCatching { socket.close(CloseReason(CloseReason.Codes.NORMAL, "")) }
    if (answer == false) return null
    throw ChannelClosed(ChannelClosed.DROPPED, "timeout")
}

/** Whether the server took the login. Null when the socket ended first. What else came goes to [early]. */
private suspend fun DefaultClientWebSocketSession.answer(early: MutableList<String>): Boolean? {
    for (frame in incoming) {
        val text = (frame as? Frame.Text)?.readText() ?: continue
        val message = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
        if ((message?.get("id") as? JsonPrimitive)?.contentOrNull == LOGIN) return (message["ok"] as? JsonPrimitive)?.booleanOrNull == true
        early += text
    }
    return null
}

/** An open socket to a server on this computer. It is plain text, because it never leaves it. */
private class LocalChannel(private val socket: DefaultClientWebSocketSession, private var early: List<String>) : MessageChannel {
    private val writing = Mutex()

    override suspend fun send(text: String) {
        // A letter is at most four bytes, so most messages need no counting.
        require(text.length <= MOST_BYTES / 4 || text.encodeToByteArray().size <= MOST_BYTES) { "The request is too large." }
        writing.withLock { socket.send(Frame.Text(text)) }
    }

    override suspend fun receive(onMessage: suspend (String) -> Unit): ChannelClosed {
        for (text in early) onMessage(text)
        early = emptyList()
        try {
            for (frame in socket.incoming) if (frame is Frame.Text) onMessage(frame.readText())
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return ChannelClosed(ChannelClosed.DROPPED, "network")
        }
        val said = withTimeoutOrNull(1_000) { runCatching { socket.closeReason.await() }.getOrNull() }
        // Its own reasons are the relay's, except that here a normal end is a restart.
        return if (said == null || said.code == CloseReason.Codes.NORMAL.code) ChannelClosed(ChannelClosed.DROPPED, "network")
        else ChannelClosed(said.code.toInt() and 0xffff, said.message)
    }

    override suspend fun close() {
        val _ = runCatching { socket.close(CloseReason(CloseReason.Codes.NORMAL, "")) }
    }
}
