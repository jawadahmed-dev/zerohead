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
import app.zerohead.mobile.trust.DeviceRecord
import app.zerohead.mobile.trust.HostRecord
import app.zerohead.mobile.trust.Offer
import app.zerohead.mobile.trust.TrustException
import app.zerohead.mobile.trust.TrustList
import app.zerohead.mobile.trust.approvalNumber
import app.zerohead.mobile.trust.commitment
import app.zerohead.mobile.trust.fromHex
import app.zerohead.mobile.trust.keyId
import app.zerohead.mobile.trust.toHex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration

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
    /** Names of the devices that can approve, as the service has them. */
    val on: List<String> = emptyList(),
    /** The one that looks at it. */
    val approver: String? = null,
    val number: String? = null,
    val expiresAt: Long? = null,
    /** The account has as many devices as it can have: set to how many. */
    val full: Int? = null,
    /** Why it is over, or what does not work at the moment. */
    val words: String? = null,
)

/** Let in: the list as it was checked, and the credential that is this device's from now on. */
internal class Joined(val list: TrustList, val entries: List<String>, val accountId: String, val credential: String?, val keyId: String?, val computer: Pair<String, String>?)

/**
 * The side that asks to be let in (PROTOCOL.md §17.5). It says which keys it has before it hears
 * anything of the other side, takes one answer and no second one, and believes the list that comes back
 * only when it is the one whose number was compared.
 *
 * [token] is the session of somebody who signed in, or the credential of an app that is in the list and
 * adds its computer ([existing]).
 */
