package app.zerohead.mobile.trust

import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.P256
import app.zerohead.mobile.crypto.PUBLIC_KEY_BYTES
import app.zerohead.mobile.crypto.SigningKey
import app.zerohead.mobile.crypto.concat
import app.zerohead.mobile.crypto.u64be

/*
 * One entry of the trust list as bytes (PROTOCOL.md §17.2). The rules are those of `crates/trust`,
 * and `connect/protocol/vectors/trust-list.json` holds both to the same answers. An entry is read
 * from the bytes that were signed, and never encoded again to check it.
 */

/** Why an entry is refused. [code] is the name in the vectors. */
enum class Refusal(val code: String) {
    Malformed("malformed"),
    NewerVersion("newer_version"),
    NotAStart("not_a_start"),
    Closed("closed"),
    NotNext("not_next"),
    Branch("branch"),
    UnknownSigner("unknown_signer"),
    NotAllowed("not_allowed"),
    BadSignature("bad_signature"),
    UnknownTarget("unknown_target"),
    UsedBefore("used_before"),
    WrongEpoch("wrong_epoch"),
    NoChange("no_change"),
    TooManyTrusted("too_many_trusted"),
    NoneTrusted("none_trusted"),
}

class TrustException(val refusal: Refusal) : Exception("trust list: ${refusal.code}")

internal fun refuse(refusal: Refusal): Nothing = throw TrustException(refusal)

/** Keys and hashes are lowercase hex here, so that they compare and can be saved. */
typealias Hex = String

data class DeviceRecord(val signKey: Hex, val agreeKey: Hex, val name: String, val platform: String)

data class HostRecord(
    val serverId: String,
    val hostKey: Hex,
    val computerId: String,
    val epoch: Long,
    val name: String,
    val platform: String,
    /** The app that set this computer up. Both count as one device. */
    val app: Hex?,
)

sealed interface Body {
    data class Start(val accountId: String, val service: String, val device: DeviceRecord, val recoveryKey: Hex) : Body
    data class Device(val device: DeviceRecord, val mayApprove: Boolean, val replaces: Hex? = null) : Body
    data class Host(val host: HostRecord) : Body
    data class Right(val device: Hex, val mayApprove: Boolean) : Body
    data class RemoveDevice(val device: Hex) : Body
    data class RemoveHost(val computerId: String, val stopAgents: Boolean) : Body
    data class Recovery(val recoveryKey: Hex) : Body
    data class Recover(val device: DeviceRecord, val removes: List<Hex>, val recoveryKey: Hex) : Body
    data class Close(val stopAgents: Boolean) : Body
}

data class Entry(
    /** 0 for the start, then one more each time. */
    val number: Long,
    val previous: Hex,
    /** Unix milliseconds, as the signer's clock had it. Only shown, never a rule. */
    val at: Long,
    val signer: Hex,
    val body: Body,
)

/** An entry that can be read. Whether it is true is for the list to say. */
internal class ReadEntry(val entry: Entry, val hash: Hex, private val message: ByteArray, private val signature: ByteArray) {
    suspend fun check(signKey: Hex) {
        // Said here and not left to each platform's library: both numbers are from 1 to n - 1.
        val possible = P256.isPrivateKey(signature.copyOf(32)) && P256.isPrivateKey(signature.copyOfRange(32, 64))
        val good = possible && try {
            Crypto.verifyEs256(signKey.fromHex(), message, signature)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
            // Some libraries throw where others say no.
            false
        }
        if (!good) refuse(Refusal.BadSignature)
    }
}

/** What names a device in the list: the SHA-256 of its signing key. */
suspend fun keyId(signKey: ByteArray): Hex = Crypto.sha256(signKey).toHex()

/** The entry as it is stored and sent: what was signed, then the signature. */
suspend fun Entry.sign(key: SigningKey): ByteArray = key.signPayloads(listOf(payload())).single()

/** An entry without its signature: what the service checks before anything is signed (PROTOCOL.md §18.4). */
internal fun Entry.payload(): ByteArray = write(this)

/** The entries of these payloads, with one question to the person. */
internal suspend fun SigningKey.signPayloads(payloads: List<ByteArray>): List<ByteArray> =
    payloads.zip(signAll(payloads.map { concat(LABEL, it) }), ::concat)

@OptIn(ExperimentalStdlibApi::class)
internal fun ByteArray.toHex(): Hex = toHexString()

@OptIn(ExperimentalStdlibApi::class)
internal fun Hex.fromHex(): ByteArray = hexToByteArray()

private val LABEL = "zerohead-trust-v1\u0000".encodeToByteArray()
private const val VERSION = 1
internal const val SIGNATURE = 64
private const val MAX_ENTRY = 8192
private const val MAX_TEXT = 128
private const val MAX_NUMBER = 0x1f_ffff_ffff_ffffL

