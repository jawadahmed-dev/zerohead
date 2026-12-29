package app.zerohead.mobile.connect

import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.trust.Hex
import app.zerohead.mobile.trust.toHex
import dev.whyoleg.cryptography.random.CryptographyRandom
import io.ktor.http.HttpMethod
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Which ways in this service has (PROTOCOL.md §16). */
@Serializable
data class SignInOptions(val password: Boolean = true, val google: Boolean = false, @SerialName("email_codes") val emailCodes: Boolean = true)

/** Somebody who has signed in: enough to be let in and to change the account, and for nothing else. */
@Serializable
data class AccountSession(val token: String, val email: String, val google: Boolean = false) {
    // A credential never gets into a log or a crash report, here and below.
    override fun toString() = "AccountSession(google=$google)"
}

@Serializable
data class AccountUser(val email: String, @SerialName("email_confirmed") val emailConfirmed: Boolean = false)

@Serializable
data class AccountPlan(@SerialName("max_devices") val maxDevices: Int = 1, @SerialName("max_trusted") val maxTrusted: Int = 3)

@Serializable
data class AccountUsage(val devices: Int = 0, val trusted: Int = 0)

@Serializable
data class AccountMe(val user: AccountUser, val plan: AccountPlan = AccountPlan(), val usage: AccountUsage = AccountUsage()) {
    /** One more would be too many, so a new one takes the place of another. */
    val full: Boolean get() = usage.devices >= plan.maxDevices
}

@Serializable
data class ListHead(val id: Hex, val head: Hex, val count: Int)

/** Something that happens at [at] unless somebody stops it. */
@Serializable
data class Waiting(val at: Long, @SerialName("asked_at") val askedAt: Long? = null, @SerialName("device_name") val deviceName: String? = null)

@Serializable
data class ListPage(
    val list: ListHead? = null,
    val entries: List<String> = emptyList(),
    val more: Boolean = false,
    @SerialName("account_id") val accountId: String,
    val restart: Waiting? = null,
    val deletion: Waiting? = null,
)

/** A device as the service knows it. What it may do is only for the list to say. */
@Serializable
data class ServiceDevice(
    val id: String,
    val name: String,
    @SerialName("key_id") val keyId: Hex? = null,
    @SerialName("last_seen_at") val lastSeenAt: Long? = null,
    @SerialName("from_before") val fromBefore: Boolean = false,
)

/** A request to be let in, as either side sees it. What is not known yet is null. */
@Serializable
data class ApprovalView(
    val id: String,
    val state: String,
    val kind: String = "device",
    @SerialName("expires_at") val expiresAt: Long,
    val name: String? = null,
    val platform: String? = null,
    val commitment: Hex? = null,
    /** To the one that asks this is the approver's random value, and to the approver the other's. */
    val random: String? = null,
    @SerialName("approver_random") val approverRandom: String? = null,
    @SerialName("list_id") val listId: Hex? = null,
    val head: Hex? = null,
    val approver: Hex? = null,
    @SerialName("approver_name") val approverName: String? = null,
    val offer: String? = null,
    @SerialName("computer_id") val computerId: String? = null,
)

@Serializable
data class AskedApproval(val id: String, val expiresAt: Long, val ticket: String) {
    override fun toString() = "AskedApproval($id)"
}

/** The account's own choice about news by email: `off`, `pending` until the address confirmed it, or `on`. */
@Serializable
data class News(val status: String, @SerialName("can_send") val canSend: Boolean = false)

/** [confirmation] is what became of the email that asks to confirm, or null when none was due. */
@Serializable
data class NewsAnswer(val marketing: News, val confirmation: String? = null)

@Serializable
data class AccountChanges(val head: Hex? = null, val approval: String? = null, val restart: Boolean = false, val deletion: Boolean = false)

/** A computer as it was registered. Its credential is for the zerohead on it and is said once. */
data class RegisteredComputer(val id: String, val credential: String) {
    override fun toString() = "RegisteredComputer($id)"
}

/** The credential of a device, which it makes itself (PROTOCOL.md §18.1). */
internal fun newCredential(): String = "zhd_" + CryptographyRandom.nextBytes(32).toBase64Url()

internal suspend fun credentialHash(credential: String): Hex = Crypto.sha256(credential.encodeToByteArray()).toHex()

