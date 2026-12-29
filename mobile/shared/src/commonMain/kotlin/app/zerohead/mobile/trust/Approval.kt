package app.zerohead.mobile.trust

import app.zerohead.mobile.crypto.Crypto

/*
 * The number both screens show when a device is approved (PROTOCOL.md §17.5). The new device
 * commits to its keys before it sees anything of the other one, so whoever sits between them gets
 * one guess in a million and cannot search for keys that match.
 */

/**
 * What asks to be let in: an app, the zerohead that runs beside it, or a zerohead alone on a
 * computer without a screen. An app that is in the list already names itself again with the
 * zerohead it adds.
 */
data class Offer(val device: DeviceRecord?, val host: HostRecord?) {
    fun encode(): ByteArray = Writer().apply {
        byte(1)
        flag(device != null)
        device?.let(::device)
        flag(host != null)
        host?.let(::host)
    }.result()

    companion object {
        fun parse(bytes: ByteArray): Offer {
            val input = Reader(bytes)
            input.version()
            val offer = Offer(if (input.flag()) input.device() else null, if (input.flag()) input.host() else null)
            input.end()
            if (offer.device == null && offer.host == null) refuse(Refusal.Malformed)
            return offer
        }
    }
}

/** What the new device sends first. [random] is 32 fresh bytes that it keeps until it has the other's. */
suspend fun commitment(offer: ByteArray, random: ByteArray): Hex {
    require(random.size == 32)
    return Crypto.sha256("zerohead-approve-v1-commit\u0000".encodeToByteArray(), random, offer).toHex()
}

/** What the device that approves answers with. */
data class ApprovalAnswer(val random: Hex, val listId: Hex, val head: Hex, val approver: Hex)

/** Six digits. The one that approves must check [commitment] before it shows them. */
suspend fun approvalNumber(offer: ByteArray, random: ByteArray, answer: ApprovalAnswer): String {
    require(random.size == 32 && answer.random.length == 64)
    val hash = Crypto.sha256(
        "zerohead-approve-v1-number\u0000".encodeToByteArray(),
        random,
        answer.random.fromHex(),
        answer.listId.fromHex(),
        answer.head.fromHex(),
        answer.approver.fromHex(),
        offer,
    )
    val number = hash.take(8).fold(0uL) { value, byte -> (value shl 8) or (byte.toUByte().toULong()) }
    return (number % 1_000_000uL).toString().padStart(6, '0')
}
