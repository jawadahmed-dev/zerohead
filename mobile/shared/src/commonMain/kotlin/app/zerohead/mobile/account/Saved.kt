package app.zerohead.mobile.account

import app.zerohead.mobile.connect.AccountSession
import app.zerohead.mobile.connect.ConnectJson
import app.zerohead.mobile.connect.bytesOrNull
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.trust.DeviceRecord
import app.zerohead.mobile.trust.Hex
import app.zerohead.mobile.trust.TrustList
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
)

/** The recovery code that was made here. [key] is its public half, so another device's new code is noticed. */
@Serializable
data class SavedRecovery(val key: Hex, val madeAt: Long, val savedAt: Long? = null, val remindAt: Long = madeAt + REMIND_AFTER)

internal const val REMIND_AFTER = 7 * 86_400_000L

/** Somebody who has signed in and is not in the list yet. */
@Serializable
internal data class SavedEntering(val session: AccountSession, val begun: Begun? = null, val join: SavedJoin? = null)

/** A list, or a way back into one, that was sent. Its answer can be lost, so it is kept until it is known. */
@Serializable
internal data class Begun(
    val kind: Kind,
    val entry: String,
    val credential: String,
    val keyId: Hex,
    val recoveryKey: Hex,
    /** Computers that go with the devices that were removed, and whether their agents stop. */
    val computers: List<String> = emptyList(),
    val stopAgents: Boolean = true,
    /** When the list begins again. */
    val at: Long? = null,
    /** The recovery code was on the screen, and whether it was kept. */
    val shown: Boolean = false,
    val savedAt: Long? = null,
) {
    enum class Kind { START, RECOVER, RESTART }
}

/** A request to be let in. [random] stays here until the other side has said its own. */
@Serializable
internal data class SavedJoin(
    val ticket: String,
    val offer: String,
    val random: String,
    val expiresAt: Long,
    /** Of this device, which it makes itself. Null for an app that only adds its computer. */
    val credential: String? = null,
    val computerId: String? = null,
    val computerCredential: String? = null,
    /** What the other side said first. Nothing else is taken after it. */
    val answer: SavedAnswer? = null,
    val matched: Boolean = false,
)

@Serializable
internal data class SavedAnswer(val random: Hex, val listId: Hex, val head: Hex, val approver: Hex, val name: String)

/** A request this device looks at. The commitment was said before [random] was. */
@Serializable
internal data class SavedLook(val id: String, val commitment: Hex, val random: String, val listId: Hex, val head: Hex)

internal const val MEMBERSHIP = "account"
internal const val ENTERING = "account-entering"
internal const val JOINING_COMPUTER = "account-computer"
internal const val LOOKING = "account-looking"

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

/** New keys of this device, and what the list says about it. The ones before are forgotten: no key comes back. */
internal suspend fun Platform.freshDevice(why: String): DeviceRecord {
    accountKeys.delete()
    signingKeys.delete()
    return DeviceRecord(signingKeys.loadOrCreate(why).publicKey.toHex(), accountKeys.loadOrCreate().publicKey.toHex(), recordName(deviceName), system)
}

internal fun List<ByteArray>.asText(): List<String> = map { it.toBase64Url() }
