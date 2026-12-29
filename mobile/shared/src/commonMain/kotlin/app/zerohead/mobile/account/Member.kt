package app.zerohead.mobile.account

import app.zerohead.mobile.connect.AccountMe
import app.zerohead.mobile.connect.AccountService
import app.zerohead.mobile.connect.AccountSession
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.ConnectDevice
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.connect.ServiceDevice
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.connect.Waiting
import app.zerohead.mobile.connect.bytesOrNull
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.platform.SigningRefused
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.Hex
import app.zerohead.mobile.trust.HostRecord
import app.zerohead.mobile.trust.Refusal
import app.zerohead.mobile.trust.TrustDevice
import app.zerohead.mobile.trust.TrustException
import app.zerohead.mobile.trust.TrustHost
import app.zerohead.mobile.trust.TrustList
import app.zerohead.mobile.trust.fromHex
import app.zerohead.mobile.trust.keyId
import app.zerohead.mobile.trust.sign
import app.zerohead.mobile.trust.toHex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Where this device stands. Only [REMOVED] and [CLOSED] come from a signed entry. */
enum class Standing {
    IN,

    /** A device of the account removed this one. */
    REMOVED,

    /** The account was deleted by one of its devices. */
    CLOSED,

    /** The service no longer takes this device and shows no order for it. */
    SIGNED_OUT,

    /** The service has another list for the account. This device does not take it by itself. */
    NEW_LIST,
}

/** What an account counts as one: an app with the computers it set up, or a computer without one. */
data class Installation(val device: TrustDevice?, val hosts: List<TrustHost>) {
    val key: String get() = device?.id ?: hosts.first().record.computerId
    val name: String get() = device?.record?.name ?: hosts.first().record.name
    val system: String get() = device?.record?.platform ?: hosts.first().record.platform
    val runsAgents: Boolean get() = hosts.isNotEmpty()
}

data class MemberState(
    val saved: SavedMembership,
    val list: TrustList,
    val standing: Standing = Standing.IN,
    val restart: Waiting? = null,
    val deletion: Waiting? = null,
    /** The plan and what is used of it. Null until the service said it. */
    val me: AccountMe? = null,
    val devices: List<ServiceDevice> = emptyList(),
    val computers: List<ConnectComputer> = emptyList(),
) {
    val self: TrustDevice? get() = list.device(saved.keyId)
    val mayApprove: Boolean get() = self?.mayApprove == true

    /** It cannot remove itself, and only the recovery code brings anybody back in after it. */
    val lastTrusted: Boolean get() = mayApprove && list.trusted == 1

    val installations: List<Installation>
        get() = list.devices.map { device -> Installation(device, list.hosts.filter { it.record.app == device.id }) } +
            list.hosts.filter { host -> host.record.app?.let(list::device) == null }.map { Installation(null, listOf(it)) }

    fun seen(keyId: Hex): Long? = devices.firstOrNull { it.keyId == keyId }?.lastSeenAt

    fun computer(id: String): ConnectComputer {
        val record = list.host(id)?.record
        val known = computers.firstOrNull { it.id == id }
        return ConnectComputer(id, record?.name ?: known?.name.orEmpty(), known?.lastSeenAt, known?.online == true)
    }

    /** The code of the list was made here, and not replaced since. */
    val recovery: SavedRecovery? get() = saved.recovery?.takeIf { it.key == list.recoveryKey }

    fun remindOfRecovery(now: Long): Boolean = mayApprove && recovery?.let { it.savedAt == null && it.remindAt <= now } == true
}

/**
 * This device in an account with a trust list (PROTOCOL.md §17 and §18). It keeps the list, only ever
 * goes forward along it, and signs what is changed. Everything runs on one thread.
 */
