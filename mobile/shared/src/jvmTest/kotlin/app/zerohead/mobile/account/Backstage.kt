package app.zerohead.mobile.account

import app.zerohead.mobile.data.CompanyApi
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.NewTask
import app.zerohead.mobile.data.agents
import app.zerohead.mobile.data.runs
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.desktop.FileAccess
import app.zerohead.mobile.desktop.LocalServer
import app.zerohead.mobile.desktop.Place
import app.zerohead.mobile.desktop.localHttp
import app.zerohead.mobile.desktop.openLocal
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.Problem
import io.ktor.client.HttpClient
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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

/** A real `zerohead serve`, through the very classes with which the desktop app has the one on its computer. */
internal class LiveServer(
    val name: String,
    private val stage: Backstage,
    private val home: Path,
    private val agent: String,
    scope: CoroutineScope,
    private val http: HttpClient = localHttp(),
    private val local: LocalServer = LocalServer(Place("here", name) { openLocal(FileAccess(home), http) }),
) : ServerBeside by local {
    private val rpc = local.rpc
    val computer = Computer(rpc)
    private val connection = scope.launch { local.run() }

    /** Why the app does not reach it now. */
    val problem: Problem? get() = (rpc.state.value as? ConnectionState.Waiting)?.problem

    /** As the person does it with **Try now**, because the waits in between grow. */
    fun tryNow() = rpc.retryNow()

    fun close() {
        connection.cancel()
        http.close()
    }

    fun file(name: String): Path = home.resolve(name)

    /** A place on the same computer that is not in the data folder. */
    fun outside(name: String): Path = home.resolveSibling(name)

    // What only the person at this computer may do

    suspend fun read(method: String, vararg params: Pair<String, Any?>): JsonObject = rpc.call(method, of(*params), changes = false, timeout = 60.seconds).jsonObject

    suspend fun change(method: String, vararg params: Pair<String, Any?>): JsonElement = rpc.call(method, of(*params), changes = true, timeout = 60.seconds)

    suspend fun account(): JsonObject = read("account.status")
    suspend fun link(): JsonObject = checkNotNull(read("connect.status")["status"]).jsonObject

    /** Why its agents are on hold. */
    suspend fun holds(): List<String> = read("agents.hold_status").all("holds").map { checkNotNull(it.text("reason")) }

    /** The agent tool of this computer, which every test's agents run on. */
    suspend fun connectTool() {
        change("harness.connect", "harness" to "claude_code", "path" to agent)
    }

    // The computer itself

    suspend fun start() {
        stage.ask("start", "server" to name)
        tryNow()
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
