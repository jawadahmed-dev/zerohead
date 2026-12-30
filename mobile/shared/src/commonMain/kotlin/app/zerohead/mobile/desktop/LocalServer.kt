package app.zerohead.mobile.desktop

import androidx.compose.runtime.Stable
import app.zerohead.mobile.account.MemberState
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.data.Levels
import app.zerohead.mobile.data.WireJson
import app.zerohead.mobile.platform.HostOffer
import app.zerohead.mobile.platform.OwnPlace
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.trust.Hex
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** `AccountStatus`: the account that the zerohead on this computer belongs to. */
@Serializable
internal data class ServerAccount(
    val state: String,
    val service: String? = null,
    @SerialName("account_id") val accountId: String? = null,
    val email: String? = null,
    @SerialName("list_id") val listId: Hex? = null,
    val head: Hex? = null,
    @SerialName("computer_id") val computerId: String? = null,
    @SerialName("server_id") val serverId: String,
    val name: String = "",
    /** What the data here was used with last. Another account or list has to be accepted here first. */
    @SerialName("belongs_to") val belongsTo: BelongsTo? = null,
    /** Both versions while [state] is `branch`, the one the server goes by first. */
    val branches: List<Branch> = emptyList(),
    /** The list says that another computer runs this data now. */
    @SerialName("runs_elsewhere") val runsElsewhere: Boolean = false,
    @SerialName("agents_held") val agentsHeld: Boolean = false,
    /** They opened this computer before it had a list, and still can, with every right. */
    @SerialName("devices_from_before") val fromBefore: List<OldDevice> = emptyList(),
    /** Every program of this user could let devices in, until a real device may approve. */
    @SerialName("commands_may_approve") val commandsMayApprove: Boolean = false,
    /** `missing`: it is in the account, and its own sign-in is gone. `left_over`: it is signed out, and the file of it is still there. */
    @SerialName("link_problem") val linkProblem: String? = null,
) {
    val unclaimed get() = state == "none" && belongsTo == null && computerId == null && linkProblem == null
    val removal get() = if (state == "removed" && branches.isEmpty()) "$serverId/$listId/$computerId/$head" else null

    @Serializable
    data class OldDevice(@SerialName("connect_device_id") val id: String, val name: String)

    @Serializable
    data class BelongsTo(@SerialName("account_id") val accountId: String, @SerialName("list_id") val listId: Hex? = null)

    @Serializable
    data class Branch(
        val head: Hex,
        val count: Int,
        val devices: List<Device> = emptyList(),
        val computers: List<String> = emptyList(),
        @SerialName("account_closed") val accountClosed: Boolean = false,
        @SerialName("computer_removed") val computerRemoved: Boolean = false,
        @SerialName("runs_elsewhere") val runsElsewhere: Boolean = false,
        @SerialName("stops_agents") val stopsAgents: Boolean = false,
    )

    @Serializable
    data class Device(@SerialName("key_id") val keyId: Hex, val name: String)

    /** It goes by this very list. */
    fun isIn(accountId: String, listId: Hex): Boolean = state in setOf("attached", "branch") && this.accountId == accountId && this.listId == listId
}

/**
 * The zerohead on this computer, on a connection of its own: it goes on while the window shows another
 * computer or is closed. All of `account.*` is only for the app on the computer itself.
 */
@Stable
internal class LocalServer(val place: Place) : ServerBeside {
    val rpc = RpcClient { place.open() }
    private val _account = MutableStateFlow<ServerAccount?>(null)

    /** Null until it said it. It stays while the connection is gone for a moment. */
    val account: StateFlow<ServerAccount?> = _account.asStateFlow()
    private val _old = MutableStateFlow(false)

    /** It is from before there were accounts, so it has to be updated first. */
    val old: StateFlow<Boolean> = _old.asStateFlow()
    val failed = MutableStateFlow(false)