class Member internal constructor(
    private val platform: Platform,
    internal val service: AccountService,
    saved: SavedMembership,
    list: TrustList,
    internal val now: () -> Long,
) {
    private val lock = Mutex()
    private val _state = MutableStateFlow(judged(MemberState(saved, list)))
    val state: StateFlow<MemberState> = _state.asStateFlow()

    internal val credential: String get() = state.value.saved.credential
    private val self: Hex get() = state.value.saved.keyId

    /** As the requests of a phone from before name it. */
    fun signIn(computerId: String? = null): SignIn = state.value.run {
        SignIn(credential, saved.email, ConnectDevice(saved.deviceId, self?.record?.name.orEmpty(), self?.record?.agreeKey?.fromHex()?.toBase64Url().orEmpty()), computerId?.let(::computer))
    }

    /** Reads what is new in the list. An outage, and whatever is no order, changes nothing. */
    suspend fun sync() = lock.withLock { read() }

    /** The list, and what the service knows beside it. */
    suspend fun refresh() {
        sync()
        if (state.value.standing != Standing.IN) return
        val me = service.me(credential)
        val devices = service.devices(credential)
        val computers = service.computers(credential)
        _state.update { it.copy(me = me, devices = devices, computers = computers) }
    }

    /** Entries from a computer that is ahead. */
    suspend fun take(entries: List<String>) = lock.withLock {
        val _ = follow(entries)
    }

    suspend fun remember(computerId: String?) = lock.withLock { keep { it.copy(computerId = computerId) } }

    suspend fun putBranchAway() = lock.withLock { keep { it.copy(branch = false) } }

    // Changes, each signed by this device

    /** Takes away devices with their computers, and computers alone. */
    suspend fun remove(devices: Set<Hex>, computers: Set<String> = emptySet(), stopAgents: Boolean = true) {
        // What goes with a device is looked up once, because afterwards nothing says whose it was.
        val hosts = computers + state.value.list.hosts.filter { it.record.app in devices }.map { it.record.computerId }
        change(if (devices.size + computers.size == 1) "Remove ${nameOf(devices.firstOrNull() ?: computers.first())}" else "Remove devices") { list ->
            hosts.filter { list.host(it) != null }.map { Body.RemoveHost(it, stopAgents) } +
                devices.filter { list.device(it) != null }.map { Body.RemoveDevice(it) }
        }
    }

    suspend fun mayApprove(device: Hex, may: Boolean) = change(if (may) "Let ${nameOf(device)} approve others" else "Take a right away") { list ->
        if (list.device(device)?.mayApprove == !may) listOf(Body.Right(device, may)) else emptyList()
    }

    /** Makes a new recovery code. The one before stops working. Gives the new one, which is kept nowhere. */
    suspend fun newRecoveryCode(): String {
        val code = freshCode(state.value.saved.accountId)
        change("Make a new recovery code") { if (it.recoveryKey == code.key) emptyList() else listOf(Body.Recovery(code.key)) }
        lock.withLock { keep { it.copy(recovery = SavedRecovery(code.key, now())) } }
        return code.words
    }

    suspend fun recoverySaved() = lock.withLock { keep { it.copy(recovery = it.recovery?.copy(savedAt = now())) } }

    suspend fun remindOfRecoveryLater() = lock.withLock { keep { it.copy(recovery = it.recovery?.copy(remindAt = now() + REMIND_AFTER)) } }

    /**
     * Signs this device out: an entry that takes it out of the list, with the computers it set up. The
     * last one that may approve stays in the list and only gives up its credential (§18.4).
     */
    suspend fun leave(stopAgents: Boolean) {
        val hosts = state.value.list.hosts.filter { it.record.app == self }.mapTo(mutableSetOf()) { it.record.computerId }
        if (state.value.lastTrusted) {
            if (hosts.isNotEmpty()) remove(emptySet(), hosts, stopAgents)
            service.leave(credential)
        } else change("Sign out") { list ->
            // Both together, because after its own entry this device signs nothing any more.
            val left = hosts.filter { list.host(it) != null }.map { Body.RemoveHost(it, stopAgents) }
            if (list.device(self) == null) emptyList() else left.take(MOST - 1) + if (left.size < MOST) listOf(Body.RemoveDevice(self)) else emptyList()
        }
    }

    suspend fun deleteAccount(session: AccountSession, stopAgents: Boolean) = change("Delete the account", { service.deleteAccount(credential, session, it.single()) }) { list ->
        if (list.closed == null) listOf(Body.Close(stopAgents)) else emptyList()
    }

    /**
     * Adds the zerohead on this computer. Only a device that may approve can do it alone. Another one
     * asks with [Joiner].
     */
    suspend fun addComputer(beside: ServerBeside) {
        val offer = beside.offer(service.address)
        val computer = service.registerComputer(credential, offer.serverId, offer.hostKey, recordName(offer.name))
        val record = HostRecord(offer.serverId, offer.hostKey.toHex(), computer.id, offer.epoch, recordName(offer.name), offer.platform, self)
        change("Add this computer") { list -> if (list.host(computer.id) == null) listOf(hostEntry(list, record)) else emptyList() }
        attach(beside, computer.id, computer.credential)
    }

    internal suspend fun attach(beside: ServerBeside, computerId: String, computerCredential: String) = state.value.saved.run {
        beside.attach(service, accountId, email, computerId, computerCredential, entries)
    }

    /**
     * Signs what [bodies] asks for on top of the newest entry and sends it with [push], as often as it
     * has more to ask. When somebody else was faster the list is read again, and [bodies] is asked again
     * with the new one. So it has to leave out what is done.
     */
    internal suspend fun change(why: String, push: suspend (List<ByteArray>) -> Unit = { service.addEntries(credential, it) }, bodies: suspend (TrustList) -> List<Body>) = lock.withLock {
        var tries = 0
        while (true) {
            val before = state.value.list
            val wanted = bodies(before).take(MOST)
            if (wanted.isEmpty()) return@withLock
            val key = platform.signingKeys.loadOrCreate(why)
            if (keyId(key.publicKey) != self) throw SigningRefused.gone()
            var after = before
            val signed = wanted.map { body ->
                after.next(self, now(), body).sign(key).also { after = after.add(it) }
            }
            try {
                push(signed)
                add(after, signed)
            } catch (error: CancellationException) {
                throw error
            } catch (error: ServiceError) {
                if (error.code != "list_moved" || ++tries == 4) throw error
                read()
                // An answer that says "moved" and shows nothing new would go round for ever.
                if (state.value.list.head == before.head) throw error
            } catch (error: Exception) {
                // The answer was lost, and it may have been taken all the same.
                val _ = runCatching { read() }
                if (!state.value.list.knows(after.head)) throw error
            }
        }
    }

    private fun nameOf(id: String): String = state.value.list.run { device(id)?.record?.name ?: host(id)?.record?.name }?.let(::shown) ?: "a device"

    private suspend fun read() {
        try {
            var page = service.list(credential, state.value.list.size - 1)
            var whole = false
            while (true) {
                val held = state.value
                if (page.accountId != held.saved.accountId) return
                _state.update { it.copy(restart = page.restart, deletion = page.deletion) }
                val head = page.list ?: return
                if (head.id != held.list.id) return _state.update { it.copy(standing = Standing.NEW_LIST) }
                val had = held.list.size
                val refused = follow(page.entries)
                if (refused == Refusal.Branch) return
                if (page.more && state.value.list.size > had && refused == null) {
                    page = service.list(credential, state.value.list.size - 1)
                } else if (!state.value.list.knows(head.head) && !whole) {
                    // The new entries do not follow ours. From the start on it shows whether it is another list.
                    whole = true
                    page = wholePage(credential)
                } else break
            }
            // What the service said before without an order is over.
            _state.update { judged(it.copy(standing = Standing.IN)) }
        } catch (error: ServiceError) {
            when (error.status) {
                401 -> _state.update { if (it.standing == Standing.IN) it.copy(standing = Standing.SIGNED_OUT) else it }
                410 -> {
                    val entry = (error.details?.get("entry") as? JsonPrimitive)?.contentOrNull
                    if (entry != null) follow(listOf(entry))
                }
                else -> throw error
            }
        }
    }

    private suspend fun wholePage(token: String) = service.list(token).let { first ->
        if (first.more) first.copy(entries = wholeList(service, token).first, more = false) else first
    }

    private suspend fun follow(entries: List<String>): Refusal? {
        val given = entries.map { it.bytesOrNull() ?: return Refusal.Malformed }
        var reached = state.value.list
        val added = mutableListOf<ByteArray>()
        val refused = try {
            reached.follow(given) { next, bytes ->
                reached = next
                added += bytes
            }
            null
        } catch (error: TrustException) {
            error.refusal
        }
        if (added.isNotEmpty()) add(reached, added)
        if (refused == Refusal.Branch) keep { it.copy(branch = true) }
        return refused
    }

    private suspend fun add(list: TrustList, entries: List<ByteArray>) {
        val saved = state.value.saved.let { it.copy(entries = it.entries + entries.asText()) }
        // Kept before it is used, so this device never goes back to an older one.
        platform.save(MEMBERSHIP, saved)
        _state.update { judged(it.copy(saved = saved, list = list)) }
    }

    private suspend fun keep(change: (SavedMembership) -> SavedMembership) {
        val saved = change(state.value.saved)
        if (saved == state.value.saved) return
        platform.save(MEMBERSHIP, saved)
        _state.update { it.copy(saved = saved) }
    }

    private companion object {
        /** Entries in one request. */
        const val MOST = 4

        fun judged(state: MemberState) = when {
            state.list.closed != null -> state.copy(standing = Standing.CLOSED)
            state.self == null -> state.copy(standing = Standing.REMOVED)
            else -> state
        }
    }
}

/** The epoch is the list's to say when it knows the server, and the server's otherwise (§17.5). */
internal fun hostEntry(list: TrustList, record: HostRecord) =
    Body.Host(record.copy(epoch = list.nextEpoch(record.serverId).takeIf { it > 1 } ?: record.epoch))

/** Every entry the service has, and whose account it is. */
internal suspend fun wholeList(service: AccountService, token: String): Pair<List<String>, String> {
    val entries = mutableListOf<String>()
    var page = service.list(token)
    entries += page.entries
    while (page.more && page.entries.isNotEmpty() && entries.size < 20_000) {
        page = service.list(token, entries.size - 1)
        entries += page.entries
    }
    return entries to page.accountId
}
