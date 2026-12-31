package app.zerohead.mobile.account

import app.zerohead.mobile.connect.ChannelClosed
import app.zerohead.mobile.connect.Hello
import app.zerohead.mobile.connect.MessageChannel
import app.zerohead.mobile.connect.Relay
import app.zerohead.mobile.connect.credentialHash
import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.P256
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.platform.HostOffer
import app.zerohead.mobile.platform.OwnPlace
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.rpc.LostError
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.HostRecord
import app.zerohead.mobile.trust.Offer
import app.zerohead.mobile.trust.TrustException
import app.zerohead.mobile.trust.TrustList
import app.zerohead.mobile.trust.commitment
import app.zerohead.mobile.trust.keyId
import app.zerohead.mobile.trust.readEntry
import app.zerohead.mobile.trust.toHex
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal const val SERVICE = "https://connect.invalid"

internal fun of(vararg fields: Pair<String, Any?>): JsonObject = JsonObject(fields.associate { (name, value) -> name to json(value) })

private fun json(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JsonElement -> value
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is List<*> -> JsonArray(value.map(::json))
    else -> JsonPrimitive(value.toString())
}

/**
 * One account at a Connect service in memory (PROTOCOL.md §15, §16 and §18), for the apps' tests. It has
 * the rules of the text and none of the limits in time, and it can be told to lie or to lose an answer.
 */
internal class StandInConnect(var now: () -> Long = { 1_800_000_000_000 }) {
    class Device(val id: String, val keyId: String, val name: String, val hash: String, val before: Boolean = false, var seen: Long? = null, var gone: Boolean = false)
    class Host(val id: String, val name: String, val key: String, val credential: String, val serverId: String?, var waiting: Boolean = false, var rejoin: Boolean = false)
    class Approval(
        val id: String, val ticket: String, val commitment: String, val kind: String, val name: String, val platform: String, val by: String,
        var state: String = "waiting", var random: String? = null, var listId: String? = null, var head: String? = null, var approver: Device? = null,
        var offer: String? = null, var theirs: String? = null, var hash: String? = null, var device: Device? = null, var computer: String? = null,
    )

    /** Only these are shown to the devices that may approve. The one that asks also sees how it ended. */
    private val OPEN = listOf("waiting", "opened", "revealed", "confirmed")

    private class Refused(val status: Int, val code: String, val details: JsonObject? = null) : Exception(code)

    private val lock = Mutex()
    var accountId = "user-1"
    var email: String? = null
    var password = ""
    var confirmed = false
    var google = false
    var maxDevices = 3
    val sessions: MutableSet<String> = CopyOnWriteArraySet()
    var devices = mutableListOf<Device>()
    var computers = mutableListOf<Host>()
    var online = true
    var entries = mutableListOf<String>()
    var list: TrustList? = null
    var approval: Approval? = null
    var restart: Triple<Long, String, String>? = null
    var deletion: Long? = null

    /** The choice about news by email, and what becomes of the next confirmation email. */
    var news = "off"
    var newsEmail = "sent"
    private val resets = mutableListOf<String>()
    var deleted = false

    /** A test reads this while an app still asks, and the answers come on another thread. */
    val asked: MutableList<String> = CopyOnWriteArrayList()

    /** Everything a device signs was put to the service before, without its signature. What was not is here. */
    val unchecked: MutableList<Body> = CopyOnWriteArrayList()
    private val checked = mutableSetOf<String>()

    /** Changes an answer before it goes out. The path is `GET /v1/trust`. */
    var lie: ((String, JsonObject) -> JsonObject)? = null

    /** The next request to this path is done, and its answer is lost. */
    var lose: String? = null

    /** No request to this path arrives. */
    var block: String? = null
    var down = false

    /** It has lost every credential of a device, and says a plain 401. */
    var unknown = false

    /** It has lost the ticket of whoever asks to be let in, and nothing else. */
    var ticketUnknown = false
    private var next = 0