private fun write(entry: Entry): ByteArray = Writer().apply {
    val body = entry.body
    byte(VERSION)
    byte(
        when (body) {
            is Body.Start -> 1
            is Body.Device -> 2
            is Body.Host -> 3
            is Body.Right -> 4
            is Body.RemoveDevice, is Body.RemoveHost -> 5
            is Body.Recovery -> 6
            is Body.Recover -> 7
            is Body.Close -> 8
        },
    )
    u32(entry.number)
    hex(entry.previous)
    bytes(u64be(entry.at))
    hex(entry.signer)
    when (body) {
        is Body.Start -> {
            text(body.accountId)
            text(body.service)
            device(body.device)
            hex(body.recoveryKey)
        }
        is Body.Device -> {
            device(body.device)
            flag(body.mayApprove)
            optional(body.replaces)
        }
        is Body.Host -> host(body.host)
        is Body.Right -> {
            hex(body.device)
            flag(body.mayApprove)
        }
        is Body.RemoveDevice -> {
            byte(1)
            hex(body.device)
        }
        is Body.RemoveHost -> {
            byte(2)
            text(body.computerId)
            flag(body.stopAgents)
        }
        is Body.Recovery -> hex(body.recoveryKey)
        is Body.Recover -> {
            device(body.device)
            require(body.removes.size <= 255)
            byte(body.removes.size)
            body.removes.forEach(::hex)
            hex(body.recoveryKey)
        }
        is Body.Close -> flag(body.stopAgents)
    }
}.result()

internal suspend fun readEntry(bytes: ByteArray): ReadEntry {
    if (bytes.size > MAX_ENTRY || bytes.size <= SIGNATURE) refuse(Refusal.Malformed)
    val payload = bytes.copyOf(bytes.size - SIGNATURE)
    val input = Reader(payload)
    input.version()
    val kind = input.byte()
    val number = input.u32()
    val previous = input.hex(32)
    val at = (input.u32() shl 32) or input.u32()
    if (at !in 0..MAX_NUMBER) refuse(Refusal.Malformed)
    val signer = input.hex(32)
    val body = when (kind) {
        1 -> Body.Start(input.ascii(), input.ascii(), input.device(), input.point())
        2 -> Body.Device(input.device(), input.flag(), input.optional())
        3 -> Body.Host(input.host())
        4 -> Body.Right(input.hex(32), input.flag())
        5 -> when (input.byte()) {
            1 -> Body.RemoveDevice(input.hex(32))
            2 -> Body.RemoveHost(input.ascii(), input.flag())
            else -> refuse(Refusal.Malformed)
        }
        6 -> Body.Recovery(input.point())
        7 -> Body.Recover(input.device(), List(input.byte()) { input.hex(32) }, input.point())
        8 -> Body.Close(input.flag())
        else -> refuse(Refusal.Malformed)
    }
    input.end()
    val message = concat(LABEL, payload)
    return ReadEntry(
        Entry(number, previous, at, signer, body),
        Crypto.sha256(message).toHex(),
        message,
        bytes.copyOfRange(payload.size, bytes.size),
    )
}

internal class Writer {
    private val parts = mutableListOf<ByteArray>()

    fun result(): ByteArray = concat(*parts.toTypedArray())
    fun bytes(value: ByteArray) { parts += value }
    fun byte(value: Int) = bytes(byteArrayOf(value.toByte()))
    fun u32(value: Long) {
        require(value in 0..0xffff_ffffL)
        bytes(u64be(value).copyOfRange(4, 8))
    }
    fun hex(value: Hex) = bytes(value.fromHex())
    fun flag(value: Boolean) = byte(if (value) 1 else 0)

    fun optional(value: Hex?) {
        flag(value != null)
        value?.let(::hex)
    }

    fun text(value: String) {
        val text = value.encodeToByteArray()
        require(text.size in 1..MAX_TEXT) { "a text has 1 to $MAX_TEXT bytes" }
        byte(text.size shr 8)
        byte(text.size)
        bytes(text)
    }

    fun device(device: DeviceRecord) {
        hex(device.signKey)
        hex(device.agreeKey)
        text(device.name)
        text(device.platform)
    }

    fun host(host: HostRecord) {
        text(host.serverId)
        hex(host.hostKey)
        text(host.computerId)
        u32(host.epoch)
        text(host.name)
        text(host.platform)
        optional(host.app)
    }
}

internal class Reader(private val bytes: ByteArray) {
    private var at = 0

    private fun take(count: Int): ByteArray {
        if (count > bytes.size - at) refuse(Refusal.Malformed)
        at += count
        return bytes.copyOfRange(at - count, at)
    }

    fun end() {
        if (at != bytes.size) refuse(Refusal.Malformed)
    }

    fun version() {
        val version = byte()
        if (version == 0) refuse(Refusal.Malformed)
        if (version > VERSION) refuse(Refusal.NewerVersion)
    }

    fun byte(): Int = take(1)[0].toInt() and 0xff
    fun u32(): Long = take(4).fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 0xff) }
    fun hex(count: Int): Hex = take(count).toHex()

    fun flag(): Boolean = when (byte()) {
        0 -> false
        1 -> true
        else -> refuse(Refusal.Malformed)
    }

    fun optional(): Hex? = if (flag()) hex(32) else null

    /** 1 to 128 bytes of UTF-8 with no control characters. */
    private fun text(): String {
        val length = byte() * 256 + byte()
        if (length !in 1..MAX_TEXT) refuse(Refusal.Malformed)
        val text = try {
            take(length).decodeToString(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            refuse(Refusal.Malformed)
        }
        if (text.any(Char::isISOControl)) refuse(Refusal.Malformed)
        return text
    }

    fun ascii(): String = text().also { if (it.any { letter -> letter !in '!'..'~' }) refuse(Refusal.Malformed) }

    fun point(): Hex {
        val key = take(PUBLIC_KEY_BYTES)
        if (!P256.isOnCurve(key)) refuse(Refusal.Malformed)
        return key.toHex()
    }

    fun device() = DeviceRecord(point(), point(), text(), ascii())

    fun host() = HostRecord(ascii(), point(), ascii(), u32(), text(), ascii(), optional())
}
