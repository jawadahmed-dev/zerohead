package app.zerohead.mobile.account

import app.zerohead.mobile.connect.AccountSession
import app.zerohead.mobile.connect.ConnectJson
import app.zerohead.mobile.connect.bytesOrNull
import app.zerohead.mobile.crypto.SigningKey
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.keys
import app.zerohead.mobile.trust.DeviceRecord
import app.zerohead.mobile.trust.Hex
import app.zerohead.mobile.trust.TrustList
import app.zerohead.mobile.trust.readEntry
import app.zerohead.mobile.trust.toHex
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/*
 * What this device keeps of its account, in the platform's secret store. The two private keys are not
 * here: the platform has them. The recovery code is never kept anywhere.
 */

/** This device in an account with a trust list. [entries] is the whole list, as base64url. */
@Serializable
data class SavedMembership(
    /** The service's address. A list belongs to one. */
    val service: String,
    val accountId: String,
    val email: String,
    /** Signed in with Google here, so there may be no password. */
    val google: Boolean = false,
    /** The service's own name for this device. */
    val deviceId: String,
    val keyId: Hex,
    val credential: String,
    val entries: List<String>,
    val recovery: SavedRecovery? = null,
    /** The computer that was open last. */
    val computerId: String? = null,
    /** The service showed another list in the place of this one, and the person has not put it away. */
    val branch: Boolean = false,
    /** Entries this device signed and does not know the outcome of. Until then it signs nothing else. */
    val sent: SavedSent? = null,
    /**
     * Zeroheads on this computer that have not been told yet that they are in the list. One that is not in it was cut
     * short before its entry was signed ([Member.dropUnsigned]).
     */
    val attach: List<SavedAttach> = emptyList(),
    /** The keys are in [Platform.spareKeys]. */
    val spare: Boolean = false,
    /** Entries this device signed that were refused. They stay valid at their place, so they can still turn up. */
    val refused: List<SavedSent> = emptyList(),
    /** Those of them that are in the list all the same, until the person has read it. */
    val turnedUp: List<SavedSent> = emptyList(),
) {
    // Credentials never get into a log or a crash report, here and below.
    override fun toString() = "SavedMembership(service=$service, deviceId=$deviceId, entries=${entries.size})"
}

/** Signed entries on their way, with all that is needed to send the same bytes again (PROTOCOL.md §17.3). */
@Serializable
data class SavedSent(
    /** The place of the first one in the list. */
    val number: Int,
    val entries: List<String>,
    /** The request they approve. */
    val approvalId: String? = null,
    /** The session that deletes the account. */
    val session: String? = null,
    /** What to remember when they make a new recovery code. */
    val recovery: SavedRecovery? = null,
) {
    override fun toString() = "SavedSent(number=$number, entries=${entries.size})"
}

/** A computer's own credential, which the service says once. */
@Serializable
data class SavedAttach(
    val computerId: String,
    val credential: String,
    /**
     * What is on that computer was used with another account or list, and the person at it said that this one may
     * use it. The computer is told right before it is attached, and not when the person pressed.
     */
    val accepted: Boolean = false,
    /** It had this place before there were lists, so nobody gives it back. */
    val linked: Boolean = false,
) {
    override fun toString() = "SavedAttach($computerId)"
}

/** The recovery code that was made here. [key] is its public half, so another device's new code is noticed. */
@Serializable
data class SavedRecovery(val key: Hex, val madeAt: Long, val savedAt: Long? = null, val remindAt: Long = madeAt + REMIND_AFTER)

internal const val REMIND_AFTER = 7 * 86_400_000L

/** Somebody who has signed in and is not in the list yet. */
@Serializable
internal data class SavedEntering(
    val session: AccountSession,
    val begun: Begun? = null,
    val join: SavedJoin? = null,
    /** Its keys are in [Platform.spareKeys], because the others belong to what this device has now. */
    val spare: Boolean = false,
    /** Ways back in that were signed and refused, the newest last. The same bytes go first the next time. */
    val refused: List<Begun> = emptyList(),
    /** The key of this device that another device answered to. It is offered to nobody again. */
    val offered: Hex? = null,
) {
    /** Something may have come of it, so its keys are not given up for another sign-in. */
    val unfinished: Boolean get() = begun != null || join != null || refused.isNotEmpty()
}