    val engine = MockEngine { request ->
        val path = "${request.method.value} ${request.url.encodedPath}"
        if (down || block == path) throw IOException("no network")
        val body = request.body.toByteArray().decodeToString().takeIf { it.isNotEmpty() }?.let { Json.parseToJsonElement(it).jsonObject } ?: JsonObject(emptyMap())
        val token = request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")
        lock.withLock {
            asked += path
            val (status, answer) = try {
                200 to answer(path, token, body, request.url.parameters["after"]?.toInt(), "waiting" in request.url.parameters)
            } catch (error: Refused) {
                error.status to of("error" to of("code" to error.code, "message" to error.code, "details" to (error.details ?: JsonObject(emptyMap()))))
            } catch (error: TrustException) {
                400 to of("error" to of("code" to "entry_refused", "message" to "no", "details" to of("reason" to error.refusal.code)))
            }
            if (lose == path) {
                lose = null
                throw IOException("the answer was lost")
            }
            respond((lie?.invoke(path, answer) ?: answer).toString(), HttpStatusCode.fromValue(status))
        }
    }

    fun session(): String = "session-${++next}".also { sessions += it }

    private fun JsonObject.word(name: String): String = this[name]?.jsonPrimitive?.content ?: throw Refused(400, "invalid_request")

    private suspend fun device(token: String?): Device? {
        if (unknown) return null
        val hash = credentialHash(token ?: return null)
        val device = devices.firstOrNull { it.hash == hash } ?: return null
        if (device.gone) throw Refused(401, "device_removed")
        device.seen = now()
        return device
    }

    private fun session(token: String?) {
        if (token !in sessions) throw Refused(401, "unauthenticated")
    }

    private suspend fun member(token: String?): Device = device(token) ?: throw Refused(401, "unauthenticated")

    private suspend fun approver(token: String?): Device = member(token).also { if (list?.device(it.keyId)?.mayApprove != true) throw Refused(403, "forbidden") }

    private suspend fun anybody(token: String?) {
        if (token !in sessions && computers.none { it.credential == token } && device(token) == null) throw Refused(401, "unauthenticated")
    }

    private fun changes(body: Body) = body is Body.Host || body is Body.Right || body is Body.RemoveDevice || body is Body.RemoveHost || body is Body.Recovery

    private fun recovers(body: Body) = body is Body.Recover || body is Body.Host || body is Body.RemoveHost

    private fun offered(offer: Offer, body: Body) = body is Body.Device && body.device == offer.device || body is Body.Host && body.host.copy(epoch = 0) == offer.host?.copy(epoch = 0) || body is Body.RemoveHost

    private fun head() = list?.let { of("id" to it.id, "head" to it.head, "count" to it.size) }

    /** Every computer, and every app without one (§18.4). */
    private fun installations(list: TrustList) = list.hosts.size + list.devices.count { device -> list.hosts.none { it.record.app == device.id } }

    /** Which app each computer vouched for (§18.5). */
    val vouched = mutableMapOf<String, String>()

    /** Why entries are refused, whatever they say. */
    var refuseWith: String? = null

    /** All or none, with the limit where one is added. */
    private suspend fun add(given: List<String>, allowed: (Body) -> Boolean, signer: String?, signed: Boolean = true): TrustList {
        var held = list ?: throw Refused(409, "list_moved")
        for (text in given) {
            val bytes = text.fromBase64Url()
            val entry = readEntry(if (signed) bytes else bytes + ByteArray(64)).entry
            if (!signed) checked += text else if (bytes.copyOf(bytes.size - 64).toBase64Url() !in checked) unchecked += entry.body
            if (!allowed(entry.body)) throw Refused(400, "entry_not_here")
            if (signer != null && entry.signer != signer) throw Refused(400, "entry_refused")
            if (entry.previous != held.head) throw Refused(409, "list_moved", of("list" to head()))
            val after = if (signed) held.add(bytes) else held.propose(entry)
            refuseWith?.let { throw Refused(400, "entry_refused", of("reason" to it)) }
            (entry.body as? Body.Host)?.host?.takeIf { it.app != null && held.host(it.computerId) != null }?.let {
                if (vouched[it.computerId] != it.app) throw Refused(400, "entry_refused", of("reason" to "computer_did_not_agree"))
                if (signed) vouched -= it.computerId
            }
            held = after
        }
        // Counted for all of them together, so one can go and another come in one step.
        val before = installations(checkNotNull(list))
        if (installations(held) > before && installations(held) > maxDevices) throw Refused(403, "plan_limit_exceeded", of("resource" to "device", "limit" to maxDevices, "current" to before))
        if (!signed) return held
        entries += given
        list = held
        for (computer in computers) if (held.host(computer.id) != null) computer.waiting = false
        computers.removeAll { it.id in held.removedHosts }
        for (device in devices) if (!device.before && held.device(device.keyId) == null) device.gone = true
        // One device removed another: only the sessions stay that a device came in with (§18.1). Apps have ended
        // theirs by then, so that is the one of whoever comes in now.
        val removed = given.map { readEntry(it.fromBase64Url()).entry.body }.any { it is Body.RemoveDevice && it.device != signer || it is Body.Device && it.replaces != null && it.replaces != signer }
        if (removed && signer != null) sessions.retainAll(setOfNotNull(approval?.takeIf { it.state == "confirmed" }?.by))
        return held
    }

