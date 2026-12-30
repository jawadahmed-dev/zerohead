package app.zerohead.mobile.account

import app.zerohead.mobile.connect.AccountService
import app.zerohead.mobile.connect.ApprovalView
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.connect.bytesOrNull
import app.zerohead.mobile.connect.newCredential
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.trust.ApprovalAnswer
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.DeviceRecord
import app.zerohead.mobile.trust.Hex
import app.zerohead.mobile.trust.HostRecord
import app.zerohead.mobile.trust.Offer
import app.zerohead.mobile.trust.TrustException
import app.zerohead.mobile.trust.TrustList
import app.zerohead.mobile.trust.approvalNumber
import app.zerohead.mobile.trust.commitment
import app.zerohead.mobile.trust.fromHex
import app.zerohead.mobile.trust.keyId
import app.zerohead.mobile.trust.toHex
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How far a request to be let in is. It only goes down this list, and [OVER] can come at any point. */
enum class JoinStep {
    ASKING,

    /** Waits until somebody looks at it on a trusted device. */
    WAITING,

    /** Both screens show the number. */
    COMPARE,

    /** Pressed here. The other side signs once it was pressed there too. */
    MATCHED,
    DONE,
    OVER,
}

data class JoinState(
    val step: JoinStep = JoinStep.ASKING,
    /** Names of the devices that can approve, from the list. */
    val on: List<String> = emptyList(),
    /** The one that looks at it, by its name in the list. */
    val approver: String? = null,
    /** When the list began. A list that began today is not the one the person made last year. */
    val since: Long? = null,
    val number: String? = null,
    val expiresAt: Long? = null,
    /** The account has as many devices as it can have: set to how many. */
    val full: Int? = null,
    /** Why it is over, or what does not work at the moment. */
    val words: String? = null,
    /** It is over because somebody may be between the devices. That is nothing to try again. */
    val alarm: Boolean = false,
)

/** Let in: the list as it was checked, and the credential that is this device's from now on. */
internal class Joined(val list: TrustList, val entries: List<String>, val accountId: String, val credential: String?, val keyId: Hex, val computer: SavedAttach?)

/**
 * The side that asks to be let in (PROTOCOL.md §17.5). It says what it is only as a promise, reads and
 * checks the list, keeps the first answer of the other side, and only then shows its keys. The number is
 * made once, from that answer. Whatever the service says later has to be the same, or it is over.
 *
 * [token] is the session of somebody who signed in, or the credential of an app that is in the list and
 * adds its computer. [device] is this device.
 */
