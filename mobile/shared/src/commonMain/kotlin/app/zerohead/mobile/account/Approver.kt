package app.zerohead.mobile.account

import app.zerohead.mobile.connect.ApprovalView
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.connect.bytesOrNull
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.trust.ApprovalAnswer
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.Offer
import app.zerohead.mobile.trust.TrustException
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
import kotlin.time.Duration

/** How far a request from another device is, on the device that approves. */
enum class RequestStep {
    /** Somebody asks. Nothing was said back yet. */
    ASKED,

    /** This device has said its own, and the other one has not shown its keys yet. */
    OPENED,

    /** Both screens show the number. */
    COMPARE,

    /** Pressed here, and not yet on the other screen. */
    MATCHED,
    SIGNING,
    DONE,
    REFUSED,
    OVER,
}

/** What the person decides with **They match**. */
data class Decision(
    val mayApprove: Boolean = false,
    /** The [Installation.key] of the one that goes, on a full account. */
    val replaces: String? = null,
    /** Whether the agents of the one that goes stop when it comes back. */
    val stopAgents: Boolean = true,
)

data class RequestState(
    val id: String,
    /** Before the number stands there these are only what the service says. */
    val name: String,
    val system: String,
    val expiresAt: Long,
    val step: RequestStep = RequestStep.ASKED,
    val number: String? = null,
    /** An app is let in, and not only the computer of one that is here already. */
    val newDevice: Boolean = true,
    val runsAgents: Boolean = false,
    /** It is one more of what the account may have, and not the computer of a device that is in already. */
    val oneMore: Boolean = true,
    val words: String? = null,
) {
    val waits: Boolean get() = step < RequestStep.DONE
}

/**
 * The side that approves (PROTOCOL.md §17.5). It holds what the other one committed to before it says
 * anything itself, checks it, and signs only after both people pressed **They match**.
 */
class Approver internal constructor(private val platform: Platform, private val member: Member, private val pace: Duration) {
    private val service get() = member.service
    private var look: SavedLook? = null
    private var offer: Offer? = null
    private var decision: Decision? = null
    private val _state = MutableStateFlow<RequestState?>(null)
    val state: StateFlow<RequestState?> = _state.asStateFlow()

    /** Asks whether there is a request. One that is looked at here already stays as it is. */
    suspend fun check() {
        val now = _state.value
        if (!member.state.value.mayApprove || (now != null && now.waits && now.step != RequestStep.ASKED)) return
        val view = service.approval(member.credential)
        if (view == null || view.state !in OPEN) {
            if (now?.waits == true) _state.value = null
            return
        }
        if (view.id == now?.id && now.step != RequestStep.ASKED) return
        val mine = look ?: platform.saved<SavedLook>(LOOKING)
        if (view.state == "waiting") _state.value = asked(view)
        // Begun here before the app was closed. Without what was kept then the number would prove nothing.
        else if (view.approver == member.state.value.saved.keyId && mine?.id == view.id) {
            look = mine
            _state.value = asked(view).copy(step = RequestStep.OPENED)
        } else if (now?.waits == true) _state.value = null
    }

    /** The person looks at it: this device says its own, and the number follows. */
    suspend fun open() {
        val request = _state.value ?: return
        if (request.step != RequestStep.ASKED) return
        member.sync()
        val view = service.approval(member.credential)?.takeIf { it.id == request.id } ?: throw AccountProblem(GONE)
        if (view.state != "waiting") {
            // What was said before arrived, and only its answer was lost.
            if (view.state !in OPEN || view.approver != member.state.value.saved.keyId || look?.id != view.id) throw AccountProblem(GONE)
            _state.value = asked(view).copy(step = RequestStep.OPENED)
            return
        }
        val list = member.state.value.list
        val said = SavedLook(view.id, view.commitment ?: throw AccountProblem(BROKEN), freshRandom().toBase64Url(), list.id, list.head)
        platform.save(LOOKING, said)
        look = said
        service.openApproval(member.credential, view.id, said.random.fromBase64Url(), list.id, list.head)
        _state.value = asked(view).copy(step = RequestStep.OPENED)
        // How many devices there are decides whether one has to go.
        val _ = runCatching { member.refresh() }
    }

    /** Goes on until it is done or over. */
    suspend fun run() {
        while (_state.value.let { it != null && it.waits && it.step != RequestStep.ASKED }) {
            try {
                follow(service.approval(member.credential))
            } catch (error: CancellationException) {
                throw error
            } catch (error: AccountProblem) {
                stop(error.message.orEmpty())
            } catch (_: TrustException) {
                stop(BROKEN)
            } catch (error: Exception) {
                _state.update { it?.copy(words = error.accountTrouble()) }
            }
            if (_state.value.let { it != null && it.waits }) delay(pace)
        }
    }

    /** **They match**, on this side. It is signed once the other one was pressed too. */
    fun theyMatch(decision: Decision) {
        if (_state.value?.step != RequestStep.COMPARE) return
        this.decision = decision
        _state.update { it?.copy(step = RequestStep.MATCHED, words = null) }
    }

    /** **This was not me**, or the numbers differ. */
    suspend fun refuse() {
        val request = _state.value ?: return
        if (request.step >= RequestStep.SIGNING) return
        try {
            service.refuse(member.credential, request.id)
        } catch (error: ServiceError) {
            if (error.code !in listOf("approval_expired", "approval_state", "approval_not_found")) throw error
        }
        forget()
        _state.value = request.copy(step = RequestStep.REFUSED, number = null, words = null)
    }