    /** A list that is begun says when, and that has to be about now (PROTOCOL.md §18.4). */
    private suspend fun aboutNow(entry: String) {
        if (readEntry(entry.fromBase64Url()).entry.at !in now() - 7 * 86_400_000L..now() + 86_400_000L) throw Refused(400, "entry_refused", of("reason" to "clock"))
    }

    private fun begin(entry: String, made: TrustList, hash: String): Device {
        list = made
        entries = mutableListOf(entry)
        return join(made.devices.single().id, made.devices.single().record.name, hash)
    }

    private fun join(keyId: String, name: String, hash: String) = Device("device-${++next}", keyId, name, hash, seen = now()).also { devices += it }

    fun register(name: String, key: String, serverId: String? = null) = Host("computer-${++next}", name, key, "zhc_${next}", serverId).also { computers += it }

    /** A week later. */
    suspend fun restartNow() = lock.withLock {
        val (_, entry, hash) = checkNotNull(restart)
        restart = null
        devices.forEach { it.gone = true }
        computers.forEach { it.waiting = true; it.rejoin = true }
        approval = null
        begin(entry, TrustList.start(entry.fromBase64Url()), hash)
    }

    /** Approves the request with an entry somebody else signed, as only a service that lies does. */
    suspend fun force(entry: ByteArray, name: String) = lock.withLock {
        val request = checkNotNull(approval)
        list = checkNotNull(list).add(entry).also { request.device = join(it.devices.last().id, name, checkNotNull(request.hash)) }
        entries += entry.toBase64Url()
        request.state = "approved"
    }

    /** Puts an entry into the list that nobody asked for. */
    suspend fun put(entry: ByteArray) = lock.withLock {
        list = checkNotNull(list).add(entry)
        entries += entry.toBase64Url()
    }

    private fun view(it: Approval, mine: Boolean) = of(
        "id" to it.id, "state" to it.state, "kind" to it.kind, "expires_at" to now() + 600_000, "name" to it.name, "platform" to it.platform, "commitment" to it.commitment,
        "list_id" to it.listId, "head" to it.head, "approver" to it.approver?.keyId, "approver_name" to it.approver?.name,
        *(if (mine) arrayOf("random" to it.random, "computer_id" to it.computer) else arrayOf("approver_random" to it.random, "offer" to it.offer, "random" to it.theirs)),
    )