/**
 * The account part of the Connect service (PROTOCOL.md §15, §16 and §18). It asks and reads and
 * decides nothing: what the list says is for `account/` to check. A [AccountSession] signs in and
 * changes the account, and everything else is asked with the device's own credential.
 */
class AccountService(private val http: ConnectHttp) {
    private val json = ConnectJson
    val address: String get() = http.base

    // Signing in (§3.1, §15, §16)

    /** A service from before §16 has a password and nothing else. */
    suspend fun options(): SignInOptions = try {
        get("/v1/sign-in-options", null).read()
    } catch (error: ServiceError) {
        if (error.status != 404) throw error
        SignInOptions()
    }

    suspend fun signUp(email: String, password: String): AccountSession = session("/api/auth/sign-up/email", email) {
        put("password", password)
        // The service wants a name, and the app has no use for one.
        put("name", email.trim().substringBefore('@').ifEmpty { "zerohead" })
    }

    suspend fun signIn(email: String, password: String): AccountSession = session("/api/auth/sign-in/email", email) { put("password", password) }

    private suspend fun session(path: String, email: String, more: JsonObjectBuilder.() -> Unit): AccountSession {
        val response = http.send(HttpMethod.Post, path, null, buildJsonObject {
            put("email", email.trim())
            more()
        })
        val answer = http.parse(response) as? JsonObject
        val token = response.headers["set-auth-token"] ?: answer?.text("token")
        if (token.isNullOrEmpty()) throw ServiceError(response.status.value, "invalid_response", "The service gave no session.")
        return AccountSession(token, (answer?.get("user") as? JsonObject)?.text("email") ?: email.trim())
    }

    suspend fun exchange(code: String, verifier: String): AccountSession {
        val answer = post("/v1/sign-in/exchange", null) {
            put("code", code)
            put("verifier", verifier)
        }.jsonObject
        return AccountSession(answer.getValue("token").read(), answer.getValue("user").read<AccountUser>().email, google = true)
    }

    suspend fun signOut(session: AccountSession) {
        post("/api/auth/sign-out", session.token)
    }

    /** [token] is a session's or a device's. */
    suspend fun me(token: String): AccountMe = get("/v1/me", token).read()

    // News by email (§13.2)

    suspend fun news(credential: String): News = get("/v1/me/marketing", credential).jsonObject.getValue("marketing").read()

    suspend fun setNews(credential: String, on: Boolean): NewsAnswer =
        ask(HttpMethod.Put, "/v1/me/marketing", credential, buildJsonObject { put("opt_in", on) }).read()

    suspend fun resendNews(credential: String): NewsAnswer = post("/v1/me/marketing/resend", credential).read()

    suspend fun sendEmailCode(session: AccountSession) {
        post("/v1/me/email/code", session.token)
    }

    suspend fun confirmEmail(session: AccountSession, code: String) {
        post("/v1/me/email/confirm", session.token) { put("code", code) }
    }

    /** Gives what the reset has to say again. It is only for the screen that asked. [token] is this device's, when it is in the account. */
    suspend fun sendPasswordCode(email: String, token: String? = null): String =
        post("/v1/password/code", token) { put("email", email.trim()) }.jsonObject.getValue("request").read()

    /** Whether computers were unlinked with it, which happens to an account whose address was never confirmed. */
    suspend fun resetPassword(email: String, code: String, password: String, request: String): Boolean {
        val cleared = post("/v1/password/reset", null) {
            put("email", email.trim())
            put("code", code)
            put("password", password)
            put("request", request)
        }.jsonObject["cleared"] as? JsonObject
        return cleared != null && listOf("computers", "devices").any { ((cleared[it] as? JsonPrimitive)?.intOrNull ?: 0) > 0 }
    }

    /** Ends every other session of the account. Devices are not touched. */
    suspend fun changePassword(session: AccountSession, current: String, new: String) {
        post("/api/auth/change-password", session.token) {
            put("currentPassword", current)
            put("newPassword", new)
            put("revokeOtherSessions", true)
        }
    }

    // The list (§18.2 to §18.4)

    suspend fun list(token: String, after: Int? = null): ListPage = get("/v1/trust" + if (after == null) "" else "?after=$after", token).read()

