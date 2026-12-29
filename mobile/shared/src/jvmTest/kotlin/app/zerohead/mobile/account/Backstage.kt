package app.zerohead.mobile.account

import app.zerohead.mobile.connect.ChannelClosed
import app.zerohead.mobile.connect.MessageChannel
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.data.CompanyApi
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.NewTask
import app.zerohead.mobile.data.agents
import app.zerohead.mobile.data.runs
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.platform.HostOffer
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.rpc.start
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

internal fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.number(name: String): Long? = (this[name] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.yes(name: String): Boolean = (this[name] as? JsonPrimitive)?.booleanOrNull == true
internal fun JsonObject.all(name: String): List<JsonObject> = (this[name] as? JsonArray).orEmpty().map { it.jsonObject }

/** The script that started everything (`connect/scripts/interop-accounts.ts`), over its page on loopback. */
internal class Backstage(private val url: String) {
    private val http = java.net.http.HttpClient.newHttpClient()

    suspend fun ask(what: String, vararg fields: Pair<String, Any?>): JsonObject {
        val request = HttpRequest.newBuilder(URI("$url/$what")).POST(HttpRequest.BodyPublishers.ofString(of(*fields).toString())).build()
        val answer = runInterruptible(Dispatchers.IO) { http.send(request, HttpResponse.BodyHandlers.ofString()) }
        val body = Json.parseToJsonElement(answer.body()).jsonObject
        if (answer.statusCode() != 200) throw AssertionError("$what: ${body.text("error")}")
        return body
    }
}

/** A `zerohead …` that runs on one of the computers, and the person in front of it. */
internal class LiveCommand(private val stage: Backstage, private val id: String) {
    /** Waits until it said [words]. Gives what came before them since the last time. */
    suspend fun hear(words: String): String = checkNotNull(stage.ask("hear", "command" to id, "words" to words).text("before"))

    suspend fun say(line: String) {
        stage.ask("say", "command" to id, "line" to line)
    }

    /** Waits for its end. Gives everything it said. */
    suspend fun ends(well: Boolean = true): String {
        val end = stage.ask("ended", "command" to id)
        val said = checkNotNull(end.text("said"))
        if ((end.number("code") == 0L) != well) throw AssertionError("it ended with ${end.number("code")}:\n$said")
        return said
    }
}

/**
 * A real `zerohead serve`, as the app on the same computer has it (`plan/61-build-plan.md` §2): it
 * reads the access file, has the server prove that it wrote it, and only then signs in with its token.
 */
internal class LiveServer(val name: String, private val stage: Backstage, private val home: Path, private val agent: String, scope: CoroutineScope) : ServerBeside {
    private val http = HttpClient(OkHttp) { install(WebSockets) }
    private val rpc = RpcClient { open() }
    val computer = Computer(rpc)
    private val connection = rpc.start(scope)

    fun close() {
        connection.cancel()
        http.close()
    }

    fun file(name: String): Path = home.resolve(name)

    /** A place on the same computer that is not in the data folder. */
    fun outside(name: String): Path = home.resolveSibling(name)

    private suspend fun open(): MessageChannel {
        // Not there while the server is off, which the client tries again after.
        val access = Json.parseToJsonElement(Files.readString(file("access.json"))).jsonObject
        val url = checkNotNull(access.text("url"))
        val socket = http.webSocketSession("${url.replaceFirst("http", "ws")}/ws")
        val nonce = freshRandom().toBase64Url()
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(checkNotNull(access.text("proof_key")).encodeToByteArray(), "HmacSHA256")) }
        val right = mac.doFinal("zerohead-access-v1\n$url\n$nonce".encodeToByteArray()).joinToString("") { "%02x".format(it) }
        if (socket.first("auth.challenge", of("nonce" to nonce))?.text("proof") != right) {
            socket.close()
            error("somebody else is at $url")
        }
        checkNotNull(socket.first("auth.login", of("token" to access.text("token")))) { "$name does not take its own token" }
        return LocalSocket(socket)
    }

    /** One request before the client takes over. Null when it was refused. */
    private suspend fun DefaultClientWebSocketSession.first(method: String, params: JsonObject): JsonObject? {
        send(Frame.Text(of("id" to method, "method" to method, "params" to params).toString()))
        for (frame in incoming) {
            val message = Json.parseToJsonElement((frame as? Frame.Text)?.readText() ?: continue).jsonObject
            if (message.text("id") == method) return if (message.yes("ok")) message["result"] as? JsonObject ?: JsonObject(emptyMap()) else null
        }
        return null
    }

    private class LocalSocket(private val socket: DefaultClientWebSocketSession) : MessageChannel {
        override suspend fun send(text: String) = socket.send(Frame.Text(text))
        override suspend fun receive(onMessage: suspend (String) -> Unit): ChannelClosed {
            try {
                for (frame in socket.incoming) if (frame is Frame.Text) onMessage(frame.readText())
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // The server ended.
            }
            return ChannelClosed(ChannelClosed.DROPPED, "network")
        }
        override suspend fun close() {
            val _ = runCatching { socket.close(CloseReason(CloseReason.Codes.NORMAL, "")) }
        }
    }

    // What only the person at this computer may do

    suspend fun read(method: String, vararg params: Pair<String, Any?>): JsonObject = rpc.call(method, of(*params), changes = false, timeout = 60.seconds).jsonObject

    suspend fun change(method: String, vararg params: Pair<String, Any?>): JsonElement = rpc.call(method, of(*params), changes = true, timeout = 60.seconds)

    suspend fun account(): JsonObject = read("account.status")
    suspend fun link(): JsonObject = checkNotNull(read("connect.status")["status"]).jsonObject

    /** Why its agents are on hold. */
    suspend fun holds(): List<String> = read("agents.hold_status").all("holds").map { checkNotNull(it.text("reason")) }

    override suspend fun offer(service: String, app: String?): HostOffer = read("account.host_offer", *listOfNotNull("service" to service, app?.let { "app" to it }).toTypedArray()).let {
        HostOffer(checkNotNull(it.text("server_id")), checkNotNull(it.text("host_key")).fromBase64Url(), checkNotNull(it.number("epoch")), checkNotNull(it.text("name")), checkNotNull(it.text("platform")), it.text("computer_id"))
    }

    override suspend fun withdraw(service: String) {
        change("account.withdraw_offer", "service" to service)
    }

    override suspend fun linkCredential(service: String): String? {
        val now = account()
        if (now.text("state") != "none" || now.text("computer_id") == null || now.text("service") != service) return null
        return read("account.link_credential").text("credential")
    }

    override suspend fun trust(accountId: String, listId: String) {
        change("account.trust_new_list", "account_id" to accountId, "list_id" to listId)
    }

    override suspend fun attach(service: String, accountId: String, email: String, computerId: String, credential: String, entries: List<String>) {
        change("account.attach", "service" to service, "account_id" to accountId, "email" to email, "computer_id" to computerId, "credential" to credential, "entries" to entries)
    }

    override suspend fun detach(stopAgents: Boolean) {
        change("account.detach", "stop_agents" to stopAgents)
    }

    /** The agent tool of this computer, which every test's agents run on. */
    suspend fun connectTool() {
        change("harness.connect", "harness" to "claude_code", "path" to agent)
    }

    // The computer itself

    suspend fun start() {
        stage.ask("start", "server" to name)
    }

    suspend fun stop(killed: Boolean = false) {
        stage.ask("stop", "server" to name, "killed" to killed)
    }

    suspend fun run(vararg args: String) = LiveCommand(stage, checkNotNull(stage.ask("run", "server" to name, "args" to args.toList()).text("command")))

    /** A company with Ada, who does her work at once, and Hal, whose work never ends. */
    suspend fun company(called: String): CompanyApi {
        val made = checkNotNull(change("companies.create", "name" to called).jsonObject["company"]).jsonObject
        val api = computer.company(checkNotNull(made.text("id")))
        for ((who, scenario) in listOf("Ada" to "text_only", "Hal" to "hang")) {
            api.agents.create(of("name" to who, "title" to "Works", "adapter" to "claude_code", "adapter_config" to of("command" to agent, "env" to of("ZEROHEAD_FAKE_SCENARIO" to scenario))))
        }
        return api
    }
}

internal suspend fun CompanyApi.give(agent: String, title: String): Task = tasks.create(NewTask(title, agent = agents.list().first { it.name == agent }.id))

internal suspend fun CompanyApi.runsOf(task: Task): List<Run> = runs.list(task.id)
