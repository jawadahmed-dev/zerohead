package app.zerohead.mobile.desktop

import app.zerohead.mobile.connect.ChannelClosed
import app.zerohead.mobile.connect.MessageChannel
import app.zerohead.mobile.crypto.toBase64Url
import dev.whyoleg.cryptography.random.CryptographyRandom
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.ConnectException
import java.net.Proxy
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The largest message the server takes (`crates/server/src/ws.rs`). */
private const val MOST_BYTES = 2 * 1024 * 1024

/** For the socket on this computer: never through a proxy. */
internal fun localHttp(): HttpClient = HttpClient(OkHttp) {
    install(WebSockets)
    engine { config { proxy(Proxy.NO_PROXY) } }
}

/**
 * Opens the socket of the zerohead that [source] knows, has it prove that it wrote the file, and only then
 * logs in with the token (`plan/61-build-plan.md` §2). A restart makes a new file, so when one does not fit
 * the source is asked once more, and tried again if it changed.
 */
internal suspend fun openLocal(source: AccessSource, http: HttpClient, patience: Duration = 15.seconds): MessageChannel {
    val access = source.read() ?: throw ChannelClosed(ChannelClosed.NOT_RUNNING)
    val why = try {
        return connect(access, http, patience)
    } catch (closed: ChannelClosed) {
        if (closed.code != ChannelClosed.NOT_LET_IN && closed.code != ChannelClosed.NOT_OURS) throw closed
        closed
    }
    val again = source.read() ?: throw ChannelClosed(ChannelClosed.NOT_RUNNING)
    if (again.token == access.token) throw why
    return connect(again, http, patience)
}

private suspend fun connect(access: Access, http: HttpClient, patience: Duration): MessageChannel {
    val address = access.socket ?: throw ChannelClosed(ChannelClosed.NOT_LET_IN, "not_local")
    if (access.proofKey.isNullOrBlank()) throw ChannelClosed(ChannelClosed.NO_PROOF)
    val socket = try {
        http.webSocketSession(address)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        // The file of one that was killed is still there.
        val nobody = generateSequence<Throwable>(error) { it.cause }.any { it is ConnectException }
        throw ChannelClosed(if (nobody) ChannelClosed.NOT_RUNNING else ChannelClosed.NOT_OURS)
    }
    val early = mutableListOf<String>()
    var opened = false
    try {
        // Another one for each connection, so that no answer from before fits.
        val nonce = CryptographyRandom.nextBytes(32).toBase64Url()
        val shown = socket.ask("auth.challenge", "nonce", nonce, null, patience)
        val proof = ((shown?.get("result") as? JsonObject)?.get("proof") as? JsonPrimitive)?.contentOrNull
        if (shown?.ok != true || proof == null || !access.isProof(nonce, proof)) throw ChannelClosed(ChannelClosed.NOT_OURS)
        val answer = socket.ask("auth.login", "token", access.token, early, 10.seconds) ?: throw ChannelClosed(ChannelClosed.DROPPED, "timeout")
        if (!answer.ok) throw ChannelClosed(ChannelClosed.NOT_LET_IN)
        opened = true
        return LocalChannel(socket, early)
    } finally {
        if (!opened) withContext(NonCancellable) {
            val _ = withTimeoutOrNull(1.seconds) { runCatching { socket.close(CloseReason(CloseReason.Codes.NORMAL, "")) } }
        }
    }
}

private val JsonObject.ok: Boolean get() = (get("ok") as? JsonPrimitive)?.booleanOrNull == true

/** One request with one value, before the client takes over. Null without an answer. What else came goes to [early]. */
private suspend fun DefaultClientWebSocketSession.ask(method: String, name: String, value: String, early: MutableList<String>?, within: Duration): JsonObject? = try {
    send(Frame.Text(buildJsonObject {
        put("id", method)
        put("method", method)
        put("params", buildJsonObject { put(name, value) })
    }.toString()))
    withTimeoutOrNull(within) {
        for (frame in incoming) {
            val text = (frame as? Frame.Text)?.readText() ?: continue
            val message = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
            if ((message?.get("id") as? JsonPrimitive)?.contentOrNull == method) return@withTimeoutOrNull message
            early?.add(text)
        }
        null
    }
} catch (error: CancellationException) {
    throw error
} catch (_: Exception) {
    // The socket ended.
    null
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
