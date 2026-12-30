package app.zerohead.mobile.trust

/** How many devices may approve others. Every verifier enforces it, not only the service. */
const val MAX_TRUSTED = 3

data class TrustDevice(
    val id: Hex,
    val record: DeviceRecord,
    val mayApprove: Boolean,
    val addedAt: Long,
    /** The device that let it in. Null for the first one and for one with the recovery code. */
    val addedBy: Hex?,
)

data class TrustHost(
    val record: HostRecord,
    val addedAt: Long,
    /** The device that signed it in. */
    val addedBy: Hex,
)

/**
 * The list that a chain of entries makes, and the rules for the next one (PROTOCOL.md §17.3).
 * It never changes: [add] and [follow] give the list that comes after, or throw a [TrustException].
 */
@ConsistentCopyVisibility
data class TrustList private constructor(
    private val hashes: List<Hex>,
    val accountId: String,
    val service: String,
    /** The device that began the list, also after it has left. Every recovery code of the list belongs to it. */
    val firstDevice: Hex,
    val devices: List<TrustDevice>,
    val hosts: List<TrustHost>,
    val recoveryKey: Hex,
    /** Every key that was ever in the list. None comes back. */
    private val used: Set<Hex>,
    private val computers: Set<String>,
    private val epochs: Map<String, Long>,
    /** For computers that were removed: whether their agents stop. */
    val removedHosts: Map<String, Boolean>,
    /** Set when the account was deleted: whether agents stop. */
    val closed: Boolean?,
    /** Which device let which one in, directly or with its code, also for those that are gone again. */
    internal val letIn: Map<Hex, Hex>,
    /** The device that made the current code. Only for deciding what to show and remove. */
    val recoveryBy: Hex,
) {
    /** The hash of the first entry. It names the list. */
    val id: Hex get() = hashes.first()

    /** The hash of the newest entry. */
    val head: Hex get() = hashes.last()
    val size: Int get() = hashes.size
    val trusted: Int get() = devices.count { it.mayApprove }

    fun knows(hash: Hex): Boolean = hash in hashes

    /** This key was in the list before, so no entry can bring it once more. */
    internal fun wasUsed(key: Hex): Boolean = key in used
    fun device(id: Hex): TrustDevice? = devices.find { it.id == id }
    fun host(computerId: String): TrustHost? = hosts.find { it.record.computerId == computerId }
    fun hostOfServer(serverId: String): TrustHost? = hosts.find { it.record.serverId == serverId }

    /** The epoch the next entry for this server has to have. */
    fun nextEpoch(serverId: String): Long =
        ((epochs[serverId] ?: 0) + 1).also { if (it > 0xffff_ffffL) refuse(Refusal.WrongEpoch) }

    /** The next entry, ready to be signed. */
    fun next(signer: Hex, at: Long, body: Body) = Entry(hashes.size.toLong(), head, at, signer, body)

    suspend fun add(bytes: ByteArray): TrustList = after(readEntry(bytes), signed = true)

    /**
     * The list with an entry that this device is about to sign, by every rule but the signature. A signed
     * entry stays valid at its place for ever, so what nobody would take is not signed (PROTOCOL.md §17.3).
     */
    internal suspend fun propose(entry: Entry): TrustList = after(readEntry(entry.payload() + ByteArray(SIGNATURE)), signed = false)

    private suspend fun after(read: ReadEntry, signed: Boolean): TrustList {
        if (closed != null) refuse(Refusal.Closed)
        if (read.entry.number != hashes.size.toLong() || read.entry.previous != head) refuse(Refusal.NotNext)
        checkSigner(read, signed)
        val next = apply(read.entry)
        if (next.trusted == 0) refuse(Refusal.NoneTrusted)
        if (next.trusted > MAX_TRUSTED) refuse(Refusal.TooManyTrusted)
        return next.copy(hashes = hashes + read.hash)
    }

    /**
     * Goes on with entries from someone who may be ahead or behind. [onAdded] is told of each new
     * one, so that those before a refused one are kept.
     */
    suspend fun follow(entries: List<ByteArray>, onAdded: suspend (TrustList, ByteArray) -> Unit = { _, _ -> }): TrustList {
        var list = this
        for (bytes in entries) {
            val read = readEntry(bytes)
            val known = list.hashes.getOrNull(read.entry.number.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            if (known == null) {
                list = list.add(bytes)
                onAdded(list, bytes)
            } else if (known != read.hash) {
                refuse(Refusal.Branch)
            }
        }
        return list
    }

    private suspend fun checkSigner(read: ReadEntry, signed: Boolean) {
        val signer = read.entry.signer
        val body = read.entry.body
        if (body is Body.Recover) {
            // The one thing the recovery key signs, and no device signs it.
            if (signer != keyId(recoveryKey.fromHex())) refuse(Refusal.UnknownSigner)
            if (signed) read.check(recoveryKey)
            return
        }
        val device = device(signer) ?: refuse(Refusal.UnknownSigner)
        // Signing out needs no right: a device takes away itself and what it set up.
        val leaves = when (body) {
            is Body.RemoveDevice -> body.device == signer
            is Body.RemoveHost -> host(body.computerId)?.record?.app == signer
            else -> false
        }
        if (!device.mayApprove && !leaves) refuse(Refusal.NotAllowed)
        if (signed) read.check(device.record.signKey)
    }

    private suspend fun apply(entry: Entry): TrustList = when (val body = entry.body) {
        is Body.Start -> refuse(Refusal.NotNext)
        is Body.Device ->
            (body.replaces?.let(::without) ?: this).with(body.device, body.mayApprove, entry.at, entry.signer)
        is Body.Host -> with(body.host, entry.at, entry.signer)
        is Body.Right -> {
            val device = device(body.device) ?: refuse(Refusal.UnknownTarget)
            if (device.mayApprove == body.mayApprove) refuse(Refusal.NoChange)
            copy(devices = devices.map { if (it.id == body.device) it.copy(mayApprove = body.mayApprove) else it })
        }
        is Body.RemoveDevice -> without(body.device)
        is Body.RemoveHost -> {
            val host = host(body.computerId) ?: refuse(Refusal.UnknownTarget)
            copy(hosts = hosts - host, removedHosts = removedHosts + (body.computerId to body.stopAgents))
        }
        is Body.Recovery -> using(body.recoveryKey).copy(recoveryKey = body.recoveryKey, recoveryBy = entry.signer)
        is Body.Recover -> {
            val next = body.removes.fold(this) { list, id -> list.without(id) }
                .using(body.recoveryKey).with(body.device, mayApprove = true, entry.at, addedBy = null)
            // The previous code let it in. The replacement code belongs to the new device.
            val id = next.devices.last().id
            next.copy(recoveryKey = body.recoveryKey, recoveryBy = id, letIn = letIn + (id to recoveryBy))
        }
        is Body.Close -> copy(closed = body.stopAgents)
    }

    private fun using(key: Hex): TrustList {
        if (key in used) refuse(Refusal.UsedBefore)
        return copy(used = used + key)
    }

    private suspend fun with(record: DeviceRecord, mayApprove: Boolean, addedAt: Long, addedBy: Hex?): TrustList {
        val device = TrustDevice(keyId(record.signKey.fromHex()), record, mayApprove, addedAt, addedBy)
        return using(record.signKey).using(record.agreeKey).copy(devices = devices + device, letIn = if (addedBy == null) letIn else letIn + (device.id to addedBy))
    }

    private fun without(id: Hex): TrustList = copy(devices = devices - (device(id) ?: refuse(Refusal.UnknownTarget)))

    /** A server that is here already moves: its new entry takes the place of the old one. */
    private fun with(record: HostRecord, addedAt: Long, addedBy: Hex): TrustList {
        if (record.app != null && device(record.app) == null) refuse(Refusal.UnknownTarget)
        val known = hostOfServer(record.serverId)
        if (known != null && known.record.copy(name = record.name, platform = record.platform, app = record.app) == record) {
            return changed(known, record)
        }
        // A list that begins again does not know the epochs of the one before, so the first may be
        // any but 0.
        val last = epochs[record.serverId]
        if (if (last == null) record.epoch < 1 else record.epoch != last + 1) refuse(Refusal.WrongEpoch)
        val next = using(record.hostKey)
        if (record.computerId in computers) refuse(Refusal.UsedBefore)
        return next.copy(
            computers = computers + record.computerId,
            epochs = epochs + (record.serverId to record.epoch),
            hosts = hosts.filter { it.record.serverId != record.serverId } + TrustHost(record, addedAt, addedBy),
        )
    }

    /**
     * The same computer, named again: an app joins a zerohead that was there before it, and both
     * are one installation from then on. An app that is still in the list keeps what it set up.
     */
    private fun changed(known: TrustHost, record: HostRecord): TrustList {
        val app = known.record.app
        if (known.record == record) refuse(Refusal.NoChange)
        if (app != record.app && app != null && device(app) != null) refuse(Refusal.NotAllowed)
        return copy(hosts = hosts.map { if (it == known) it.copy(record = record) else it })
    }

    companion object {
        /** Begins a list from its first entry. The caller compares the account and the service. */
        suspend fun start(bytes: ByteArray): TrustList {
            val read = readEntry(bytes)
            val body = read.entry.body
            if (body !is Body.Start || read.entry.number != 0L || read.entry.previous.any { it != '0' }) refuse(Refusal.NotAStart)
            if (read.entry.signer != keyId(body.device.signKey.fromHex())) refuse(Refusal.UnknownSigner)
            read.check(body.device.signKey)
            return TrustList(
                hashes = listOf(read.hash),
                accountId = body.accountId,
                service = body.service,
                firstDevice = read.entry.signer,
                devices = emptyList(),
                hosts = emptyList(),
                recoveryKey = body.recoveryKey,
                used = setOf(body.recoveryKey),
                computers = emptySet(),
                epochs = emptyMap(),
                removedHosts = emptyMap(),
                closed = null,
                letIn = emptyMap(),
                recoveryBy = read.entry.signer,
            ).with(body.device, mayApprove = true, read.entry.at, addedBy = null)
        }

        /** A whole chain from its start. */
        suspend fun verify(entries: List<ByteArray>): TrustList {
            val first = entries.firstOrNull() ?: refuse(Refusal.NotAStart)
            return entries.drop(1).fold(start(first)) { list, entry -> list.add(entry) }
        }

        /** The first entry of a new list, ready to be signed by the device in it. */
        suspend fun first(at: Long, body: Body.Start) =
            Entry(0, "0".repeat(64), at, keyId(body.device.signKey.fromHex()), body)
    }
}
