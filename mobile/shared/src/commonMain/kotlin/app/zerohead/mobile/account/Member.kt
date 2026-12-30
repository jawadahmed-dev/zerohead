package app.zerohead.mobile.account

import app.zerohead.mobile.connect.AccountMe
import app.zerohead.mobile.connect.AccountService
import app.zerohead.mobile.connect.AccountSession
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.ConnectDevice
import app.zerohead.mobile.connect.ListHead
import app.zerohead.mobile.connect.ServiceDevice
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.connect.Waiting
import app.zerohead.mobile.connect.bytesOrNull
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.platform.HostOffer
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.platform.SigningRefused
import app.zerohead.mobile.platform.keys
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
import app.zerohead.mobile.trust.payload
import app.zerohead.mobile.trust.readEntry
import app.zerohead.mobile.trust.signPayloads
import app.zerohead.mobile.trust.toHex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Where this device stands. Only [REMOVED] and [CLOSED] come from a signed entry. */
enum class Standing {
    IN,

    /** A device of the account removed this one. */
    REMOVED,

    /** The account was deleted by one of its devices. */
    CLOSED,

    /** The service no longer takes this device and shows no order for it. Nothing is wiped for that. */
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
    /** The service said that this device was removed, and not only that it does not know it. */
    val saidRemoved: Boolean = false,
    val restart: Waiting? = null,
    val deletion: Waiting? = null,
    /** The plan and what is used of it. Null until the service said it. */
    val me: AccountMe? = null,
    val devices: List<ServiceDevice> = emptyList(),
    val computers: List<ConnectComputer> = emptyList(),
    /** Computers that wait to be added. Only a device that may approve sees them. */
    val waiting: List<ConnectComputer> = emptyList(),
    /** The computer of the list that this app runs on, as the zerohead beside it says. */
    val here: String? = null,
) {
    val self: TrustDevice? get() = list.device(saved.keyId)
    val mayApprove: Boolean get() = self?.mayApprove == true

    /** The computers that go with this device: those it set up, and the one it runs on, also when the commands put that into the account. */
    val mine: List<TrustHost> get() = list.hosts.filter { it.record.app == saved.keyId || (mayApprove && it.record.computerId == here) }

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

    /** This device keeps a reminder for the code that still counts. */
    val recovery: SavedRecovery? get() = saved.recovery?.takeIf { it.key == list.recoveryKey }

    /** The zerohead with [serverId] is in the list, and only has to hear of it. */
    fun hearsLater(serverId: String): Boolean = saved.attach.any { list.host(it.computerId)?.record?.serverId == serverId }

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

    /** The list as the service showed it last. Null when that was not of this account. */
    private var seen: ListHead? = null

    /** Called after this device took something out of the list, so that every computer hears of it at once. */
    internal var onRemoval: () -> Unit = {}

    /** As the requests of a phone from before name it. */
    fun signIn(computerId: String? = null): SignIn = state.value.run {
        SignIn(credential, saved.email, ConnectDevice(saved.deviceId, self?.record?.name.orEmpty(), self?.record?.agreeKey?.fromHex()?.toBase64Url().orEmpty()), computerId?.let(::computer))
    }

    /** Reads what is new in the list. An outage, and whatever is no order, changes nothing. */
    suspend fun sync() = lock.withLock {
        read()
        // Something signed here is still on its way: the same bytes again.
        if (state.value.saved.sent != null && state.value.standing == Standing.IN) send()
    }

    /**
     * Before this device approves or signs anything, the service has to show the very list that this device
     * verified itself: the same one, with the same newest entry. A list that has this device in it is no
     * proof, because the service knows its public keys and can make one (PROTOCOL.md §17.3).
     */
    internal suspend fun confirmSame() = lock.withLock { compareWithOwn() }

    private suspend fun compareWithOwn() {
        read()
        val now = state.value
        if (now.standing == Standing.SIGNED_OUT || now.standing == Standing.REMOVED) throw AccountProblem("This device was signed out of your account.")
        if (now.standing != Standing.IN || seen?.id != now.list.id || seen?.head != now.list.head) {
            throw AccountProblem("zerohead Connect shows another list of devices than this device knows, so nothing was approved or changed. Someone may be interfering. Try again later, and approve nothing until you know why.")
        }
    }

    /** The list, and what the service knows beside it. */
    suspend fun refresh() {
        sync()
        if (state.value.standing != Standing.IN) return
        val me = service.me(credential)
        val devices = service.devices(credential)
        val computers = service.computers(credential)
        val waiting = if (state.value.mayApprove) service.waitingComputers(credential) else emptyList()
        _state.update { it.copy(me = me, devices = devices, computers = computers, waiting = waiting) }
    }

    /** Entries from a computer that is ahead. */
    suspend fun take(entries: List<String>) = lock.withLock {
        val _ = follow(entries)
    }

    /** The zerohead beside this app is in the list as [computerId], or in none. */
    fun runsOn(computerId: String?) = _state.update { it.copy(here = computerId) }

    suspend fun remember(computerId: String?) = lock.withLock { keep { it.copy(computerId = computerId) } }

    /** A computer said that it knows another entry in the place of one of ours. */
    suspend fun sawBranch() = lock.withLock { keep { it.copy(branch = true) } }

    suspend fun putBranchAway() = lock.withLock { keep { it.copy(branch = false) } }

    // Changes, each signed by this device

    /**
     * Takes away devices and computers, all in one step as long as they fit in one request. [seen] is the list that
     * the person chose from: when one of [devices] has let something in since, nothing is signed and they are asked again.
     */
    suspend fun remove(devices: Set<Hex>, computers: Set<String> = emptySet(), stopAgents: Boolean = true, seen: TrustList? = null) {
        change(if (devices.size + computers.size == 1) "Remove ${nameOf(devices.firstOrNull() ?: computers.first())}" else "Remove devices") { list ->
            if (seen != null && list.broughtBy(devices, seen, self).let { (new, hosts) -> new.isNotEmpty() || hosts.isNotEmpty() }) throw ListChanged(list)
            computers.filter { list.host(it) != null }.map { Body.RemoveHost(it, stopAgents) } +
                devices.filter { list.device(it) != null }.map { Body.RemoveDevice(it) }
        }
    }

    /**
     * After a way back in: takes away the lost [devices] and [computers], and with them whatever a lost device let in
     * after [seen], the list that the person chose from. The names of those are added to [met]. True when one of them
     * made the recovery code that counts now.
     */
    internal suspend fun removeLost(devices: Set<Hex>, computers: Set<String>, stopAgents: Boolean, seen: TrustList, met: MutableSet<String>): Boolean {
        change("Remove devices") { list ->
            val (new, hosts) = list.broughtBy(devices, seen, self)
            met += new.map { shown(it.record.name) } + hosts.map { shown(it.record.name) }
            // The devices first: after that they let nothing more in.
            (devices.filter { it != self && list.device(it) != null } + new.map { it.id }).map { Body.RemoveDevice(it) } +
                (computers + hosts.map { it.record.computerId }).filter { id -> list.host(id)?.let { it.record.app != self } == true }.map { Body.RemoveHost(it, stopAgents) }
        }
        return state.value.list.run { recoveryBy in devices + letInBy(devices, self, seen) }
    }

    /** Until there is a new code the person is asked for it. */
    private fun SavedMembership.distrustCode(list: TrustList) = copy(recovery = SavedRecovery(list.recoveryKey, now(), remindAt = now()))

    internal suspend fun distrustCode() = lock.withLock { keep { it.distrustCode(state.value.list) } }

    suspend fun mayApprove(device: Hex, may: Boolean) = change(if (may) "Let ${nameOf(device)} approve others" else "Take a right away") { list ->
        if (list.device(device)?.mayApprove == !may) listOf(Body.Right(device, may)) else emptyList()
    }

    /** The code of a change that was refused. It is only here, so that the next try signs no second one for the same place. */
    private var refusedCode: FreshCode? = null

    /** Makes a new recovery code. The one before stops working. Gives the new one, which is kept nowhere. */
    internal suspend fun newRecoveryCode(): FreshCode {
        repeat(3) {
            // One that counted for a moment and was replaced by another device never counts again.
            val code = refusedCode?.takeIf { state.value.list.run { recoveryKey == it.key || !wasUsed(it.key) } } ?: freshCode(state.value.saved.accountId, state.value.list.firstDevice).also { refusedCode = it }
            // When the answer is lost for long, nobody sees this code. So it is asked for again at once then.
            change("Make a new recovery code", recovery = SavedRecovery(code.key, now(), remindAt = now())) { if (it.wasUsed(code.key)) emptyList() else listOf(Body.Recovery(code.key)) }
            if (state.value.list.recoveryKey == code.key) {
                refusedCode = null
                remindOfRecoveryLater()
                putTurnedUpAway { it.recovery != null }
                return code
            }
        }
        throw AccountProblem("Another device of your account keeps making recovery codes. Look at your devices, remove what you do not know, and try again.")
    }

    /** The person read that something refused is in the list after all. */
    suspend fun putTurnedUpAway(which: (SavedSent) -> Boolean = { true }) = lock.withLock { keep { it.copy(turnedUp = it.turnedUp.filterNot(which)) } }

    suspend fun recoverySaved() = lock.withLock { keep { it.copy(recovery = it.recovery?.copy(savedAt = now())) } }

    suspend fun remindOfRecoveryLater() = lock.withLock { keep { it.copy(recovery = it.recovery?.copy(remindAt = now() + REMIND_AFTER)) } }

    /**
     * Signs this device out: an entry that takes it out of the list, with the computers it set up. The
     * last one that may approve stays in the list and only gives up its credential (§18.4). The keys are
     * wiped by whoever calls this.
     */
    suspend fun leave(stopAgents: Boolean) {
        val hosts = state.value.mine.mapTo(mutableSetOf()) { it.record.computerId }
        if (state.value.lastTrusted) {
            if (hosts.isNotEmpty()) remove(emptySet(), hosts, stopAgents)
            service.leave(credential)
        } else try {
            change("Sign out") { list ->
                // Both together, because after its own entry this device signs nothing any more.
                val left = hosts.filter { list.host(it) != null }.map { Body.RemoveHost(it, stopAgents) }
                if (list.device(self) == null) emptyList() else left.take(MOST - 1) + if (left.size < MOST) listOf(Body.RemoveDevice(self)) else emptyList()
            }
        } catch (error: ServiceError) {
            // The answer was lost, and by now the service no longer takes this device. A plain 401 says less.
            if (error.code != "device_removed") throw error
        }
    }

    suspend fun deleteAccount(session: AccountSession, stopAgents: Boolean) = change("Delete the account", session = session.token) { list ->
        if (list.closed == null) listOf(Body.Close(stopAgents)) else emptyList()
    }

    /**
     * Adds the zerohead on this computer. Only a device that may approve can do it alone. Another one
     * asks with [Joiner]. One that is in the list already is joined, and nothing is registered. [accepted]: the person
     * at it said that this account may use what is on it, also when it is in another one still.
     */
    suspend fun addComputer(beside: ServerBeside, accepted: Boolean = false) {
        // The other account's place of it does not hear of this app.
        val app = self.takeIf { !accepted }
        var offer = beside.offer(service.address, app)
        // It can know a newer list than this app.
        if (offer.computerId != null && joined(state.value.list, offer) == null) sync()
        val isHere = joined(state.value.list, offer) != null
        if (!isHere) {
            if (offer.computerId != null && !accepted) throw AccountProblem(NOT_THIS_ACCOUNT)
            val again = platform.secrets.get(OFFERED) != null
            if (again) platform.takeBack(beside, service.address, anew = accepted)
            // Whatever it had in another account stays there: its place, its key, and a link from before there were lists.
            if (again || accepted) offer = beside.offer(service.address, app, anew = accepted)
        }
        if (isHere) {
            if (accepted) {
                val _ = beside.offer(service.address, self)
            }
            return change("Add this computer") { list -> listOfNotNull(joined(list, offer)?.copy(app = self)?.takeIf { it != list.host(it.computerId)?.record }?.let(Body::Host)) }
        }
        // A try before this one may have arrived, and only its answer was lost. It is finished and not begun again:
        // the list takes the computer's key once, and the service says its credential once.
        if (state.value.saved.attach.isNotEmpty()) {
            sync()
            state.value.saved.attach.firstOrNull { state.value.list.host(it.computerId)?.record?.serverId == offer.serverId }?.let { pending ->
                // The yes can have come after that try.
                if (accepted) attachLater(pending.copy(accepted = true))
                return attach(beside)
            }
        }
        val before = placeBefore(beside)?.computerId
        // From before there were lists it has its place at the service already.
        val linked = if (accepted) null else beside.linkCredential(service.address)?.let { SavedAttach(service.ownComputer(it).id, it, linked = true) }?.takeIf { state.value.list.host(it.computerId) == null }
        val computer = linked ?: service.registerComputer(credential, offer.serverId, offer.hostKey, recordName(offer.name)).let { SavedAttach(it.id, it.credential) }
        val record = HostRecord(offer.serverId, offer.hostKey.toHex(), computer.computerId, offer.epoch, recordName(offer.name), offer.platform, self)
        adding = true
        try {
            // Kept first, because the service says a computer's credential once.
            attachLater(computer.copy(accepted = accepted))
            change("Add this computer") { list ->
                // Both in one step, or a full account has no room.
                val gone = before?.takeIf { list.host(it) != null }
                if (list.host(computer.computerId) != null) emptyList()
                else listOfNotNull(gone?.let { Body.RemoveHost(it, stopAgents = false) }, hostEntry(list, record))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (state.value.saved.sent == null) {
                adding = false
                dropUnsigned()
            }
            throw error
        } finally {
            adding = false
        }
        attach(beside)
    }

    /** A zerohead is being added just now, so what is kept of it is no leftover. */
    private var adding = false

    /**
     * What was kept to add a zerohead and has no entry, because the app was closed at the question or the entry was
     * refused. Its place is given back, and the person is asked again.
     */
    internal suspend fun dropUnsigned() {
        val now = state.value
        val open = now.saved.attach.filter { now.list.host(it.computerId) == null }
        if (adding || now.saved.sent != null || open.isEmpty()) return
        lock.withLock { keep { it.copy(attach = it.attach - open.toSet()) } }
        for (one in open) if (!one.linked) {
            val _ = runCatching { service.discardComputer(one.credential) }
        }
    }

    /**
     * The place of what was here before the data of [beside] came from a file. Nothing runs there any more. The data
     * folder itself says that this place is its own: a computer can have two, such as one in Windows and one in
     * Linux, and neither may take the other's. Nor may a copy of the folder take the place of another computer.
     */
    suspend fun placeBefore(beside: ServerBeside): HostRecord? {
        val own = beside.ownPlace(state.value.saved.accountId, state.value.list.id) ?: return null
        return state.value.list.host(own.computerId)?.record?.takeIf { it.serverId != own.serverId && (it.app == null || it.app == self) }
    }

    /** Tells the zerohead beside this app that it is in the account, once the list says so. */
    internal suspend fun attach(beside: ServerBeside) {
        val saved = state.value.saved
        if (saved.attach.none { state.value.list.host(it.computerId) != null }) return
        // The person's yes was for one zerohead, and another one on the same computer can be open by now.
        val serverId = beside.serverId()
        val computer = saved.attach.firstOrNull { state.value.list.host(it.computerId)?.record?.serverId == serverId } ?: return
        if (computer.accepted) beside.trust(saved.accountId, state.value.list.id)
        beside.attach(saved.service, saved.accountId, saved.email, computer.computerId, computer.credential, saved.entries)
        lock.withLock { keep { it.copy(attach = it.attach.filter { one -> one.computerId != computer.computerId }) } }
    }

    internal suspend fun attachLater(computer: SavedAttach) = lock.withLock { keep { it.copy(attach = it.attach.filter { one -> one.computerId != computer.computerId } + computer) } }

    /**
     * Signs what [bodies] asks for on top of the newest entry and sends it, as often as it has more to ask.
     * When somebody else was faster the list is read again, and [bodies] is asked again with the new one. So
     * it has to leave out what is done.
     *
     * An entry that is signed and not published stays valid at its place. So it is put to every rule here
     * and at the service first, it is saved before it is sent, and nothing else is signed until its outcome
     * is known (PROTOCOL.md §17.3). [approvalId] is the request it approves, and [session] deletes the account.
     */
    internal suspend fun change(why: String, approvalId: String? = null, session: String? = null, recovery: SavedRecovery? = null, bodies: suspend (TrustList) -> List<Body>) = lock.withLock {
        if (state.value.saved.sent != null) {
            read()
            send()
        }
        compareWithOwn()
        var tries = 0
        while (true) {
            val before = state.value.list
            val wanted = bodies(before).take(MOST)
            if (wanted.isEmpty()) return@withLock
            // Refused before and still good at this place: the same bytes, and never a second entry beside them.
            val same = state.value.saved.refused.firstOrNull { one -> one.number == before.size && one.approvalId == approvalId && one.entries.map { readEntry(it.fromBase64Url()).entry }.let { was -> was.all { it.signer == self } && was.map { it.body } == wanted } }
            if (same != null) {
                keep { it.copy(sent = same.copy(session = session, recovery = recovery ?: same.recovery), refused = it.refused - same) }
                send()
                continue
            }
            var planned = before
            val payloads = wanted.map { body -> planned.next(self, now(), body).also { planned = planned.propose(it) }.payload() }
            val way = if (approvalId != null) "approve" else if (session != null) "close" else "entries"
            try {
                service.check(credential, way, payloads, approvalId, session)
            } catch (error: ServiceError) {
                if (error.code != "list_moved" || ++tries == 4) throw error
                read()
                // An answer that says "moved" and shows nothing new would go round for ever.
                if (state.value.list.head == before.head) throw error
                continue
            }
            val key = platform.keys(state.value.saved.spare).sign.load(why)?.takeIf { keyId(it.publicKey) == self } ?: throw SigningRefused.gone()
            val signed = key.signPayloads(payloads)
            // A key that signs wrongly is found here, and not by the others.
            check(signed.fold(before) { list, entry -> list.add(entry) }.head == planned.head)
            keep { it.copy(sent = SavedSent(before.size, signed.asText(), approvalId, session, recovery)) }
            send()
            if (++tries > 8) throw AccountProblem("The list of your devices keeps changing. Try again.")
        }
    }

    /** Sends what was signed. Afterwards its outcome is known, or this throws and it is sent again later. */
    private suspend fun send() {
        val sent = state.value.saved.sent ?: return
        val entries = sent.entries.map { it.fromBase64Url() }
        try {
            when {
                sent.approvalId != null -> service.approve(credential, sent.approvalId, entries)
                sent.session != null -> service.deleteAccount(credential, sent.session, entries.single())
                else -> service.addEntries(credential, entries)
            }
            add(entries.fold(state.value.list) { list, entry -> list.add(entry) }, entries)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (error is ServiceError && error.definite && error.code != "list_moved") {
                // It stays valid at its place, so it is not forgotten: the service could put it there later.
                keep { it.copy(sent = null, refused = it.refused + sent) }
                throw error
            }
            // It may have been taken all the same, or another one has its place. The list says which.
            val _ = runCatching { read() }
            if (state.value.saved.sent != null) throw error
        }
    }

    private fun nameOf(id: String): String = state.value.list.run { device(id)?.record?.name ?: host(id)?.record?.name }?.let(::shown) ?: "a device"

    private suspend fun read() {
        seen = null
        try {
            var page = service.list(credential, state.value.list.size - 1)
            var whole = false
            while (true) {
                val held = state.value
                if (page.accountId != held.saved.accountId) return
                _state.update { it.copy(restart = page.restart, deletion = page.deletion) }
                val head = page.list ?: return
                seen = head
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
            _state.update { judged(it.copy(standing = Standing.IN, saidRemoved = false)) }
        } catch (error: ServiceError) {
            when (error.status) {
                401 -> _state.update { if (it.standing == Standing.IN) it.copy(standing = Standing.SIGNED_OUT, saidRemoved = error.code == "device_removed") else it }
                410 -> readEnd(error)
                else -> throw error
            }
        }
    }

    /** The account is gone. Only its own last entry is an order, and without one this is no more than a sign-out. */
    private suspend fun readEnd(first: ServiceError) {
        var error = first
        while (true) {
            val had = state.value.list.size
            val refused = follow((error.details?.get("entries") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
            if ((error.details?.get("more") as? JsonPrimitive)?.booleanOrNull != true || refused != null || state.value.list.size == had) break
            error = try {
                val _ = service.list(credential, state.value.list.size - 1)
                return
            } catch (next: ServiceError) {
                if (next.status != 410) throw next
                next
            }
        }
        _state.update { if (it.standing == Standing.IN) it.copy(standing = Standing.SIGNED_OUT) else it }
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
        // Record the reminder with the removal, even if its answer was lost and it came back on sync.
        val removed = entries.mapNotNull { bytes ->
            val entry = readEntry(bytes).entry
            if (entry.signer != self) return@mapNotNull null
            when (val body = entry.body) {
                is Body.RemoveDevice -> body.device
                is Body.Device -> body.replaces
                else -> null
            }
        }.toSet()
        val saved = state.value.saved.let { it.copy(entries = it.entries + entries.asText()) }.let { now ->
            // What this device sent has its place now, or somebody else's entry has it.
            val sent = now.sent?.takeIf { list.size > it.number } ?: return@let now
            val mine = list.knows(readEntry(sent.entries.last().fromBase64Url()).hash)
            now.copy(sent = null, recovery = sent.recovery.takeIf { mine } ?: now.recovery)
        }.settled(list).let { if (removed.isNotEmpty() && list.codeFrom(removed, self)) it.distrustCode(list) else it }
        // Kept before it is used, so this device never goes back to an older one.
        platform.save(MEMBERSHIP, saved)
        _state.update { judged(it.copy(saved = saved, list = list)) }
        if (entries.any { bytes -> readEntry(bytes).entry.let { it.signer == self && it.body.removes } }) onRemoval()
    }

    private suspend fun keep(change: (SavedMembership) -> SavedMembership) {
        val saved = change(state.value.saved)
        if (saved == state.value.saved) return
        platform.save(MEMBERSHIP, saved)
        _state.update { it.copy(saved = saved) }
    }

    private companion object {
        /** Entries in one request (PROTOCOL.md §18.4). */
        const val MOST = 8

        val Body.removes: Boolean get() = this is Body.RemoveDevice || this is Body.RemoveHost || this is Body.Recover || (this is Body.Device && replaces != null)

        fun judged(state: MemberState) = when {
            state.list.closed != null -> state.copy(standing = Standing.CLOSED)
            state.self == null -> state.copy(standing = Standing.REMOVED)
            else -> state
        }
    }
}

/**
 * What was refused and is in [list] all the same is told to the person, and what has lost its place to another
 * entry is forgotten. A recovery key that counts now was seen by nobody, so a new code is asked for.
 */
internal suspend fun SavedMembership.settled(list: TrustList): SavedMembership {
    if (refused.isEmpty()) return this
    val (there, open) = refused.partition { one -> one.entries.any { list.knows(readEntry(it.fromBase64Url()).hash) } }
    val unseen = there.mapNotNull { it.recovery }.firstOrNull { it.key == list.recoveryKey }?.copy(savedAt = null, remindAt = 0)
    return copy(refused = open.filter { list.size <= it.number }, turnedUp = turnedUp + there, recovery = unseen ?: recovery)
}

/**
 * Everything that [devices] let in, and what those let in after them, also through ones that are gone again. What the
 * list [kept] has is not among them, and neither is what that let in. Stop at [self]: the person may
 * have used the lost device's code to get back in here.
 */
internal fun TrustList.letInBy(devices: Set<Hex>, self: Hex, kept: TrustList? = null): Set<Hex> {
    val by = devices.toMutableSet()
    do {
        val more = by.addAll(letIn.filter { (id, who) -> id != self && who in by && kept?.device(id) == null }.keys)
    } while (more)
    return by - devices
}

internal fun TrustList.codeFrom(devices: Set<Hex>, self: Hex): Boolean =
    recoveryBy in devices || recoveryBy in letInBy(devices, self)

/** What [devices], and whatever they let in, brought into the list after it was [seen] and is still there. */
internal fun TrustList.broughtBy(devices: Set<Hex>, seen: TrustList, self: Hex): Pair<List<TrustDevice>, List<TrustHost>> {
    val new = letInBy(devices, self, seen)
    val by = devices + new
    return new.mapNotNull(::device) to hosts.filter { it.record.app != self && seen.host(it.record.computerId) == null && (it.record.app in by || it.addedBy in by) }
}

/** The name of the device or the computer that these entries put into the list, if they do. */
internal suspend fun SavedSent.letIn(): String? = entries.firstNotNullOfOrNull {
    when (val body = readEntry(it.fromBase64Url()).entry.body) {
        is Body.Device -> body.device.name
        is Body.Host -> body.host.name
        else -> null
    }
}

/** The epoch is the list's to say when it knows the server, and the server's otherwise (§17.5). */
internal fun hostEntry(list: TrustList, record: HostRecord): Body.Host {
    val there = list.host(record.computerId)?.record?.takeIf { it.hostKey == record.hostKey }
    return Body.Host(record.copy(epoch = there?.epoch ?: list.nextEpoch(record.serverId).takeIf { it > 1 } ?: record.epoch))
}

/** Kept while a request offers the zerohead beside this app: the service that sees its key, after [ANEW] when it was offered that way. */
internal const val OFFERED = "offered_computer"
internal const val ANEW = "anew "

/** The key that the zerohead beside this app showed is over for good. No list may have it from now on. */
internal suspend fun Platform.takeBack(beside: ServerBeside, service: String, anew: Boolean = false) {
    beside.withdraw(service, anew || secrets.get(OFFERED)?.startsWith(ANEW) == true)
    secrets.set(OFFERED, null)
}

/** The zerohead beside this app said where it is, and that is not in this list. So its key is not for this list either. */
internal const val NOT_THIS_ACCOUNT = "zerohead on this computer belongs to another account. Say on this computer that yours may use it, then try again."

/** The record of a zerohead that is in the list already, by all that names it. An app beside it joins it. */
internal fun joined(list: TrustList, offer: HostOffer): HostRecord? =
    list.hostOfServer(offer.serverId)?.record?.takeIf { it.computerId == offer.computerId && it.hostKey == offer.hostKey.toHex() }

/** A list from the service that holds together and is the one of this account at this service (§17.3). */
internal class SoundList(val list: TrustList, val entries: List<String>, val accountId: String) {
    /** When it began, as the first device had it. */
    suspend fun since(): Long = readEntry(entries.first().fromBase64Url()).entry.at

    /** Who signed the newest entry that is about [what]. */
    suspend fun signer(what: (Body) -> Boolean): Hex? = entries.map { readEntry(it.fromBase64Url()).entry }.lastOrNull { what(it.body) }?.signer
}

internal suspend fun soundList(service: AccountService, token: String): SoundList {
    val (entries, accountId) = wholeList(service, token)
    fun unsound(): Nothing = throw AccountProblem("The list of your devices that zerohead Connect showed does not hold together, so nothing was changed. Try again later.")
    val list = try {
        TrustList.verify(entries.map { it.bytesOrNull() ?: unsound() })
    } catch (_: TrustException) {
        unsound()
    }
    if (list.accountId != accountId || list.service != service.address) unsound()
    return SoundList(list, entries, accountId)
}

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
