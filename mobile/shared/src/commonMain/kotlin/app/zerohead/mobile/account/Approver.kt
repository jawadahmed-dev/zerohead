package app.zerohead.mobile.account

import app.zerohead.mobile.connect.ApprovalView
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.connect.bytesOrNull
import app.zerohead.mobile.trust.ApprovalAnswer
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.Hex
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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
    /** The zerohead on the one that goes leaves the account too. On a full account there is no room otherwise. */
    val withComputers: Boolean = true,
    /** Whether the agents of the one that goes stop when it comes back. */
    val stopAgents: Boolean = true,
)

data class RequestState(
    val id: String,
    val expiresAt: Long,
    val step: RequestStep = RequestStep.ASKED,
    /**
     * What the number stands for, from the other device itself. Empty before [number] is there: until then
     * only the service has said a name, and that one is not shown.
     */
    val name: String = "",
    val system: String = "",
    val number: String? = null,
    /** An app is let in, and not only the computer of one that is here already. */
    val newDevice: Boolean = true,
    val runsAgents: Boolean = false,
    /** A zerohead that is in the list already, and that the app joins. */
    val joins: String? = null,
    /** A computer that this one takes the place of. */
    val moves: String? = null,
    /** An app that goes in any case, because the new one is on the same computer. */
    val instead: String? = null,
    /** The other computers that [instead] set up. They stay in the account, and their agents go on. */
    val stay: List<String> = emptyList(),
    /** It would be one more of what the account may have, so on a full one another has to go. */
    val oneMore: Boolean = true,
    val words: String? = null,
    /** Somebody may be between the devices. */
    val alarm: Boolean = false,
) {
    val waits: Boolean get() = step < RequestStep.DONE
}

/**
 * The side that approves (PROTOCOL.md §17.5). It holds what the other one promised before it says anything
 * itself, says one random value for a request, and makes the number once, from its own values. It signs
 * only after both people pressed **They match**. None of it is kept: a request that was begun before the
 * app was closed is refused.
 */