    private suspend fun answer(path: String, token: String?, body: JsonObject, after: Int?, waiting: Boolean): JsonObject {
        val now = now()
        approval?.let { request ->
            if (path.startsWith("GET /v1/approvals/mine") || "/approvals/mine/" in path || path == "DELETE /v1/approvals/mine") {
                if (ticketUnknown || token != request.ticket) throw Refused(401, "unauthenticated")
                when (path) {
                    "POST /v1/approvals/mine/reveal" -> {
                        if (request.state != "opened") throw Refused(409, "approval_state")
                        if (commitment(body.word("offer").fromBase64Url(), body.word("random").fromBase64Url()) != request.commitment) {
                            request.state = "cancelled"
                            throw Refused(400, "commitment_mismatch")
                        }
                        val offered = Offer.parse(body.word("offer").fromBase64Url())
                        val named = if (request.kind == "device") offered.device?.let { it.name to it.platform } else offered.host?.let { it.name to it.platform }
                        if (named != (request.name to request.platform)) throw Refused(400, "entry_refused", of("reason" to "offer_mismatch"))
                        request.offer = body.word("offer")
                        request.theirs = body.word("random")
                        request.hash = (body["credential_hash"] as? JsonPrimitive)?.content
                        request.state = "revealed"
                    }
                    "POST /v1/approvals/mine/confirm" -> if (request.state != "revealed") throw Refused(409, "approval_state") else request.state = "confirmed"
                    "DELETE /v1/approvals/mine" -> request.state = "cancelled"
                }
                return of("approval" to view(request, mine = true))
            }
        }
        if (path.startsWith("POST /v1/approvals/")) {
            val (id, what) = path.removePrefix("POST /v1/approvals/").split('/')
            if (id == "mine") throw Refused(401, "unauthenticated")
            val device = approver(token)
            val request = approval?.takeIf { it.id == id } ?: throw Refused(404, "approval_not_found")
            when (what) {
                "open" -> {
                    if (request.approver != null && request.approver != device) throw Refused(409, "approval_taken")
                    if (request.state != "waiting") throw Refused(409, "approval_state")
                    request.state = "opened"
                    request.random = body.word("random")
                    request.listId = body.word("list_id")
                    request.head = body.word("head")
                    request.approver = device
                }
                "refuse" -> {
                    if (request.state == "cancelled") throw Refused(409, "approval_state")
                    request.state = "refused"
                    sessions -= request.by
                }
                "approve" -> {
                    if (request.state != "confirmed") throw Refused(409, "not_confirmed")
                    val given = body.getValue("entries").jsonArray.map { it.jsonPrimitive.content }
                    val offer = Offer.parse(checkNotNull(request.offer).fromBase64Url())
                    add(given, { offered(offer, it) }, device.keyId)
                    request.hash?.let { hash -> request.device = join(keyId(java.util.HexFormat.of().parseHex(offer.device!!.signKey)), offer.device.name, hash) }
                    request.computer = offer.host?.computerId
                    request.state = "approved"
                    return of("list" to head())
                }
            }
            return of("approval" to view(request, mine = false))
        }
        if (path.endsWith("/push-subscription")) return of("device_id" to member(token).id)
        if (path.endsWith("/access-pass")) {
            val device = member(token)
            if (body.word("device_id") != device.id) throw Refused(404, "device_not_found")
            val computer = computers.firstOrNull { it.id == path.split('/')[3] } ?: throw Refused(404, "computer_not_found")
            return of("token" to "pass-${++next}", "expires_at" to now, "computer_id" to computer.id, "computer_public_key" to "somebody else's", "device_id" to device.id)
        }
        if (path.startsWith("DELETE /v1/devices/") && path != "DELETE /v1/devices/me") {
            session(token)
            devices.removeAll { it.id == path.substringAfterLast('/') && it.before }
            return of("removed" to true)
        }
        if (path.startsWith("DELETE /v1/computers/")) {
            val id = path.substringAfterLast('/')
            if (id != "me") if (list == null) session(token) else approver(token)
            if (!computers.removeAll { (it.waiting || list == null) && if (id == "me") it.credential == token else it.id == id }) throw Refused(404, "computer_not_found")
            return of("removed" to true)
        }
        return when (path) {
            "POST /v1/trust/check" -> {
                val given = body.getValue("payloads").jsonArray.map { it.jsonPrimitive.content }
                when (body.word("for")) {
                    "entries" -> add(given, ::changes, member(token).keyId, signed = false)
                    "approve" -> {
                        val request = approval?.takeIf { it.id == body.word("approval_id") } ?: throw Refused(404, "approval_not_found")
                        if (request.state != "confirmed") throw Refused(409, "not_confirmed")
                        add(given, { offered(Offer.parse(checkNotNull(request.offer).fromBase64Url()), it) }, approver(token).keyId, signed = false)
                    }
                    "recover" -> {
                        session(token)
                        add(given, ::recovers, null, signed = false)
                    }
                    "close" -> {
                        if (body.word("session_token") !in sessions) throw Refused(403, "fresh_session_needed")
                        add(given, { it is Body.Close }, approver(token).keyId, signed = false)
                    }
                    else -> throw Refused(400, "invalid_request")
                }
                of("ok" to true)
            }
            "GET /v1/sign-in-options" -> of("password" to true, "google" to google, "email_codes" to true)
            "POST /api/auth/sign-up/email" -> {
                if (email != null) throw Refused(422, "USER_ALREADY_EXISTS")
                email = body.word("email")
                password = body.word("password")
                of("token" to session(), "user" to of("email" to email))
            }
            "POST /api/auth/sign-in/email" -> {
                if (body.word("email") != email || body.word("password") != password) throw Refused(401, "INVALID_EMAIL_OR_PASSWORD")
                of("token" to session(), "user" to of("email" to email))
            }
            "POST /api/auth/sign-out" -> of("success" to sessions.remove(token))
            "POST /api/auth/change-password" -> {
                session(token)
                if (body.word("currentPassword") != password) throw Refused(400, "INVALID_PASSWORD")
                password = body.word("newPassword")
                restart = null
                of("ok" to true)
            }
            "POST /v1/sign-in/exchange" -> {
                if (body.word("code") != "good") throw Refused(400, "invalid_code")
                of("token" to session(), "user" to of("id" to accountId, "email" to email, "email_confirmed" to confirmed))
            }
            "POST /v1/me/email/code", "POST /v1/me/code" -> {
                session(token)
                of("sent" to true)
            }
            "POST /v1/me/email/confirm" -> {
                session(token)
                if (body.word("code") != "123456") throw Refused(400, "invalid_code")
                confirmed = true
                of("email_confirmed" to true)
            }
            "POST /v1/password/code" -> of("sent" to true, "request" to "request-${++next}".also { resets += it })
            "POST /v1/password/reset" -> {
                if (body.word("code") != "12345678") throw Refused(400, "invalid_code")
                if (body.word("request") !in resets) throw Refused(400, "invalid_code")
                password = body.word("password")
                sessions.clear()
                restart = null
                deletion = null
                val gone = computers.size.takeIf { !confirmed && list == null } ?: 0
                if (gone > 0) computers.clear()
                confirmed = true
                of("reset" to true, "cleared" to of("computers" to gone, "devices" to 0))
            }
            "GET /v1/me" -> {
                if (token !in sessions) member(token)
                of(
                    "user" to of("id" to accountId, "email" to email, "email_confirmed" to confirmed),
                    "plan" to of("id" to "free", "max_devices" to maxDevices, "max_trusted" to 3),
                    "usage" to of("devices" to (list?.let(::installations) ?: 0), "trusted" to (list?.trusted ?: 0)),
                )
            }
            "GET /v1/me/marketing", "PUT /v1/me/marketing", "POST /v1/me/marketing/resend" -> {
                if (token !in sessions) member(token)
                val on = (body["opt_in"] as? JsonPrimitive)?.content
                val again = path.startsWith("POST")
                if (again && news != "pending") throw Refused(409, "not_pending")
                if (again && newsEmail == "limited") throw Refused(429, "rate_limited")
                val due = again || on == "true" && news == "off"
                if (on == "false") news = "off" else if (due) news = "pending"
                of("marketing" to of("status" to news, "changed_at" to now, "can_send" to (newsEmail != "unavailable")), "confirmation" to newsEmail.takeIf { due })
            }
            "GET /v1/trust" -> {
                if (deleted) throw Refused(410, "account_closed", of("entries" to entries.drop((after ?: -1) + 1), "more" to false))
                anybody(token)
                of(
                    "list" to head(), "entries" to entries.drop((after ?: -1) + 1).take(200), "more" to (entries.size - (after ?: -1) - 1 > 200), "account_id" to accountId,
                    "restart" to restart?.let { of("at" to it.first, "asked_at" to now, "device_name" to null) }, "deletion" to deletion?.let { of("at" to it, "asked_at" to now, "device_name" to null) },
                )
            }
            "POST /v1/trust/start" -> {
                session(token)
                if (!confirmed) throw Refused(403, "email_not_confirmed")
                val entry = body.word("entry")
                val hash = body.word("credential_hash")
                if (list != null) {
                    if (entries.first() != entry) throw Refused(409, "list_exists")
                    return of("device" to null, "list" to head())
                }
                aboutNow(entry)
                if (computers.any { !it.waiting } && computers.none { it.credential == (body["computer_credential"] as? JsonPrimitive)?.content }) throw Refused(403, "computer_credential_needed")
                begin(entry, TrustList.start(entry.fromBase64Url()), hash)
                of("device" to of("id" to devices.last().id), "list" to head())
            }
            "POST /v1/trust/entries" -> {
                val device = member(token)
                add(body.getValue("entries").jsonArray.map { it.jsonPrimitive.content }, ::changes, device.keyId)
                of("list" to head())
            }
            "POST /v1/trust/recover" -> {
                session(token)
                val held = add(body.getValue("entries").jsonArray.map { it.jsonPrimitive.content }, ::recovers, null)
                val made = join(held.devices.last().id, held.devices.last().record.name, body.word("credential_hash"))
                of("device" to of("id" to made.id), "list" to head())
            }
            "POST /v1/trust/restart" -> {
                session(token)
                if (body.word("code") != "12345678") throw Refused(400, "invalid_code")
                if (restart != null) throw Refused(409, "restart_waiting")
                aboutNow(body.word("entry"))
                val waits = Triple(now + 7 * 86_400_000L, body.word("entry"), body.word("credential_hash"))
                if (devices.any { !it.gone && (it.seen ?: 0) > now - 30 * 86_400_000L }) {
                    restart = waits
                    of("restart" to of("at" to waits.first))
                } else {
                    devices.forEach { it.gone = true }
                    begin(waits.second, TrustList.start(waits.second.fromBase64Url()), waits.third)
                    of("restart" to null)
                }
            }
            "DELETE /v1/trust/restart" -> {
                if (token !in sessions) approver(token)
                of("cancelled" to (restart != null)).also { restart = null }
            }
            "GET /v1/devices" -> {
                if (token !in sessions) member(token)
                of("devices" to devices.filter { !it.gone }.map { of("id" to it.id, "key_id" to it.keyId.takeIf { _ -> !it.before }, "name" to it.name, "public_key" to it.keyId, "last_seen_at" to it.seen, "from_before" to it.before) })
            }
            "DELETE /v1/devices/me" -> {
                val device = member(token)
                if (list?.device(device.keyId)?.mayApprove != true || list?.trusted != 1) throw Refused(409, "entry_needed")
                device.gone = true
                of("removed" to true)
            }
            "GET /v1/computers/me" -> of("computer" to (computers.firstOrNull { it.credential == token } ?: throw Refused(401, "unauthenticated")).let { of("id" to it.id, "name" to it.name) })
            "GET /v1/computers" -> {
                if (token !in sessions) member(token)
                if (waiting) approver(token)
                of("computers" to computers.filter { it.waiting == waiting }.map { of("id" to it.id, "name" to it.name, "online" to online, "last_seen_at" to now - 60_000, "state" to if (it.rejoin) "rejoin" else if (it.waiting) "waiting" else "active") })
            }
            "POST /v1/computers" -> {
                if (token !in sessions) member(token)
                val made = register(body.word("name"), body.word("public_key"), body.word("server_id")).also { it.waiting = list != null }
                of("computer" to of("id" to made.id, "name" to made.name), "credential" to made.credential)
            }
            "POST /v1/approvals" -> {
                anybody(token)
                if (approval?.let { it.by != token && it.state in OPEN } == true) throw Refused(409, "approval_waiting", of("expires_at" to now))
                val made = Approval("approval-${++next}", "zhr_$next", body.word("commitment"), body.word("kind"), body.word("name"), body.word("platform"), token!!)
                approval = made
                of("approval" to of("id" to made.id, "expires_at" to now + 600_000), "ticket" to made.ticket)
            }
            "GET /v1/approvals" -> {
                approver(token)
                of("approval" to approval?.takeIf { it.state in OPEN }?.let { view(it, mine = false) })
            }
            "GET /v1/account/changes" -> {
                member(token)
                of("head" to list?.head, "approval" to approval?.id?.takeIf { approval?.state in OPEN }, "restart" to (restart != null), "deletion" to (deletion != null))
            }
            "DELETE /v1/me" -> {
                val device = approver(token)
                if (body.word("session_token") !in sessions) throw Refused(403, "fresh_session_needed")
                add(listOf(body.word("entry")), { it is Body.Close }, device.keyId)
                deleted = true
                of("deleted" to true)
            }
            "POST /v1/me/deletion" -> {
                session(token)
                if (body.word("code") != "12345678") throw Refused(400, "invalid_code")
                deletion = now + 7 * 86_400_000L
                of("deletion" to of("at" to deletion))
            }
            "DELETE /v1/me/deletion" -> of("cancelled" to (deletion != null)).also { deletion = null }
            else -> throw Refused(404, "not_found")
        }
    }
}