class Joiner internal constructor(
    private val platform: Platform,
    private val service: AccountService,
    private val token: String,
    private val device: DeviceRecord,
    /** What this device has verified itself, when it is in the list already. Null for one that is let in. */
    private val own: TrustList?,
    /** Offers the zerohead on this computer too. One that is in the list already is always offered. */
    private val withComputer: Boolean,
    private val pace: Duration,
    private val now: () -> Long,
    saved: SavedJoin?,
    private val keep: suspend (SavedJoin?) -> Unit,
    /** The person at this computer said that this account may use what is on it, also when it is in another one still. */
    private val accepted: Boolean = false,
    /** Somebody answered, and the keys are shown next. */
    private val onAnswer: suspend () -> Unit = {},
    private val onJoined: suspend (Joined) -> Unit,
) {
    /** What was promised, and nobody has answered yet. */
    private class Promise(val ticket: String, val offer: ByteArray, val random: ByteArray, val expiresAt: Long, val credential: String?, val computer: SavedAttach?, val accountId: String)

    private val isNew = own == null
    private val turn = Mutex()
    private var promise: Promise? = null

    /** The number stands. Only [compare] makes one, and it is never made again. */
    private var compared: SavedJoin? = saved
    private var matched = saved != null

    /** Since when the service says that it does not know the request any more. */
    private var lost: TimeMark? = null
    private val _state = MutableStateFlow(if (saved == null) JoinState() else JoinState(JoinStep.MATCHED, approver = shown(saved.answer.name), since = saved.answer.since, number = saved.number, expiresAt = saved.expiresAt))
    val state: StateFlow<JoinState> = _state.asStateFlow()

    /**
     * Somebody answered, so these keys were shown or may have been. Whatever came of it, they are never
     * offered again: the service could have put them into a list without the number (PROTOCOL.md §17.5).
     */
    internal var spent = saved != null
        private set

    /** Goes on until it is done or over. Cancelled and called again it goes on where it was. */
    suspend fun run() {
        while (goesOn) {
            turn.withLock { if (goesOn) look() }
            if (goesOn) delay(pace)
        }
    }

    private val goesOn: Boolean get() = _state.value.step < JoinStep.DONE

    private suspend fun look() {
        try {
            val ticket = compared?.ticket ?: promise?.ticket ?: ask() ?: return
            follow(ticket, service.myApproval(ticket))
            lost = null
            if (goesOn) _state.update { it.copy(words = null) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: ServiceError) {
            when {
                // Somebody was faster on the way. The next look says how it is.
                error.code == "approval_state" -> Unit
                error.code == "commitment_mismatch" -> end(UNTRUE, alarm = true)
                matched && !error.definite && error.status in 401..404 -> lookInList()
                error.status == 401 && (promise != null || compared != null) -> over("The request is over. Start it again.")
                error.status < 500 && error.status != 429 -> end(error.accountTrouble())
                else -> _state.update { it.copy(words = error.accountTrouble()) }
            }
        } catch (error: AccountProblem) {
            end(error.message, alarm = true)
        } catch (_: TrustException) {
            end(UNTRUE, alarm = true)
        } catch (error: Exception) {
            _state.update { it.copy(words = error.accountTrouble()) }
        }
    }

    /**
     * The request is not known any more, and the other side may have signed by then. So the list decides, read
     * with this device's own credential. It is asked again for as long as a request can last.
     */
    private suspend fun lookInList() {
        try {
            if (arrived()) return
        } catch (error: CancellationException) {
            throw error
        } catch (error: AccountProblem) {
            return end(error.message, alarm = true)
        } catch (_: TrustException) {
            return end(UNTRUE, alarm = true)
        } catch (error: Exception) {
            return _state.update { it.copy(words = error.accountTrouble()) }
        }
        val since = lost ?: TimeSource.Monotonic.markNow().also { lost = it }
        if (since.elapsedNow() > 10.minutes || now() > checkNotNull(compared).expiresAt + 60_000) over("The request is over. Start it again.")
        else _state.update { it.copy(words = "zerohead Connect does not know the request at the moment. This ${platform.noun} goes on asking.") }
    }

    /** Whether the list has what was asked for, and then it is done. Only after **They match** here. */
    private suspend fun arrived(): Boolean {
        val join = compared ?: return false
        val sound = try {
            read(join.credential ?: token)
        } catch (error: ServiceError) {
            // The service does not know the credential, so nobody approved it as far as it says.
            if (error.status == 401 && join.credential != null) return false
            throw error
        }
        if (join.credential == null && Offer.parse(join.offer.fromBase64Url()).host?.let { sound.list.host(it.computerId) } == null) return false
        finish(join, sound)
        return true
    }

    /** What the service says of the end is believed only when the list does not say otherwise. */
    private suspend fun overUnlessIn(why: String) {
        if (!matched || !arrived()) over(why)
    }

    /** **They match**, on this side. */
    suspend fun theyMatch() = turn.withLock {
        val join = compared ?: return@withLock
        if (_state.value.step != JoinStep.COMPARE) return@withLock
        // Kept first: from here on what comes back may be believed, also after the app was closed.
        keep(join)
        matched = true
        _state.update { it.copy(step = JoinStep.MATCHED) }
        // What the computer beside this app said for it holds for ten minutes. The approval begins now.
        if (join.computer == null && Offer.parse(join.offer.fromBase64Url()).host != null) {
            val _ = runCatching { platform.beside?.offer(service.address, keyId(device.signKey.fromHex())) }
        }
        try {
            service.confirm(join.ticket)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // The next look says it again.
            _state.update { it.copy(words = error.accountTrouble().takeIf { (error as? ServiceError)?.code != "approval_state" }) }
        }
    }

    /** **They are different.** */
    suspend fun theyDiffer() = turn.withLock { if (goesOn) end("The other device showed another number, so nothing was joined. On that device press “This was not me”, and change your password.", alarm = true) }

    /** The person changed their mind. When the other side was faster, this device is in, and [onJoined] was called. */
    suspend fun giveUp() = turn.withLock {
        if (!goesOn) return@withLock
        val isIn = matched && try {
            arrived()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
        if (!isIn) end("You stopped it.")
    }

    private suspend fun end(why: String?, alarm: Boolean = false) {
        val ticket = compared?.ticket ?: promise?.ticket
        over(why.orEmpty(), alarm)
        if (ticket != null) {
            val _ = runCatching { service.giveUp(ticket) }
        }
    }

    /** The list from the service. One that this device has a copy of has to go on from that copy. */
    private suspend fun read(token: String): SoundList =
        soundList(service, token).also { if (own != null && (it.list.id != own.id || !it.list.knows(own.head))) untrue() }

    /** Null when there is nothing to ask for, and it is over. */
    private suspend fun ask(): String? {
        val sound = read(token)
        val me = service.me(token)
        val id = keyId(device.signKey.fromHex())
        var computer: SavedAttach? = null
        val beside = platform.beside
        // The other account's place of it does not hear of this app.
        val app = id.takeIf { !accepted }
        var said = if (withComputer) checkNotNull(beside).offer(service.address, app) else try {
            beside?.offer(service.address, app)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // A zerohead that does not answer is added later.
            null
        }
        val known = said?.let { joined(sound.list, it) }
        // Whatever it had in another account stays there, also a link from before there were lists.
        val anew = accepted && known == null
        if (known != null && accepted) {
            val _ = checkNotNull(beside).offer(service.address, id)
        }
        if (withComputer && beside != null && said != null && known == null) {
            if (anew) said = beside.offer(service.address, null, anew = true)
            if (said.computerId != null) {
                over(NOT_THIS_ACCOUNT)
                return null
            }
            // Offered in a request that nobody here saw the end of, or in the list although nobody here said
            // that a number matched.
            val key = said.hostKey.toHex()
            if (platform.secrets.get(OFFERED) != null || sound.list.hosts.any { it.record.hostKey == key && it.record.app != id }) {
                platform.takeBack(beside, service.address, anew)
                said = beside.offer(service.address, app, anew)
            }
        }
        val host = when {
            known != null -> known.copy(app = id)
            said != null && withComputer -> {
                platform.secrets.set(OFFERED, if (anew) ANEW + service.address else service.address)
                val made = service.registerComputer(token, said.serverId, said.hostKey, recordName(said.name))
                computer = SavedAttach(made.id, made.credential)
                HostRecord(said.serverId, said.hostKey.toHex(), made.id, said.epoch, recordName(said.name), said.platform, id)
            }
            else -> null
        }
        val offer = Offer(device, host).encode()
        val random = freshRandom()
        val asked = try {
            if (isNew || host == null) service.askApproval(token, commitment(offer, random), if (isNew) "device" else "host", device.name, device.platform)
            // The service holds this against the computer in the offer, and that can have another name than the app.
            else service.askApproval(token, commitment(offer, random), "host", host.name, host.platform)
        } catch (error: ServiceError) {
            drop(computer)
            throw error
        }
        promise = Promise(asked.ticket, offer, random, asked.expiresAt, if (isNew) newCredential() else null, computer, sound.accountId)
        // An app that joins a zerohead without one is not one more.
        val joins = known != null && known.app?.let(sound.list::device) == null
        _state.update { state ->
            state.copy(step = JoinStep.WAITING, on = sound.list.devices.filter { it.mayApprove }.map { shown(it.record.name) }, expiresAt = asked.expiresAt, full = me.plan.maxDevices.takeIf { me.full && isNew && !joins })
        }
        return asked.ticket
    }

    private suspend fun follow(ticket: String, view: ApprovalView) {
        when (view.state) {
            "waiting" -> if (compared != null) untrue() else _state.update { it.copy(step = JoinStep.WAITING, expiresAt = view.expiresAt) }
            "opened", "revealed", "confirmed", "approved" -> {
                val join = compared ?: compare(view)
                if (!same(join.answer, view)) untrue()
                if (view.state == "opened") {
                    val mine = promise
                    if (matched || mine == null) untrue()
                    service.reveal(ticket, mine.offer, mine.random, mine.credential)
                }
                _state.update { it.copy(step = if (matched) JoinStep.MATCHED else JoinStep.COMPARE, number = join.number, approver = shown(join.answer.name), since = join.answer.since, expiresAt = view.expiresAt) }
                if (matched && view.state == "revealed") service.confirm(ticket)
                // Nobody can approve before the press here. A service that says so is not to be believed.
                if (view.state == "approved") if (matched) finish(join, read(join.credential ?: token)) else untrue()
            }
            "refused" -> overUnlessIn("This ${platform.noun} was refused on ${_state.value.approver ?: "another device"}.")
            "expired" -> overUnlessIn("Nobody approved it within 10 minutes.")
            else -> overUnlessIn("The request is over.")
        }
    }

    /**
     * The first answer. The list is read and checked before it counts, and both are kept before this
     * device shows what it promised.
     */
    private suspend fun compare(view: ApprovalView): SavedJoin {
        spent = true
        onAnswer()
        val mine = checkNotNull(promise)
        // Nothing was shown yet, so nobody can be further than that.
        if (view.state != "opened") untrue()
        val random = view.random?.bytesOrNull()?.takeIf { it.size == 32 } ?: untrue()
        val sound = read(token)
        val listId = view.listId
        val head = view.head
        val approver = view.approver?.let(sound.list::device)?.takeIf { it.mayApprove }
        if (sound.accountId != mine.accountId || listId != sound.list.id || head == null || !sound.list.knows(head) || approver == null) untrue()
        val answer = SavedAnswer(random.toHex(), listId, head, approver.id, approver.record.name, sound.since())
        val number = approvalNumber(mine.offer, mine.random, ApprovalAnswer(answer.random, listId, head, approver.id))
        return SavedJoin(mine.ticket, mine.offer.toBase64Url(), number, mine.expiresAt, mine.credential, mine.computer, mine.accountId, answer).also { compared = it }
    }

    private fun same(first: SavedAnswer, view: ApprovalView) =
        view.random?.bytesOrNull()?.toHex() == first.random && view.listId == first.listId && view.head == first.head && view.approver == first.approver

    private suspend fun finish(join: SavedJoin, sound: SoundList) {
        val list = sound.list
        val offer = Offer.parse(join.offer.fromBase64Url())
        val device = checkNotNull(offer.device)
        val id = keyId(device.signKey.fromHex())
        val host = offer.host
        // It counts who let it in, and not whether that device may still do it.
        val holds = sound.accountId == join.accountId && list.id == join.answer.listId && list.knows(join.answer.head) && list.closed == null && list.device(id)?.record == device &&
            (!isNew || sound.signer { it is Body.Device && it.device == device } == join.answer.approver) &&
            (host == null || (list.host(host.computerId)?.record?.copy(epoch = host.epoch) == host && sound.signer { it is Body.Host && it.host.computerId == host.computerId } == join.answer.approver))
        if (!holds) untrue()
        if (join.computer != null) platform.secrets.set(OFFERED, null)
        onJoined(Joined(list, sound.entries, sound.accountId, join.credential, id, join.computer))
        promise = null
        _state.update { it.copy(step = JoinStep.DONE) }
    }

    private suspend fun over(why: String, alarm: Boolean = false) {
        drop(promise?.computer ?: compared?.computer)
        promise = null
        compared = null
        keep(null)
        _state.update { it.copy(step = JoinStep.OVER, words = why, number = null, alarm = alarm) }
    }

    /**
     * What a computer had for a request that is over: its place, which would only wait for a day, and its
     * key, which the service has seen. No list may have that key from now on.
     */
    private suspend fun drop(computer: SavedAttach?) {
        if (computer == null) return
        val _ = runCatching { service.discardComputer(computer.credential) }
        // One that does not answer is asked again before it offers anything.
        val _ = runCatching { platform.beside?.let { platform.takeBack(it, service.address) } }
    }

    private companion object {
        const val UNTRUE = "What zerohead Connect said is not what your devices said to each other, so nothing was joined. Do not try again until you know why."

        fun untrue(): Nothing = throw AccountProblem(UNTRUE)
    }
}