class Approver internal constructor(
    private val member: Member,
    private val pace: Duration,
    /** Where a no goes on being said until the service has heard it. Nothing on the screen ends it. */
    private val scope: CoroutineScope,
) {
    /** What this device said about one request, and what the other had promised by then. */
    private class Said(val id: String, val commitment: Hex, val random: ByteArray, val listId: Hex, val head: Hex, val approver: Hex)

    /** What the other one showed, once it was found to be what it promised. */
    private class Shown(val offer: Offer, val bytes: String, val random: String)

    private val service get() = member.service
    private val self get() = member.state.value.saved.keyId
    private var said: Said? = null
    private var shownOffer: Shown? = null
    private var decision: Decision? = null

    /** What was refused here. Whatever the service still says about these changes nothing any more. */
    private val refused = mutableSetOf<String>()
    private val _state = MutableStateFlow<RequestState?>(null)
    val state: StateFlow<RequestState?> = _state.asStateFlow()

    /** Asks whether there is a request. One that is looked at here already stays as it is. */
    suspend fun check() {
        val now = _state.value
        if (!member.state.value.mayApprove || (now != null && now.waits && now.step != RequestStep.ASKED)) return
        val view = service.approval(member.credential)
        // The person or another look was faster, and what was asked before that is old.
        if (_state.value != now) return
        if (view == null || view.state !in OPEN) {
            if (now?.waits == true) _state.value = null
            return
        }
        if (view.id in refused || (view.id == now?.id && now.step != RequestStep.ASKED)) return
        when {
            view.state == "waiting" -> _state.value = asked(view)
            // Only the answer to what this device said was lost.
            view.id == said?.id -> _state.value = asked(view).copy(step = RequestStep.OPENED)
            // Signed already, and on its way.
            view.approver != self || view.id == member.state.value.saved.sent?.approvalId -> if (now?.waits == true) _state.value = null
            else -> {
                sayNo(view.id)
                _state.value = asked(view).copy(step = RequestStep.OVER, words = "zerohead was closed in between, so the number would prove nothing. If it was you, start it again on the other device.")
            }
        }
    }

    /** The person looks at it: this device says its own, and the number follows. */
    suspend fun open() {
        val request = _state.value ?: return
        if (request.step != RequestStep.ASKED) return
        // Said once for a request. The same again when nobody knows whether it arrived.
        val mine = said?.takeIf { it.id == request.id } ?: run {
            member.confirmSame()
            val view = service.approval(member.credential)?.takeIf { it.id == request.id && it.state == "waiting" } ?: throw AccountProblem(GONE)
            val list = member.state.value.list
            Said(view.id, view.commitment ?: throw AccountProblem(BROKEN), freshRandom(), list.id, list.head, self).also {
                forget()
                said = it
            }
        }
        try {
            service.openApproval(member.credential, mine.id, mine.random, mine.listId, mine.head)
        } catch (error: ServiceError) {
            // It arrived the time before. Whether with these values is looked at next.
            if (error.code != "approval_state") throw error
        }
        _state.update { it?.copy(step = RequestStep.OPENED) }
        // How many devices there are decides whether one has to go.
        val _ = runCatching { member.refresh() }
    }

    /** Goes on until it is done or over. */
    suspend fun run() {
        while (_state.value.let { it != null && it.waits && it.step != RequestStep.ASKED }) {
            try {
                val view = service.approval(member.credential)
                // Refused while it was asked.
                if (said != null) follow(view)
            } catch (error: CancellationException) {
                throw error
            } catch (error: AccountProblem) {
                stop(error.message.orEmpty(), tell = true)
            } catch (_: TrustException) {
                stop(BROKEN, tell = true)
            } catch (error: Exception) {
                _state.update { if (it?.waits == true) it.copy(words = error.accountTrouble()) else it }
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

    /**
     * **This was not me**, or [differ]: the numbers are different. It counts from here on, whether the service
     * can be told or not, because nothing is signed any more. The service then ends the sign-in that asked.
     */
    fun refuse(differ: Boolean = false) {
        val request = _state.value ?: return
        if (request.step >= RequestStep.SIGNING) return
        forget()
        // An earlier try was signed and not taken. It is still good, so the person has to know.
        val signed = member.state.value.saved.refused.any { it.approvalId == request.id }
        val words = "You had said yes before, and that was signed already. If ${request.name} is ever in your list of devices, remove it there. You are told when it is."
        _state.value = request.copy(step = RequestStep.REFUSED, number = null, words = words.takeIf { signed }, alarm = differ)
        sayNo(request.id)
    }

    private fun sayNo(id: String) {
        if (!refused.add(id)) return
        scope.launch {
            // A request does not last longer than that.
            withTimeoutOrNull(11.minutes) {
                while (!heard(id)) delay(pace * 5)
            }
        }
    }

    private suspend fun heard(id: String): Boolean = try {
        service.refuse(member.credential, id)
        true
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        (error as? ServiceError)?.code in listOf("approval_expired", "approval_state", "approval_not_found")
    }

    /** Puts away what is over. */
    fun close() {
        if (_state.value?.waits != true) _state.value = null
    }

    private fun asked(view: ApprovalView) = RequestState(view.id, view.expiresAt)

    private suspend fun follow(view: ApprovalView?) {
        val mine = checkNotNull(said)
        val request = _state.value ?: return
        if (view == null || view.id != mine.id || view.state !in OPEN) {
            // The service only shows a request that is open. What became of an entry that was signed here is in the
            // list, and only the list says who is in.
            if (decision != null) {
                member.sync()
                if (shownOffer?.offer?.isIn(member.state.value.list) == true) return done()
            }
            if (view?.id == mine.id && view.state == "approved") throw AccountProblem(UNSAID)
            return stop(GONE)
        }
        // The service carries all of it, so every time it has to be what was said here.
        if (view.state == "waiting" || view.commitment != mine.commitment || view.approver != mine.approver || view.listId != mine.listId || view.head != mine.head ||
            view.approverRandom?.bytesOrNull()?.contentEquals(mine.random) != true
        ) throw AccountProblem(BROKEN)
        if (view.state == "opened") {
            if (shownOffer != null) throw AccountProblem(BROKEN)
            return
        }
        val known = shownOffer ?: run {
            val offered = read(mine, view)
            val next = compare(request, mine, offered)
            // Refused in between.
            if (said !== mine) return
            shownOffer = offered
            _state.value = next
            offered
        }
        if (view.offer != known.bytes || view.random != known.random) throw AccountProblem(BROKEN)
        val choice = decision
        if (view.state == "confirmed" && choice != null) sign(mine, known.offer, choice)
    }

    private suspend fun read(mine: Said, view: ApprovalView): Shown {
        val offered = view.offer ?: throw AccountProblem(BROKEN)
        val said = view.random ?: throw AccountProblem(BROKEN)
        val bytes = offered.bytesOrNull() ?: throw AccountProblem(BROKEN)
        val random = said.bytesOrNull()?.takeIf { it.size == 32 } ?: throw AccountProblem(BROKEN)
        if (commitment(bytes, random) != mine.commitment) throw AccountProblem(BROKEN)
        val offer = Offer.parse(bytes)
        val id = offer.deviceId()
        // A computer belongs to the app that offers it, and an app that is here already is the one we know.
        if (offer.host?.app != null && offer.host.app != id) throw AccountProblem(BROKEN)
        val known = id?.let { member.state.value.list.device(it) }
        if (known != null && (known.record != offer.device || offer.host == null)) throw AccountProblem(BROKEN)
        return Shown(offer, offered, said)
    }

    private suspend fun compare(request: RequestState, mine: Said, shown: Shown): RequestState {
        val list = member.state.value.list
        val (device, host) = shown.offer
        val id = shown.offer.deviceId()
        val before = host?.let { list.hostOfServer(it.serverId) }?.record
        val joins = before != null && before.computerId == host.computerId
        // An app that is still in the list keeps its zerohead, so another one on that computer replaces it.
        val instead = before?.app?.takeIf { joins && it != id }?.let(list::device)
        if (instead?.id == self) throw AccountProblem("It is on the same computer as this app, so it was not let in. Use this one.")
        val devices = list.devices.mapTo(mutableSetOf()) { it.id }
        val apps = list.hosts.map { it.record.app }
        val devicesAfter = devices + listOfNotNull(id) - listOfNotNull(instead?.id).toSet()
        val appsAfter = list.hosts.filter { it.record != before }.map { it.record.app } + listOfNotNull(host).map { it.app }
        return request.copy(
            step = RequestStep.COMPARE,
            name = shown(device?.name ?: checkNotNull(host).name),
            system = device?.platform ?: checkNotNull(host).platform,
            newDevice = id != null && list.device(id) == null,
            runsAgents = host != null,
            joins = before?.name?.takeIf { joins }?.let(::shown),
            moves = before?.name?.takeIf { !joins }?.let(::shown),
            instead = instead?.record?.name?.let(::shown),
            stay = if (instead == null) emptyList() else list.hosts.filter { it.record.app == instead.id && it.record.computerId != host.computerId }.map { shown(it.record.name) },
            // Whether it is one more, by the rule of §18.4. How many there are is only the service's to say.
            oneMore = counted(devicesAfter, appsAfter) > counted(devices, apps),
            number = approvalNumber(checkNotNull(shown.bytes.bytesOrNull()), checkNotNull(shown.random.bytesOrNull()), ApprovalAnswer(mine.random.toHex(), mine.listId, mine.head, mine.approver)),
        )
    }

    private suspend fun Offer.deviceId(): Hex? = device?.let { keyId(it.signKey.fromHex()) }

    /** The epoch of a computer is the list's to say. */
    private suspend fun Offer.isIn(list: TrustList): Boolean =
        (device == null || deviceId()?.let(list::device)?.record == device) && (host == null || list.host(host.computerId)?.record?.copy(epoch = host.epoch) == host)

    private suspend fun sign(mine: Said, offer: Offer, choice: Decision) {
        _state.update { it?.copy(step = RequestStep.SIGNING, words = null) }
        try {
            val device = offer.device
            val host = offer.host
            val id = offer.deviceId()
            val list = member.state.value.list
            val isNew = id != null && list.device(id) == null
            val instead = host?.let { list.host(it.computerId) }?.record?.app?.takeIf { it != id && list.device(it) != null }
            // This device signs, so it cannot be the one that goes.
            val goes = member.state.value.installations.firstOrNull { it.key == (instead ?: choice.replaces) && it.device?.id != self }
            // Only a device can be swapped in one entry. Anything else has to go first to make room.
            val swap = goes?.device?.id?.takeIf { isNew }
            // Its computers go in the same step, when the person said so. An app that is only replaced on its
            // own computer keeps the others in the account.
            val computers = if (instead != null) emptyList() else goes?.hosts.orEmpty().map { it.record.computerId }.filter { (choice.withComputers || goes?.device == null) && it != host?.computerId }
            if (goes != null && swap == null) member.remove(setOfNotNull(goes.device?.id), computers.toSet(), choice.stopAgents)
            // All entries with one question to the person.
            member.change("Approve ${_state.value?.name}", approvalId = mine.id) { now ->
                buildList {
                    if (device != null && now.device(checkNotNull(id)) == null) add(Body.Device(device, choice.mayApprove, swap?.takeIf { now.device(it) != null }))
                    if (swap != null) for (one in computers) if (now.host(one) != null) add(Body.RemoveHost(one, choice.stopAgents))
                    host?.let { hostEntry(now, it) }?.takeIf { it.host != now.host(it.host.computerId)?.record }?.let(::add)
                }
            }
            done()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if ((error as? ServiceError)?.code in listOf("approval_expired", "approval_not_found")) return stop(error.accountTrouble())
            // Signed, and nobody knows whether it arrived. The same bytes go out again, so the decision stands.
            if (member.state.value.saved.sent?.approvalId == mine.id) return _state.update { it?.copy(words = error.accountTrouble()) }
            // Nothing was signed, or nobody took it. The person decides again.
            decision = null
            val full = (error as? ServiceError)?.code == "plan_limit_exceeded"
            if (full) {
                val _ = runCatching { member.refresh() }
            }
            _state.update { it?.copy(step = RequestStep.COMPARE, words = error.accountTrouble(), oneMore = it.oneMore || full) }
        }
    }

    private suspend fun done() {
        forget()
        _state.update { it?.copy(step = RequestStep.DONE, words = null) }
        val _ = runCatching { member.refresh() }
    }

    /** [tell]: for a reason of our own, so the other side is told. */
    private fun stop(why: String, tell: Boolean = false) {
        if (_state.value?.waits != true) return
        val id = said?.id
        val alarm = why == BROKEN || why == UNSAID
        forget()
        _state.update { it?.copy(step = RequestStep.OVER, number = null, words = why, alarm = alarm) }
        if (id != null && tell) sayNo(id)
    }

    private fun forget() {
        said = null
        shownOffer = null
        decision = null
    }

    private companion object {
        /** Every computer, and every app without one. */
        fun counted(devices: Set<Hex>, apps: List<Hex?>) = apps.size + devices.count { it !in apps }

        val OPEN = setOf("waiting", "opened", "revealed", "confirmed")
        const val GONE = "The request is over. If it was you, start it again there."
        const val UNSAID = "zerohead Connect says that the other device is in your account, but your list of devices does not say so. Do not approve anything until you know why."
        const val BROKEN = "What arrived is not what the other device promised, so it was refused. Do not approve anything until you know why."
    }
}