/** A computer that checks a device as §17.6 says, with a copy of the list of its own. */
internal class StandInHost(private val service: StandInConnect, val id: String, val key: ByteArray, var held: TrustList, private val answers: Map<String, String>) {
    /** Whether the service tells it what is new. */
    var hears = true
    val hellos = mutableListOf<Hello>()

    /** Every connection there was, with what was asked on it. */
    val opened = java.util.concurrent.CopyOnWriteArrayList<TableComputer>()

    /** How many entries each `trust.follow` had. */
    val told = mutableListOf<Int>()

    suspend fun open(agreeKey: ByteArray, computerKey: ByteArray, hello: Hello): MessageChannel {
        hellos += hello
        val why = refusal(agreeKey, computerKey, hello)
        // A connection of its own each time, as a real one is.
        val computer = TableComputer(answers).also(opened::add)
        return if (why == null) object : MessageChannel by computer {
            override suspend fun send(text: String) {
                val request = Json.parseToJsonElement(text).jsonObject
                if (request["method"] == JsonPrimitive("trust.follow")) {
                    val entries = request.getValue("params").jsonObject.getValue("entries").jsonArray.map { it.jsonPrimitive.content }
                    told += entries.size
                    held = held.follow(entries.map { it.fromBase64Url() })
                }
                computer.send(text)
            }
        } else object : MessageChannel {
            override suspend fun send(text: String) = Unit
            override suspend fun receive(onMessage: suspend (String) -> Unit) = why
            override suspend fun close() = Unit
        }
    }

