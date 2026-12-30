package app.zerohead.mobile.desktop

import app.zerohead.mobile.account.SERVICE
import app.zerohead.mobile.account.StandInConnect
import app.zerohead.mobile.account.of
import app.zerohead.mobile.connect.MessageChannel
import app.zerohead.mobile.contract.refusal
import app.zerohead.mobile.crypto.P256
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.trust.TrustList
import app.zerohead.mobile.trust.toHex
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The zerohead on the computer of a test, which knows accounts by the rules of `crates/server/src/account`. */
internal class LocalZerohead(private val service: StandInConnect, val serverId: String, val name: String) {
    val table = TableComputer(
        ANSWERS + mapOf(
            "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90"),
            "trust.entries" to """{"entries":[],"more":false}""", "trust.follow" to """{"head":"00","count":1}""",
        ),
    )
    var key = newKey(1)
        private set

    /** How often an offered key was taken back. */
    var withdrawn = 0

    /** What it offers to another account while it is still in this one. */
    private var anew: ByteArray? = null
    private var times = 0

    private fun newKey(first: Int) = P256.publicKey(ByteArray(32) { 1 }.also { bytes -> serverId.encodeToByteArray().copyInto(bytes, 1) }.also { it[31] = first.toByte() })
    var state = "none"
    var list: TrustList? = null
    var computerId: String? = null
    var email: String? = null

    /** What it is linked with since before there were lists: the ID and the credential. */
    var linked: Pair<String, String>? = null

    /** The account and list the data was used with last. */
    var belongs: Pair<String, String?>? = null
    var accepted: Pair<String, String>? = null
    var branches = emptyList<JsonObject>()
    var stopped: Boolean? = null

    /** What changed the account here, in order. */
    val changes = mutableListOf<String>()

    /** It was told to take a list that does not have it. Then nobody can have compared a number for it. */
    var early = 0
    var fromBefore = emptyList<Pair<String, String>>()
    var commandsMayApprove = false
    var runsElsewhere = false

    fun status() = of(
        "state" to state, "service" to (service.list?.service ?: linked?.let { SERVICE }), "account_id" to list?.accountId, "email" to email, "list_id" to list?.id, "head" to list?.head,
        "computer_id" to (computerId ?: linked?.first), "server_id" to serverId, "host_key" to key.toBase64Url(), "name" to name, "platform" to "windows", "epoch" to 1,
        "runs_elsewhere" to runsElsewhere, "agents_held" to (stopped == true), "new_list_id" to null,
        "belongs_to" to belongs?.let { (account, list) -> of("account_id" to account, "list_id" to list, "head" to null) }, "branches" to branches,
        "devices_from_before" to fromBefore.map { (id, name) -> of("connect_device_id" to id, "name" to name) }, "commands_may_approve" to commandsMayApprove, "link_problem" to null,
    )

    private fun say(method: String, params: JsonObject): JsonObject {
        fun word(name: String) = params.getValue(name).jsonPrimitive.content
        if (method !in setOf("account.status", "account.host_offer", "account.link_credential", "agents.hold_status")) changes += method
        when (method) {
            "agents.hold_status" -> return of("holds" to if (stopped == true) listOf(of("reason" to (if (state == "closed") "closed" else "signed_out"), "since" to 1)) else emptyList())
            "agents.release_hold" -> {
                check(word("reason") == if (state == "closed") "closed" else "signed_out")
                stopped = false
                return of("holds" to emptyList<String>())
            }
            "connect.refuse" -> fromBefore = fromBefore.filter { it.first != word("connect_device_id") }
            "account.host_offer" -> {
                if (params["anew"]?.jsonPrimitive?.boolean == true) {
                    check("app" !in params) { "app and anew do not go together" }
                    val offered = anew ?: newKey(100 + ++times).also { anew = it }
                    return of("server_id" to serverId, "computer_id" to null, "host_key" to offered.toBase64Url(), "epoch" to 1, "name" to name, "platform" to "windows")
                }
                val there = list?.hostOfServer(serverId)?.record?.takeIf { it.computerId == computerId }
                if (there != null && "app" in params) service.vouched[there.computerId] = word("app")
                return of("server_id" to serverId, "computer_id" to there?.computerId, "host_key" to key.toBase64Url(), "epoch" to 1, "name" to name, "platform" to "windows")
            }
            "account.attach" -> {
                val account = word("account_id")
                val given = kotlinx.coroutines.runBlocking { TrustList.verify(params.getValue("entries").jsonArray.map { it.jsonPrimitive.content.fromBase64Url() }) }
                val before = belongs
                check(before == null || before.first == account && (before.second == null || before.second == given.id) || accepted == account to given.id) { "This computer was used with another account or list. Accept the new one first." }
                check(service.computers.any { it.id == word("computer_id") && it.credential == word("credential") }) { "not its credential" }
                // The key of a link from before counts only for the place of that link.
                val own = key.takeIf { linked == null || linked?.first == word("computer_id") }?.toHex()
                check(given.host(word("computer_id"))?.record?.hostKey.let { it != null && (it == own || it == anew?.toHex()) }) { "The list does not have this computer." }
                anew?.takeIf { given.host(word("computer_id"))?.record?.hostKey == it.toHex() }?.let {
                    key = it
                    anew = null
                }
                list = given
                computerId = word("computer_id")
                email = word("email")
                state = "attached"
                belongs = account to given.id
            }
            "account.detach" -> {
                stopped = params.getValue("stop_agents").jsonPrimitive.boolean
                state = "none"
                list = null
                computerId = null
            }
            "account.withdraw_offer" -> {
                if (params["anew"]?.jsonPrimitive?.boolean == true) {
                    anew = null
                    return JsonObject(emptyMap())
                }
                check(state == "none") { "It is in an account." }
                key = newKey(++withdrawn + 1)
                // Nothing about the account, as the real one answers.
                return JsonObject(emptyMap())
            }
            "account.trust_new_list" -> {
                if (service.list?.hosts?.any { it.record.hostKey == key.toHex() || it.record.hostKey == anew?.toHex() } != true) early++
                accepted = word("account_id") to word("list_id")
            }
            "account.choose_branch" -> {
                check(branches.any { it.getValue("head").jsonPrimitive.content == word("head") })
                state = "attached"
                branches = emptyList()
            }
            "account.link_credential" -> return of("credential" to linked?.second)
            "account.status" -> Unit
            else -> error("no answer for $method")
        }
        return status()
    }

    fun open(): MessageChannel {
        val rest = table.again()
        val mine = Channel<String>(Channel.UNLIMITED)
        return object : MessageChannel {
            override suspend fun send(text: String) {
                val request = Json.parseToJsonElement(text).jsonObject
                val method = request.getValue("method").jsonPrimitive.content
                if (!method.startsWith("account.") && method !in setOf("connect.refuse", "agents.hold_status", "agents.release_hold")) return rest.send(text)
                val params = request["params"] as? JsonObject ?: JsonObject(emptyMap())
                refusal(method, params)?.let { table.refused += it }
                val answer = try {
                    """"ok":true,"result":${say(method, params)}"""
                } catch (error: IllegalStateException) {
                    """"ok":false,"error":{"code":"conflict","message":${JsonPrimitive(error.message)}}"""
                }
                mine.send("""{"id":${request["id"]},$answer}""")
                if (method !in setOf("account.status", "account.host_offer", "account.link_credential", "agents.hold_status")) table.event("account.changed")
            }

            override suspend fun receive(onMessage: suspend (String) -> Unit) = coroutineScope {
                launch { for (text in mine) onMessage(text) }
                rest.receive(onMessage)
            }

            override suspend fun close() = Unit
        }
    }
}