class Joiner internal constructor(
    private val platform: Platform,
    private val service: AccountService,
    private val token: String,
    private val name: String,
    private val existing: DeviceRecord?,
    private val pace: Duration,
    saved: SavedJoin?,
    private val keep: suspend (SavedJoin?) -> Unit,
    private val onJoined: suspend (Joined) -> Unit,
) {
    private val turn = Mutex()
    private var held: SavedJoin? = saved
    private val _state = MutableStateFlow(JoinState())
    val state: StateFlow<JoinState> = _state.asStateFlow()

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
            val join = held ?: ask()
            follow(join, service.myApproval(join.ticket))
            if (goesOn) _state.update { it.copy(words = null) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: ServiceError) {
            when (error.code) {
                // Somebody was faster on the way. The next look says how it is.
                "approval_state" -> Unit
                else -> if (error.status == 401 && held != null) over("The request is over. Start it again.") else if (error.status < 500) over(error.accountTrouble()) else _state.update { it.copy(words = error.accountTrouble()) }
            }
        } catch (error: AccountProblem) {
            end(error.message)
        } catch (_: TrustException) {
            end(UNTRUE)
        } catch (error: app.zerohead.mobile.platform.SigningRefused) {
            over(error.message.orEmpty())
        } catch (error: Exception) {
            _state.update { it.copy(words = error.accountTrouble()) }
        }
    }

    /** **They match**, on this side. */
    suspend fun theyMatch() = turn.withLock {
        val join = held ?: return@withLock
        if (_state.value.step != JoinStep.COMPARE) return@withLock
        // Kept first: from here on what comes back may be believed. When the service cannot be told
        // now, the next look says it again.
        hold(join.copy(matched = true))
        _state.update { it.copy(step = JoinStep.MATCHED) }
        try {
            service.confirm(join.ticket)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            _state.update { it.copy(words = error.accountTrouble().takeIf { (error as? ServiceError)?.code != "approval_state" }) }
        }
    }

    /** Asks no longer. [why] is null when the person only changed their mind. */
    suspend fun giveUp(why: String? = null) = turn.withLock { if (goesOn) end(why) }

    private suspend fun end(why: String?) {
        val join = held
        over(why ?: "You stopped it.")
        if (join != null) {
            val _ = runCatching { service.giveUp(join.ticket) }
        }
    }

    private suspend fun ask(): SavedJoin {
        val (entries, _) = wholeList(service, token)
        val list = TrustList.verify(entries.map { it.bytesOrNull() ?: throw AccountProblem(UNTRUE) })
        val me = service.me(token)
        val device = existing ?: platform.freshDevice("Set up this ${platform.noun}")
        val beside = platform.beside.takeIf { withComputer }
        val host = beside?.offer(service.address)
        val computer = host?.let { service.registerComputer(token, it.serverId, it.hostKey, recordName(it.name)) }
        val offer = Offer(
            device,
            host?.let { HostRecord(it.serverId, it.hostKey.toHex(), checkNotNull(computer).id, it.epoch, recordName(it.name), it.platform, keyId(device.signKey.fromHex())) },
        ).encode()
        val random = freshRandom()
        val asked = service.askApproval(token, commitment(offer, random), if (existing == null) "device" else "host", recordName(name), platform.system)
        val join = SavedJoin(
            asked.ticket, offer.toBase64Url(), random.toBase64Url(), asked.expiresAt,
            credential = if (existing == null) newCredential() else null, computerId = computer?.id, computerCredential = computer?.credential,
        )
        hold(join)
        _state.update { state ->
            state.copy(step = JoinStep.WAITING, on = list.devices.filter { it.mayApprove }.map { shown(it.record.name) }, expiresAt = asked.expiresAt, full = me.plan.maxDevices.takeIf { me.full && existing == null })
        }
        return join
    }

    /** Whether the zerohead on this computer is asked for in the same step. */
    internal var withComputer = existing != null

    private suspend fun follow(join: SavedJoin, view: ApprovalView) {
        when (view.state) {
            "waiting" -> _state.update { it.copy(step = JoinStep.WAITING, expiresAt = view.expiresAt) }
            "opened", "revealed", "confirmed", "approved" -> {
                val known = answer(join, view)
                if (view.state == "opened") service.reveal(join.ticket, join.offer.fromBase64Url(), join.random.fromBase64Url(), join.credential)
                val number = approvalNumber(join.offer.fromBase64Url(), join.random.fromBase64Url(), ApprovalAnswer(known.random, known.listId, known.head, known.approver))
                val matched = held?.matched == true
                _state.update { it.copy(step = if (matched) JoinStep.MATCHED else JoinStep.COMPARE, number = number, approver = shown(known.name), expiresAt = view.expiresAt) }
                if (matched && view.state == "revealed") service.confirm(join.ticket)
                // Nobody can approve before the press here. A service that says so is not to be believed.
                if (view.state == "approved") if (matched) finish(checkNotNull(held), known) else throw AccountProblem(UNTRUE)
            }
            "refused" -> over("This ${platform.noun} was refused on ${view.approverName?.let(::shown) ?: "another device"}.")
            "expired" -> over("Nobody approved it within 10 minutes.")
            else -> over("The request is over.")
        }
    }

    /** What the other side said. The first time it is kept, and later it may not be anything else. */
    private suspend fun answer(join: SavedJoin, view: ApprovalView): SavedAnswer {
        val random = view.random?.bytesOrNull()?.takeIf { it.size == 32 }?.toHex() ?: throw AccountProblem(UNTRUE)
        val said = SavedAnswer(random, hash(view.listId), hash(view.head), hash(view.approver), view.approverName.orEmpty())
        val known = join.answer
        if (known != null) {
            if (known.copy(name = "") != said.copy(name = "")) throw AccountProblem(UNTRUE)
            return known
        }
        hold(join.copy(answer = said))
        return said
    }

    private suspend fun finish(join: SavedJoin, answer: SavedAnswer) {
        val (entries, accountId) = wholeList(service, join.credential ?: token)
        val list = TrustList.verify(entries.map { it.bytesOrNull() ?: throw AccountProblem(UNTRUE) })
        val offer = Offer.parse(join.offer.fromBase64Url())
        val device = checkNotNull(offer.device)
        val id = keyId(device.signKey.fromHex())
        val host = offer.host
        val holds = list.id == answer.listId && list.knows(answer.head) && list.device(answer.approver)?.mayApprove == true &&
            list.closed == null && list.accountId == accountId && list.service == service.address && list.device(id)?.record == device &&
            (host == null || list.host(host.computerId)?.record?.copy(epoch = host.epoch) == host)
        if (!holds) throw AccountProblem(UNTRUE)
        onJoined(Joined(list, entries, accountId, join.credential, id, host?.let { it.computerId to checkNotNull(join.computerCredential) }))
        held = null
        _state.update { it.copy(step = JoinStep.DONE) }
    }

    private suspend fun over(why: String) {
        held = null
        keep(null)
        _state.update { it.copy(step = JoinStep.OVER, words = why, number = null) }
    }

    private suspend fun hold(join: SavedJoin) {
        keep(join)
        held = join
    }

    private companion object {
        const val UNTRUE = "What came back is not what you compared, so nothing was joined. Someone may be interfering with zerohead Connect. Try again later."
        val HASH = Regex("[0-9a-f]{64}")

        fun hash(text: String?): String = text?.takeIf(HASH::matches) ?: throw AccountProblem(UNTRUE)
    }
}