    private suspend fun refusal(agreeKey: ByteArray, computerKey: ByteArray, hello: Hello): ChannelClosed? {
        if (!computerKey.contentEquals(key)) return ChannelClosed(4400, "decryption_failed")
        fun known() = held.devices.any { it.record.agreeKey == agreeKey.toHex() }
        fun current() = hello.head?.let(held::knows) == true
        if (!current() || !known()) {
            val more = hello.entries ?: if (hears) service.entries.toList() else emptyList()
            held = try {
                held.follow(more.map { it.fromBase64Url() })
            } catch (_: TrustException) {
                held
            }
        }
        return if (hello.entries == null && (!current() || !known())) ChannelClosed(4401, "trust_behind") else if (!known()) ChannelClosed(4401, "device_not_approved") else null
    }
}

/** The computers there are, reached without a relay. */
internal class Computers(private val service: StandInConnect) : Relay {
    val hosts = mutableListOf<StandInHost>()

    override suspend fun open(token: String, deviceId: String, computerId: String, key: app.zerohead.mobile.crypto.AgreementKey, computerKey: ByteArray, hello: Hello): MessageChannel =
        checkNotNull(hosts.firstOrNull { it.id == computerId }) { "no such computer" }.open(key.publicKey, computerKey, hello)

    /** A computer whose zerohead was added by [member], as `zerohead sign-in` does it. */
    suspend fun add(member: Member, name: String, answers: Map<String, String>): StandInHost {
        val key = Crypto.ephemeralKey().publicKey
        val registered = service.register(name, key.toBase64Url(), "server-${service.computers.size}")
        val host = HostRecord(checkNotNull(registered.serverId), key.toHex(), registered.id, 1, name, "linux", null)
        member.change("Add") { list -> if (list.host(registered.id) == null) listOf(Body.Host(host)) else emptyList() }
        return StandInHost(service, registered.id, key, member.state.value.list, answers).also { hosts += it }
    }
}

/** The zerohead beside an app, which knows only what it is told. */
internal class StandInBeside(val server: String, val name: String, val service: StandInConnect) : ServerBeside {
    val key = P256.publicKey(ByteArray(32) { 1 }.also { bytes -> server.encodeToByteArray().copyInto(bytes, 1) })
    var computerId: String? = null
    override suspend fun serverId() = server
        override suspend fun offer(service: String, app: String?, anew: Boolean): HostOffer {
        val id = computerId
        if (id != null && app != null) this.service.vouched[id] = app
        return HostOffer(server, key, 1, name, "windows", id)
    }
    var trusted: Pair<String, String>? = null

    /** It is off. */
    var off = false
    override suspend fun trust(accountId: String, listId: String) {
        if (off) throw LostError("zerohead on this computer does not answer.", mayBeSaved = false)
        trusted = accountId to listId
    }
    override suspend fun attach(service: String, accountId: String, email: String, computerId: String, credential: String, entries: List<String>) {
        this.computerId = computerId
    }
    override suspend fun ownPlace(accountId: String, listId: String) = computerId?.let { OwnPlace(it, server) }
    override suspend fun detach(stopAgents: Boolean) = Unit
    override suspend fun withdraw(service: String, anew: Boolean) = Unit
}