    suspend fun start(session: AccountSession, entry: ByteArray, credential: String, computerCredential: String? = null) {
        val hash = credentialHash(credential)
        post("/v1/trust/start", session.token) {
            put("entry", entry.toBase64Url())
            put("credential_hash", hash)
            computerCredential?.let { put("computer_credential", it) }
        }
    }

    suspend fun addEntries(credential: String, entries: List<ByteArray>): ListHead =
        post("/v1/trust/entries", credential) { entries(entries) }.jsonObject.getValue("list").read()

    /**
     * Whether the service would take what is about to be signed (§18.4). Nothing is stored. [payloads] are
     * the entries without their signatures, and [token] is the one the change itself is sent with.
     */
    suspend fun check(token: String, way: String, payloads: List<ByteArray>, approvalId: String? = null, session: String? = null, credential: String? = null) {
        val hash = credential?.let { credentialHash(it) }
        post("/v1/trust/check", token) {
            put("for", way)
            putJsonArray("payloads") { payloads.forEach { add(it.toBase64Url()) } }
            approvalId?.let { put("approval_id", it) }
            session?.let { put("session_token", it) }
            hash?.let { put("credential_hash", it) }
        }
    }

    suspend fun devices(credential: String): List<ServiceDevice> = get("/v1/devices", credential).jsonObject.getValue("devices").read()

    suspend fun computers(token: String): List<ConnectComputer> = get("/v1/computers", token).jsonObject.getValue("computers").read()

    /** Ends this device's credential without an entry. Only for the last device that may approve. */
    suspend fun leave(credential: String) {
        ask(HttpMethod.Delete, "/v1/devices/me", credential)
    }

    /** A device from before there was a list. One that is in it goes only with an entry. */
    suspend fun removeDevice(session: AccountSession, deviceId: String) {
        ask(HttpMethod.Delete, "/v1/devices/${deviceId.encodeURLPathPart()}", session.token)
    }

    suspend fun registerComputer(token: String, serverId: String, hostKey: ByteArray, name: String): RegisteredComputer {
        val answer = post("/v1/computers", token) {
            put("name", name)
            put("public_key", hostKey.toBase64Url())
            put("server_id", serverId)
        }.jsonObject
        return RegisteredComputer(answer.getValue("computer").jsonObject.getValue("id").read(), answer.getValue("credential").read())
    }

    /** Computers that wait to be approved, or are left over from a list before. Only a device that may approve sees them. */
    suspend fun waitingComputers(credential: String): List<ConnectComputer> = get("/v1/computers?waiting=1", credential).jsonObject.getValue("computers").read()

    /** One of those. Before there is a list a session may do it too, with any computer. */
    suspend fun discardComputer(token: String, id: String) {
        ask(HttpMethod.Delete, "/v1/computers/${id.encodeURLPathPart()}", token)
    }

    /** With the credential of a computer that was registered here and is not wanted after all. */
    suspend fun discardComputer(computerCredential: String) {
        ask(HttpMethod.Delete, "/v1/computers/me", computerCredential)
    }

    /** Which computer a credential of its own is for. */
    suspend fun ownComputer(computerCredential: String): ConnectComputer = get("/v1/computers/me", computerCredential).jsonObject.getValue("computer").read()

    internal suspend fun accessPass(credential: String, deviceId: String, computerId: String): String =
        post("/v1/computers/${computerId.encodeURLPathPart()}/access-pass", credential) { put("device_id", deviceId) }.jsonObject.getValue("token").read()

    // Being let in (§18.5)

    suspend fun askApproval(token: String, commitment: Hex, kind: String, name: String, platform: String): AskedApproval {
        val answer = post("/v1/approvals", token) {
            put("commitment", commitment)
            put("kind", kind)
            put("name", name)
            put("platform", platform)
        }.jsonObject
        val approval = answer.getValue("approval").jsonObject
        return AskedApproval(approval.getValue("id").read(), approval.getValue("expires_at").read(), answer.getValue("ticket").read())
    }

    suspend fun myApproval(ticket: String): ApprovalView = get("/v1/approvals/mine", ticket).approval()

    suspend fun reveal(ticket: String, offer: ByteArray, random: ByteArray, credential: String?) {
        val hash = credential?.let { credentialHash(it) }
        post("/v1/approvals/mine/reveal", ticket) {
            put("offer", offer.toBase64Url())
            put("random", random.toBase64Url())
            hash?.let { put("credential_hash", it) }
        }
    }

