package app.zerohead.mobile.data

import app.zerohead.mobile.model.Company
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.rpc.ServerEvent
import app.zerohead.mobile.rpc.ServerInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal val WireJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

/**
 * The open computer. What it can do is in a file for each group (`TasksApi.kt`, `BotChatsApi.kt`, …),
 * as `api.tasks.list()` for a company and `computer.install.updates()` for the whole computer. Each of
 * these files also says which events change its data, as `web/src/api/events.ts` does.
 */
class Computer(val rpc: RpcClient) {
    /** What was read last, so a screen that is opened again shows it at once. */
    internal val kept = mutableMapOf<String, Any>()

    private var known: ServerInfo? = null

    /** What the computer said about itself, also while the connection is gone for a moment. */
    val server: ServerInfo? get() = (rpc.state.value as? ConnectionState.Connected)?.server?.also { known = it } ?: known

    suspend fun companies(): List<Company> = read("companies.list").field("companies")

    fun company(id: String) = CompanyApi(this, id)

    /** Asks for something and changes nothing. */
    internal suspend fun read(method: String, params: JsonObjectBuilder.() -> Unit = {}): JsonElement =
        rpc.call(method, buildJsonObject(params), changes = false)

    /** The same for an answer that takes longer than usual. */
    internal suspend fun read(method: String, patience: Duration, params: JsonObjectBuilder.() -> Unit = {}): JsonElement =
        rpc.call(method, buildJsonObject(params), changes = false, patience = patience)

    /** Does something. It is never sent twice: when its answer is lost, the owner is told so. */
    internal suspend fun change(method: String, params: JsonObjectBuilder.() -> Unit = {}): JsonElement =
        rpc.call(method, buildJsonObject(params), changes = true)
}

/** One company of a computer. Every request names it. */
class CompanyApi(val computer: Computer, val id: String) {
    suspend fun rename(name: String) {
        change("companies.update") { put("name", name) }
    }

    internal suspend fun read(method: String, params: JsonObjectBuilder.() -> Unit = {}): JsonElement = computer.read(method) {
        put("company_id", id)
        params()
    }

    internal suspend fun change(method: String, params: JsonObjectBuilder.() -> Unit = {}): JsonElement = computer.change(method) {
        put("company_id", id)
        params()
    }
}

/** One field of an answer. */
internal inline fun <reified T> JsonElement.field(name: String): T = WireJson.decodeFromJsonElement(jsonObject.getValue(name))

/** The whole answer. */
internal inline fun <reified T> JsonElement.whole(): T = WireJson.decodeFromJsonElement(this)

/** An ID that an event names. */
internal fun ServerEvent.id(name: String): String? = (data[name] as? JsonPrimitive)?.contentOrNull

/** Of what the event is about, such as the task in `task.updated`. */
internal fun ServerEvent.idOf(thing: String): String? =
    ((data[thing] as? kotlinx.serialization.json.JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull

/** Made once for each thing that is sent: the same key again does nothing. */
@OptIn(ExperimentalUuidApi::class)
fun newKey(): String = Uuid.random().toString()

object CompanyChanges {
    fun list(event: ServerEvent) = event.name == "company.created" || event.name == "company.updated"
}