/** A list, or a way back into one, that was sent. Its answer can be lost, so it is kept until it is known. */
@Serializable
internal data class Begun(
    val kind: Kind,
    val entries: List<String>,
    val credential: String,
    val keyId: Hex,
    val recoveryKey: Hex,
    /** Computers of lost devices that did not fit in, and whether their agents stop. */
    val computers: List<String> = emptyList(),
    val stopAgents: Boolean = true,
    /** Lost devices that were ticked after these entries had been signed. They go right afterwards. */
    val devices: List<Hex> = emptyList(),
    /** The credential of a computer from before, for the first list of an older account. */
    val proof: String? = null,
    /** When the list begins again. */
    val at: Long? = null,
    /** The recovery code was on the screen, and whether it was kept. */
    val shown: Boolean = false,
    val savedAt: Long? = null,
) {
    override fun toString() = "Begun($kind, entries=${entries.size})"

    enum class Kind { START, RECOVER, RESTART }
}

/**
 * A request to be let in, once **They match** was pressed here. Before that nothing of it is kept: an app
 * that was closed while the number was still to be compared begins a new request (PROTOCOL.md §17.5).
 */
@Serializable
internal data class SavedJoin(
    val ticket: String,
    val offer: String,
    val number: String,
    val expiresAt: Long,
    /** Of this device, which it makes itself. Null for an app that only adds its computer. */
    val credential: String? = null,
    val computer: SavedAttach? = null,
    val accountId: String,
    val answer: SavedAnswer,
) {
    override fun toString() = "SavedJoin(list=${answer.listId})"
}

/** What the other side said first. [name] is the list's for [approver], and [since] is when the list began. */
@Serializable
internal data class SavedAnswer(val random: Hex, val listId: Hex, val head: Hex, val approver: Hex, val name: String, val since: Long)

internal const val MEMBERSHIP = "account"
internal const val ENTERING = "account-entering"
internal const val JOINING_COMPUTER = "account-computer"

internal suspend inline fun <reified T> Platform.saved(name: String): T? = secrets.get(name)?.let { ConnectJson.decodeFromString<T>(it) }

internal suspend inline fun <reified T> Platform.save(name: String, value: T?) = secrets.set(name, value?.let { ConnectJson.encodeToString(it) })

/** The list that is kept here. It is checked again each time. */
internal suspend fun SavedMembership.list(): TrustList = TrustList.verify(entries.map { checkNotNull(it.bytesOrNull()) { "a saved entry is no entry" } })

/** At most 128 bytes and no control characters, as an entry takes it (PROTOCOL.md §17.2). */
internal fun recordName(name: String): String {
    val clean = name.filterNot(Char::isISOControl).trim()
    var end = clean.length
    while (clean.substring(0, end).encodeToByteArray().size > 128) end--
    // Not half of a letter that takes two.
    if (end > 0 && clean[end - 1].isHighSurrogate()) end--
    return clean.substring(0, end).trim().ifEmpty { "Device" }
}

/** A sign-in that begins now. What this device has stays as it is until it is in the list again. */
internal suspend fun Platform.entering(session: AccountSession) = SavedEntering(session, spare = saved<SavedMembership>(MEMBERSHIP)?.spare == false)

/** Gives up a try to get in, with its keys. What this device had before stays, whatever the service says. */
internal suspend fun Platform.forgetEntering() {
    val entering = saved<SavedEntering>(ENTERING) ?: return
    // Still good at its place, so what is here goes on looking for it.
    if (entering.refused.isNotEmpty()) saved<SavedMembership>(MEMBERSHIP)?.let { save(MEMBERSHIP, it.copy(refused = it.refused + entering.refused.map { one -> one.asSent() })) }
    save<SavedEntering>(ENTERING, null)
    keys(entering.spare).delete()
}

/** This device with new keys. [key] was just made, so a store may let it sign without asking a second time. */
internal class FreshDevice(val record: DeviceRecord, val key: SigningKey)

/** The keys before are forgotten first, because no key comes back into a list. Leaves none when the person says no. */
internal suspend fun Platform.freshDevice(why: String, spare: Boolean): FreshDevice {
    val keys = keys(spare)
    keys.delete()
    val key = keys.sign.createNew(why)
    return FreshDevice(DeviceRecord(key.publicKey.toHex(), keys.agree.loadOrCreate().publicKey.toHex(), recordName(deviceName), system), key)
}

/** A way back in that was refused, as a member remembers it. */
internal suspend fun Begun.asSent() = SavedSent(readEntry(entries.first().fromBase64Url()).entry.number.toInt(), entries, recovery = SavedRecovery(recoveryKey, 0))

internal fun List<ByteArray>.asText(): List<String> = map { it.toBase64Url() }