    suspend fun run(): Nothing = coroutineScope {
        launch {
            rpc.state.collectLatest { state ->
                if (state !is ConnectionState.Connected) return@collectLatest
                _old.value = state.server.apiLevel < Levels.ACCOUNT_API_LEVEL
                if (!_old.value) quietly()
            }
        }
        launch { rpc.events.collect { if (it.name == "account.changed" && !_old.value) quietly() } }
        rpc.run()
    }

    private suspend fun quietly() = try {
        val _ = look()
        failed.value = false
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        failed.value = true
    }

    suspend fun look(): ServerAccount = take(ask("account.status"))

    /** The computer verifies the same signed close, also while it cannot reach Connect. */
    suspend fun followEnd(now: MemberState) {
        val _ = change("trust.follow") {
            putJsonArray("entries") { now.saved.entries.forEach { add(it) } }
        }
        val _ = look()
    }

    private fun take(answer: JsonElement): ServerAccount = WireJson.decodeFromJsonElement<ServerAccount>(answer).also { _account.value = it }

    // The server asks the service itself for some of it, for up to 20 seconds.
    private suspend fun ask(method: String, params: JsonObjectBuilder.() -> Unit = {}): JsonElement = rpc.call(method, buildJsonObject(params), changes = false, timeout = 40.seconds)

    private suspend fun change(method: String, params: JsonObjectBuilder.() -> Unit = {}): JsonElement = rpc.call(method, buildJsonObject(params), changes = true, timeout = 40.seconds)

    override suspend fun serverId(): String = look().serverId

    override suspend fun offer(service: String, app: String?, anew: Boolean): HostOffer {
        val said = WireJson.decodeFromJsonElement<Offered>(ask("account.host_offer") {
            put("service", service)
            app?.let { put("app", it) }
            if (anew) put("anew", true)
        })
        return HostOffer(said.serverId, said.hostKey.fromBase64Url(), said.epoch, said.name, said.platform, said.computerId)
    }

    @Serializable
    private class Offered(
        @SerialName("server_id") val serverId: String,
        @SerialName("host_key") val hostKey: String,
        val epoch: Long,
        val name: String,
        val platform: String,
        @SerialName("computer_id") val computerId: String? = null,
    )

    override suspend fun withdraw(service: String, anew: Boolean) {
        // It answers with nothing, and not with how the account is.
        val _ = change("account.withdraw_offer") {
            put("service", service)
            if (anew) put("anew", true)
        }
    }

    override suspend fun linkCredential(service: String): String? {
        if (_old.value) return null
        val now = look()
        if (now.state != "none" || now.computerId == null || now.service?.trimEnd('/') != service.trimEnd('/')) return null
        return (ask("account.link_credential") as JsonObject)["credential"]?.jsonPrimitive?.contentOrNull
    }

    override suspend fun ownPlace(accountId: String, listId: Hex): OwnPlace? {
        if (_old.value) return null
        val now = look()
        return now.computerId?.takeIf { now.isIn(accountId, listId) }?.let { OwnPlace(it, now.serverId) }
    }

    override suspend fun attach(service: String, accountId: String, email: String, computerId: String, credential: String, entries: List<String>) {
        val _ = take(change("account.attach") {
            put("service", service)
            put("account_id", accountId)
            put("email", email)
            put("computer_id", computerId)
            put("credential", credential)
            putJsonArray("entries") { for (entry in entries) add(entry) }
        })
    }

    override suspend fun detach(stopAgents: Boolean) {
        val _ = take(change("account.detach") { put("stop_agents", stopAgents) })
    }

    override suspend fun trust(accountId: String, listId: Hex) {
        val _ = take(change("account.trust_new_list") {
            put("account_id", accountId)
            put("list_id", listId)
        })
    }

    /** Turns away a device from before the list, for good. */
    suspend fun turnAway(device: ServerAccount.OldDevice) {
        val _ = change("connect.refuse") { put("connect_device_id", device.id) }
        val _ = look()
    }

    /** The person at this computer says which of two versions of the list is right. */
    suspend fun choose(head: Hex) {
        val _ = take(change("account.choose_branch") { put("head", head) })
    }
}