    suspend fun confirm(ticket: String) {
        post("/v1/approvals/mine/confirm", ticket)
    }

    suspend fun giveUp(ticket: String) {
        ask(HttpMethod.Delete, "/v1/approvals/mine", ticket)
    }

    suspend fun approval(credential: String): ApprovalView? =
        get("/v1/approvals", credential).jsonObject["approval"]?.takeIf { it != JsonNull }?.read()

    suspend fun openApproval(credential: String, id: String, random: ByteArray, listId: Hex, head: Hex) {
        post("/v1/approvals/${id.encodeURLPathPart()}/open", credential) {
            put("random", random.toBase64Url())
            put("list_id", listId)
            put("head", head)
        }
    }

    suspend fun approve(credential: String, id: String, entries: List<ByteArray>): ListHead =
        post("/v1/approvals/${id.encodeURLPathPart()}/approve", credential) { entries(entries) }.jsonObject.getValue("list").read()

    suspend fun refuse(credential: String, id: String) {
        post("/v1/approvals/${id.encodeURLPathPart()}/refuse", credential)
    }

    // Getting back in, and deleting (§18.6, §18.7)

    /** [purpose] is `restart` or `delete`. The code is worth nothing for the other. */
    suspend fun sendCode(session: AccountSession, purpose: String) {
        post("/v1/me/code", session.token) { put("purpose", purpose) }
    }

    suspend fun recover(session: AccountSession, entries: List<ByteArray>, credential: String) {
        val hash = credentialHash(credential)
        post("/v1/trust/recover", session.token) {
            entries(entries)
            put("credential_hash", hash)
        }
    }

    /** When it happens. Null: it has. */
    suspend fun restart(session: AccountSession, code: String, entry: ByteArray, credential: String): Waiting? {
        val hash = credentialHash(credential)
        return post("/v1/trust/restart", session.token) {
            put("code", code)
            put("entry", entry.toBase64Url())
            put("credential_hash", hash)
        }.waiting("restart")
    }

    /** [token] is of a device that may approve, or the session that asked. False when none waits: it was stopped before, or it has happened. */
    suspend fun stopRestart(token: String): Boolean =
        (ask(HttpMethod.Delete, "/v1/trust/restart", token).jsonObject["cancelled"] as? JsonPrimitive)?.booleanOrNull == true

    suspend fun deleteAccount(credential: String, session: String, close: ByteArray) {
        ask(HttpMethod.Delete, "/v1/me", credential, buildJsonObject {
            put("session_token", session)
            put("entry", close.toBase64Url())
        })
    }

    /** Without a trusted device. When it happens, or null when it has. */
    suspend fun askDeletion(session: AccountSession, code: String): Waiting? =
        post("/v1/me/deletion", session.token) { put("code", code) }.waiting("deletion")

    suspend fun stopDeletion(token: String) {
        ask(HttpMethod.Delete, "/v1/me/deletion", token)
    }

    suspend fun changes(credential: String): AccountChanges = get("/v1/account/changes", credential).read()

    private fun JsonObjectBuilder.entries(entries: List<ByteArray>) {
        putJsonArray("entries") { entries.forEach { add(it.toBase64Url()) } }
    }

    private fun JsonElement.approval(): ApprovalView = jsonObject.getValue("approval").read()

    private fun JsonElement.waiting(name: String): Waiting? = jsonObject[name]?.takeIf { it != JsonNull }?.read()

    private inline fun <reified T> JsonElement.read(): T = json.decodeFromJsonElement(this)

    private suspend fun get(path: String, token: String?) = ask(HttpMethod.Get, path, token)

    private suspend fun post(path: String, token: String?, body: JsonObjectBuilder.() -> Unit = {}) = ask(HttpMethod.Post, path, token, buildJsonObject(body))

    private suspend fun ask(method: HttpMethod, path: String, token: String?, body: JsonElement? = null): JsonElement = http.parse(http.send(method, path, token, body))
}

private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

/** Bytes the service sent, or null when they are none. */
internal fun String.bytesOrNull(): ByteArray? = runCatching { fromBase64Url() }.getOrNull()