    /** Puts away what is over. */
    fun close() {
        if (_state.value?.waits != true) _state.value = null
    }

    private fun asked(view: ApprovalView) = RequestState(view.id, shown(view.name.orEmpty()), view.platform.orEmpty(), view.expiresAt, newDevice = view.kind != "host", runsAgents = view.kind == "host")

    private suspend fun follow(view: ApprovalView?) {
        val mine = checkNotNull(look)
        val request = _state.value ?: return
        if (view == null || view.id != mine.id || view.state !in OPEN) {
            if (view?.id == mine.id && view.state == "approved") return done()
            return stop(if (view?.state == "cancelled") "It was stopped on the other device." else GONE)
        }
        if (view.state != "revealed" && view.state != "confirmed") return
        val known = offer ?: read(mine, view).also { read ->
            offer = read
            val device = read.device
            _state.value = request.copy(
                step = RequestStep.COMPARE,
                // From here on it is what the number stands for, and not what the service says.
                name = shown(device?.name ?: checkNotNull(read.host).name),
                system = device?.platform ?: checkNotNull(read.host).platform,
                newDevice = device?.let { member.state.value.list.device(keyId(it.signKey.fromHex())) == null } == true,
                runsAgents = read.host != null,
                oneMore = device?.let { member.state.value.list.device(keyId(it.signKey.fromHex())) == null } != false,
                number = approvalNumber(read.encode(), checkNotNull(view.random).fromBase64Url(), ApprovalAnswer(mine.random.fromBase64Url().toHex(), mine.listId, mine.head, member.state.value.saved.keyId)),
            )
        }
        val choice = decision
        if (view.state == "confirmed" && choice != null) sign(mine, known, choice)
    }

    private suspend fun read(mine: SavedLook, view: ApprovalView): Offer {
        val bytes = view.offer?.bytesOrNull() ?: throw AccountProblem(BROKEN)
        val random = view.random?.bytesOrNull()?.takeIf { it.size == 32 } ?: throw AccountProblem(BROKEN)
        if (commitment(bytes, random) != mine.commitment) throw AccountProblem(BROKEN)
        val offer = Offer.parse(bytes)
        val device = offer.device
        val id = device?.let { keyId(it.signKey.fromHex()) }
        // A computer belongs to the app that offers it, and an app that is here already is the one we know.
        if (offer.host?.app != null && offer.host.app != id) throw AccountProblem(BROKEN)
        val known = id?.let { member.state.value.list.device(it) }
        if (known != null && (known.record != device || offer.host == null)) throw AccountProblem(BROKEN)
        return offer
    }

    private suspend fun sign(mine: SavedLook, offer: Offer, choice: Decision) {
        _state.update { it?.copy(step = RequestStep.SIGNING, words = null) }
        try {
            // This device signs, so it cannot be the one that goes.
            val goes = member.state.value.installations.firstOrNull { it.key == choice.replaces && it.device?.id != member.state.value.saved.keyId }
            val device = offer.device
            val id = device?.let { keyId(it.signKey.fromHex()) }
            val isNew = id != null && member.state.value.list.device(id) == null
            // Only a device can be swapped in one entry. Anything else has to go first to make room.
            val swap = goes?.device?.id?.takeIf { isNew }
            if (goes != null && swap == null) take(goes, choice.stopAgents)
            member.change("Approve ${_state.value?.name}", { service.approve(member.credential, mine.id, it) }) { list ->
                buildList {
                    if (device != null && list.device(checkNotNull(id)) == null) add(Body.Device(device, choice.mayApprove, swap?.takeIf { list.device(it) != null }))
                    val host = offer.host
                    if (host != null && list.host(host.computerId) == null) add(hostEntry(list, host))
                }
            }
            done()
            if (swap != null && goes.hosts.isNotEmpty()) try {
                member.remove(emptySet(), goes.hosts.mapTo(mutableSetOf()) { it.record.computerId }, choice.stopAgents)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _state.update { it?.copy(words = "${shown(goes.name)} is out, but the zerohead on it is still in your list. Remove it there.") }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if ((error as? ServiceError)?.code in listOf("approval_expired", "approval_not_found")) return stop(error.accountTrouble())
            // Nothing was signed, or nobody took it. The person decides again.
            decision = null
            _state.update { it?.copy(step = RequestStep.COMPARE, words = error.accountTrouble()) }
        }
    }

    private suspend fun take(goes: Installation, stopAgents: Boolean) =
        member.remove(setOfNotNull(goes.device?.id), goes.hosts.mapTo(mutableSetOf()) { it.record.computerId }, stopAgents)

    private suspend fun done() {
        forget()
        _state.update { it?.copy(step = RequestStep.DONE, words = null) }
        val _ = runCatching { member.refresh() }
    }

    /** Over for a reason of our own: the other side is told too. */
    private suspend fun stop(why: String) {
        val id = look?.id
        forget()
        _state.update { it?.copy(step = RequestStep.OVER, number = null, words = why) }
        if (id != null && why == BROKEN) {
            val _ = runCatching { service.refuse(member.credential, id) }
        }
    }

    private suspend fun forget() {
        look = null
        offer = null
        decision = null
        platform.save<SavedLook>(LOOKING, null)
    }

    private companion object {
        val OPEN = setOf("waiting", "opened", "revealed", "confirmed")
        const val GONE = "The request is over. If it was you, start it again there."
        const val BROKEN = "What arrived is not what the other device promised, so it was refused. Someone may be interfering with zerohead Connect. Do not approve anything until you know why."
    }
}
