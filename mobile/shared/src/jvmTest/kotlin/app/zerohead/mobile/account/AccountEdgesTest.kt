package app.zerohead.mobile.account

import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.ConnectDevice
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.P256
import app.zerohead.mobile.crypto.SigningKey
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.data.WireJson
import app.zerohead.mobile.platform.Confirmation
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.platform.SigningKeyStore
import app.zerohead.mobile.platform.SigningRefused
import app.zerohead.mobile.rpc.LostError
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.DeviceRecord
import app.zerohead.mobile.trust.HostRecord
import app.zerohead.mobile.trust.Offer
import app.zerohead.mobile.trust.keyId
import app.zerohead.mobile.trust.recoveryKey
import app.zerohead.mobile.trust.sign
import app.zerohead.mobile.trust.toHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val EMAIL = "jo@acme.example"
private const val PASSWORD = "correct horse"

/** What an account keeps and signs when an answer is missing, plain or late. */
class AccountEdgesTest {
    private class World(val scope: CoroutineScope) {
        val service = StandInConnect()
        val computers = Computers(service)

        fun device(name: String, system: String = "android", beside: ServerBeside? = null) =
            MemoryPlatform(SERVICE, service = service.engine, deviceName = name, system = system, beside = beside).let { it to account(it) }

        fun account(platform: Platform) = Account(platform, scope, computers, 5.milliseconds, { service.now() })

        suspend fun first(name: String = "Pixel 9"): Pair<MemoryPlatform, Account> = device(name).also { (_, account) ->
            account.signUp(EMAIL, PASSWORD)
            account.entering().confirmEmail("123456")
        }

        suspend fun ask(on: Account, name: String, system: String = "windows", beside: ServerBeside? = null): Triple<MemoryPlatform, Account, Joiner> {
            val (platform, account) = device(name, system, beside)
            account.signIn(EMAIL, PASSWORD)
            val joiner = account.joiner()
            joiner.until(JoinStep.WAITING)
            on.look(on.member!!)
            on.openRequest()
            joiner.until(JoinStep.COMPARE)
            on.request(RequestStep.COMPARE)
            return Triple(platform, account, joiner)
        }

        fun Account.joiner(): Joiner = assertIs<EnterStep.Approve>(entering().step.value).joiner.also { joiner -> scope.launch { joiner.run() } }

        /** Some time for something that should not happen. */
        suspend fun unless(happened: () -> Boolean) {
            val _ = withTimeoutOrNull(3.seconds) { while (!happened()) delay(5) }
        }
    }

    private fun world(test: suspend World.() -> Unit) = runBlocking {
        withTimeout(60.seconds) {
            val scope = CoroutineScope(coroutineContext + Job())
            // Also after a failure, or what still asks every few milliseconds keeps the test from ending.
            try {
                World(scope).test()
            } finally {
                withContext(NonCancellable) { scope.coroutineContext[Job]!!.cancelAndJoin() }
            }
        }
    }

    private fun JsonObject.put(name: String, value: Any?): JsonObject = JsonObject(this + of(name to value))

    private fun JsonObject.state(from: String, to: String): JsonObject {
        val approval = this["approval"] as? JsonObject ?: return this
        return if (approval["state"] == JsonPrimitive(from)) put("approval", approval.put("state", to)) else this
    }

    @Test
    fun aNoAfterAYesHoldsWithoutTheService() = world {
        val (platform, phone) = first()
        val (_, laptop, joiner) = ask(phone, "Laptop")
        val approver = phone.approver!!
        approver.theyMatch(Decision())
        service.block = "POST /v1/approvals/${service.approval!!.id}/refuse"
        val no = runCatching { approver.refuse() }.exceptionOrNull()
        val asked = platform.signingKeys.asked.size
        joiner.theyMatch()
        unless { (service.list?.size ?: 0) > 1 }
        assertEquals(1, service.list?.size, "after a no that gave $no: step ${approver.state.value?.step}, questions ${platform.signingKeys.asked.drop(asked)}, laptop in ${laptop.member != null}")
    }

    /** The service hears of a no later, also when the person has gone on to something else. */
    @Test
    fun aNoIsSaidUntilItIsHeard() = world {
        val (_, phone) = first()
        val (_, laptop, joiner) = ask(phone, "Laptop")
        val approver = phone.approver!!
        val path = "POST /v1/approvals/${service.approval!!.id}/refuse"
        service.block = path
        approver.refuse()
        assertEquals(RequestStep.REFUSED, approver.state.value?.step)
        approver.close()
        phone.looking = false
        // It still waits there, and is not asked about again here.
        phone.look(phone.member!!)
        assertNull(approver.state.value)
        assertEquals("revealed", service.approval!!.state)
        service.block = null
        eventually("the no to arrive") { service.approval!!.state == "refused" }
        joiner.until(JoinStep.OVER)
        assertNull(laptop.member)
    }

    @Test
    fun aNoAfterASignatureHolds() = world {
        val (_, phone) = first()
        val (_, laptop, joiner) = ask(phone, "Laptop")
        val approver = phone.approver!!
        var signed: List<String>? = null
        service.lie = { path, answer ->
            if (path == "POST /v1/trust/check") service.refuseWith = "somehow"
            if (path.endsWith("/approve")) signed = phone.member!!.state.value.saved.sent?.entries
            if (path == "GET /v1/approvals/mine") answer.state("refused", "confirmed") else answer
        }
        joiner.theyMatch()
        approver.theyMatch(Decision())
        eventually("the answer") { approver.state.value?.words != null }
        assertEquals(RequestStep.COMPARE, approver.state.value?.step)
        approver.refuse()
        assertEquals(RequestStep.REFUSED, approver.state.value?.step)
        service.lie = null
        service.refuseWith = null
        service.force(checkNotNull(signed).single().fromBase64Url(), "Laptop")
        unless { laptop.member != null }
        phone.member!!.sync()
        // What was signed before the no cannot be taken back, so the person was told then and is told now.
        assertTrue("remove it there" in approver.state.value?.words.orEmpty())
        val told = phone.member!!.state.value.saved.turnedUp.single()
        assertEquals("Laptop", told.letIn())
        phone.member!!.putTurnedUpAway()
        phone.member!!.remove(setOf(service.list!!.devices.last().id))
        assertEquals(listOf("Pixel 9"), service.list!!.devices.map { it.record.name })
    }

    /** The service says that there is no list, and names a computer. */
    private suspend fun World.withoutList(platform: MemoryPlatform) {
        val key = platform.deviceKeys.loadOrCreate().publicKey.toBase64Url()
        service.lie = { path, answer ->
            when (path) {
                "GET /v1/trust" -> answer.put("list", null).put("entries", emptyList<String>())
                "GET /v1/computers" -> of("computers" to listOf(of("id" to "computer-x", "name" to "Office PC", "online" to true)))
                "GET /v1/devices" -> of("devices" to listOf(of("id" to "device-x", "name" to "Laptop", "public_key" to key)))
                else -> answer
            }
        }
    }

    @Test
    fun aNewDeviceOpensNoComputerThatNobodyApproved() = world {
        val (_, phone) = first()
        val _ = computers.add(phone.member!!, "Office PC", emptyMap())
        val (platform, laptop) = device("Laptop", "windows")
        withoutList(platform)
        laptop.signIn(EMAIL, PASSWORD)
        unless { service.asked.any { "access-pass" in it } }
        assertFalse(laptop.stage is Stage.Open || laptop.stage is Stage.Computers, "opened ${(laptop.stage as? Stage.Open)?.computer}, asked ${service.asked.takeLast(4)}")
    }

    @Test
    fun aDeviceThatKnowsAListOpensNoOtherComputer() = world {
        val (platform, phone) = first()
        val _ = computers.add(phone.member!!, "Office PC", emptyMap())
        service.unknown = true
        val _ = runCatching { phone.look(phone.member!!) }
        phone.signInAgain()
        withoutList(platform)
        phone.signIn(EMAIL, PASSWORD)
        unless { service.asked.any { "access-pass" in it } }
        assertFalse(phone.stage is Stage.Open || phone.stage is Stage.Computers, "opened ${(phone.stage as? Stage.Open)?.computer}, the list is still saved ${platform.secrets.get(MEMBERSHIP) != null}")
    }

    @Test
    fun whatAPhoneHadStaysUntilItIsLetInAgain() = world {
        val (platform, phone) = first()
        val key = checkNotNull(platform.signingKeys.load("test")).publicKey.toHex()
        service.unknown = true
        val _ = runCatching { phone.look(phone.member!!) }
        assertFalse(phone.member!!.state.value.saidRemoved)
        phone.signInAgain()
        assertNotNull(platform.secrets.get(MEMBERSHIP))
        phone.signIn(EMAIL, PASSWORD)
        // Nobody approved anything, and this was the only device that could.
        val now = platform.signingKeys.load("test")?.publicKey?.toHex()
        assertTrue(platform.secrets.get(MEMBERSHIP) != null && now == key, "list saved ${platform.secrets.get(MEMBERSHIP) != null}, same key ${now == key}, step ${phone.entering().step.value::class.simpleName}, trusted ${service.list?.trusted}")
    }

    @Test
    fun aDesktopThatSaysNoToANewKeyKeepsTheOldOne() = world {
        val (platform, desktop) = device("Office PC", "windows")
        platform.signingKeys.with = Confirmation.WINDOWS_HELLO
        desktop.signUp(EMAIL, PASSWORD)
        desktop.entering().confirmEmail("123456")
        desktop.entering().protect()
        assertNotNull(desktop.member)
        service.unknown = true
        val _ = runCatching { desktop.look(desktop.member!!) }
        desktop.signInAgain()
        desktop.signIn(EMAIL, PASSWORD)
        assertEquals(EnterStep.Protect(Confirmation.WINDOWS_HELLO, null), desktop.entering().step.value)
        val before = "before the person pressed anything: list saved ${platform.secrets.get(MEMBERSHIP) != null}, key there ${platform.signingKeys.load("test") != null}"
        platform.signingKeys.refuseMaking = SigningRefused.saidNo()
        desktop.entering().protect()
        assertNotNull((desktop.entering().step.value as? EnterStep.Protect)?.words)
        assertTrue(platform.secrets.get(MEMBERSHIP) != null && platform.signingKeys.load("test") != null, "$before; after a no: list saved ${platform.secrets.get(MEMBERSHIP) != null}, key there ${platform.signingKeys.load("test") != null}")
    }

    @Test
    fun aFirstListWithoutAnAnswerKeepsItsKeys() = world {
        val (platform, phone) = device("Pixel 9")
        phone.signUp(EMAIL, PASSWORD)
        service.lose = "POST /v1/trust/start"
        phone.entering().confirmEmail("123456")
        assertIs<EnterStep.Failed>(phone.entering().step.value)
        val listed = service.list!!.devices.single().id
        service.unknown = true
        service.sessions.clear()
        phone.entering().begin()
        val key = platform.signingKeys.load("test")
        assertEquals(listed, key?.let { keyId(it.publicKey) }, "stage ${phone.stage::class.simpleName}, sign-in saved ${platform.secrets.get(ENTERING) != null}")
    }

    @Test
    fun aPlainRefusalIsNoEndOfAWaitingList() = world {
        first()
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        laptop.entering().restart("12345678")
        assertNotNull(laptop.entering().takeCode())
        laptop.entering().codeShown(kept = true)
        val sessions = service.sessions.toSet()
        service.sessions.clear()
        laptop.entering().begin()
        val step = laptop.entering().step.value
        val kept = platform.saved<SavedEntering>(ENTERING)?.begun != null
        service.sessions += sessions
        service.restartNow()
        val again = account(platform).also { it.start() }
        unless { again.member != null }
        assertNotNull(again.member, "one plain 401 gave $step, kept $kept, and the new list has ${service.list!!.devices.map { it.record.name }}")
    }

    @Test
    fun signingOutDoesNotLeaveAListBehindThatNobodyIsIn() = world {
        val (_, phone) = first()
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        laptop.entering().restart("12345678")
        laptop.stopEntering()
        assertEquals(Stage.SignedOut, laptop.stage)
        val waits = service.restart != null
        if (waits) service.restartNow()
        val _ = runCatching { phone.look(phone.member!!) }
        assertFalse(waits, "a week later the list has ${service.list!!.devices.map { it.record.name }}, the laptop has a key ${platform.signingKeys.load("test") != null}, the phone is ${phone.member!!.state.value.standing}")
    }

    @Test
    fun signingOutDeletesNothingWhileTheListThatWaitsCannotBeStopped() = world {
        first()
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        laptop.entering().restart("12345678")
        val before = platform.secrets.get(ENTERING)
        service.block = "DELETE /v1/trust/restart"
        val words = assertFailsWith<AccountProblem> { laptop.stopEntering() }.message.orEmpty()
        assertTrue("could not be stopped" in words, words)
        assertEquals(before, platform.secrets.get(ENTERING))
        assertNotNull(platform.signingKeys.load("test"))
        assertIs<Stage.Entering>(laptop.stage)
        // It goes on, and is in when its time comes.
        service.block = null
        service.restartNow()
        laptop.entering().begin()
        assertNotNull(laptop.member)
    }

    /** The code of a list that was stopped is worth nothing, and the page says so. */
    @Test
    fun stoppingItHereSaysSo() = world {
        first()
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        laptop.entering().restart("12345678")
        laptop.entering().stopRestart()
        assertEquals(EnterStep.Stopped, laptop.entering().step.value)
        assertNull(service.restart)
        assertNull(laptop.entering().takeCode())
        assertNull(platform.saved<SavedEntering>(ENTERING)?.begun)
    }

    /** The keys of before are in one place and the new ones in the other, and only being in changes that. */
    @Test
    fun signingInAgainTakesTheOtherPlaceForKeys() = world {
        val (_, phone) = first()
        val (platform, laptop, joiner) = ask(phone, "Laptop")
        joiner.theyMatch()
        phone.approver!!.theyMatch(Decision())
        eventually("the laptop to be in") { laptop.member != null }
        phone.approver!!.close()
        val old = laptop.member!!.state.value.saved
        assertFalse(old.spare)
        service.devices.last().gone = true
        val _ = runCatching { laptop.look(laptop.member!!) }
        laptop.signInAgain()
        laptop.signIn(EMAIL, PASSWORD)
        laptop.joiner().until(JoinStep.WAITING)
        assertEquals(old.keyId, keyId(checkNotNull(platform.signingKeys.load("test")).publicKey))
        // Closed in between, it goes on with asking and not with what it had.
        val reopened = account(platform).also { it.start() }
        val again = reopened.joiner()
        again.until(JoinStep.WAITING)
        assertEquals(old.keyId, keyId(checkNotNull(platform.signingKeys.load("test")).publicKey))
        phone.look(phone.member!!)
        phone.openRequest()
        again.until(JoinStep.COMPARE)
        phone.request(RequestStep.COMPARE)
        again.theyMatch()
        phone.approver!!.theyMatch(Decision())
        eventually("the laptop to be in again") { reopened.member != null }
        val now = reopened.member!!.state.value.saved
        assertTrue(now.spare)
        assertNotEquals(old.keyId, now.keyId)
        assertEquals(now.keyId, keyId(checkNotNull(platform.spareKeys.sign.load("test")).publicKey))
        assertNull(platform.signingKeys.load("test"))
        assertNull(platform.secrets.get(ENTERING))
    }

    @Test
    fun stoppingAListThatHasBegunKeepsItsKeys() = world {
        first()
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        laptop.entering().restart("12345678")
        service.restartNow()
        val _ = runCatching { laptop.entering().stopRestart() }
        val key = platform.signingKeys.load("test")?.let { keyId(it.publicKey) }
        assertNotNull(service.list!!.devices.firstOrNull { it.id == key }, "the only device of the list is not this one any more: stage ${laptop.stage::class.simpleName}, step ${(laptop.stage as? Stage.Entering)?.entering?.step?.value}")
    }

    @Test
    fun everyComputerThatGoesIsNamed() = world {
        val (_, phone) = first()
        val pc = StandInBeside("server-b", "PC B", service)
        val (_, old, joiner) = ask(phone, "Old app", "windows", pc)
        joiner.theyMatch()
        phone.approver!!.theyMatch(Decision(mayApprove = true))
        eventually("the old app to be in") { old.member != null }
        phone.approver!!.close()
        old.member!!.sync()
        val _ = old.addThisComputer()
        // A second zerohead that belongs to the same app.
        val other = P256.publicKey(ByteArray(32) { 9 })
        val second = service.register("Workshop", other.toBase64Url(), "server-c").also { it.waiting = true }
        val self = old.member!!.state.value.saved.keyId
        old.member!!.change("Add") { list -> if (list.host(second.id) == null) listOf(Body.Host(HostRecord("server-c", other.toHex(), second.id, 1, "Workshop", "linux", self))) else emptyList() }
        phone.member!!.sync()

        val (_, new, again) = ask(phone, "New app", "windows", pc)
        val request = phone.approver!!.state.value!!
        assertEquals("Old app", request.instead)
        again.theyMatch()
        // What the screen gives when the account is not full: nothing else was asked.
        phone.approver!!.theyMatch(Decision())
        eventually("the new app to be in") { new.member != null }
        val stopped = service.list!!.removedHosts[second.id]
        assertTrue(second.id !in service.list!!.removedHosts || "Workshop" in request.toString(), "the request said $request, and Workshop was removed with its agents to stop: $stopped")
    }

    @Test
    fun aSignedEntryIsNotForgottenForAPlainRefusal() = world {
        val (platform, phone) = first()
        service.lie = { path, answer -> answer.also { if (path == "POST /v1/trust/check") service.unknown = true } }
        val error = runCatching { phone.member!!.newRecoveryCode() }.exceptionOrNull()
        assertNotNull(platform.saved<SavedMembership>(MEMBERSHIP)?.sent, "after ${error?.accountTrouble()}")
    }

    @Test
    fun aRecoveryKeyThatCountsAfterAllIsSaid() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        phone.member!!.recoverySaved()
        var signed: List<String>? = null
        service.lie = { path, answer ->
            if (path == "POST /v1/trust/check") service.refuseWith = "somehow"
            if (path == "POST /v1/trust/entries") signed = phone.member!!.state.value.saved.sent?.entries
            answer
        }
        val error = runCatching { phone.member!!.newRecoveryCode() }.exceptionOrNull()
        assertNotNull(error)
        service.lie = null
        service.refuseWith = null
        service.list = service.list!!.add(checkNotNull(signed).single().fromBase64Url())
        service.entries += checkNotNull(signed)
        phone.member!!.sync()
        val state = phone.member!!.state.value
        assertEquals(service.list, state.list)
        val works = app.zerohead.mobile.trust.recoveryKey(code, service.accountId, state.list.firstDevice)?.publicKey?.toHex() == state.list.recoveryKey
        assertTrue(works || state.remindOfRecovery(service.now() + 100 * REMIND_AFTER), "the person was told ${error.accountTrouble()} The code they have works: $works. They are reminded: false")
    }

    private fun nobodys() = StandInConnect.Approval("approval-x", "zhr_x", "none", "device", "Another", "linux", "nobody", state = "cancelled")

    /** The other side pressed later, and this one looks again when its ticket is no longer known. */
    @Test
    fun aDeviceThatWasLetInFindsOutLater() = world {
        val (_, phone) = first()
        val (theirs, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val joiner = assertIs<EnterStep.Approve>(laptop.entering().step.value).joiner
        val looking = scope.launch { joiner.run() }
        joiner.until(JoinStep.WAITING)
        phone.look(phone.member!!)
        phone.openRequest()
        joiner.until(JoinStep.COMPARE)
        phone.request(RequestStep.COMPARE)
        joiner.theyMatch()
        looking.cancelAndJoin()
        phone.approver!!.theyMatch(Decision())
        phone.request(RequestStep.DONE)
        val listed = service.list!!.devices.last()
        service.approval = nobodys()
        val again = account(theirs).also { it.start() }
        val next = again.joiner()
        unless { again.member != null || next.state.value.step == JoinStep.OVER }
        val said = next.state.value.words
        val _ = runCatching { again.entering().askAgain() }
        assertNotNull(again.member, "it said $said, the list has ${service.list!!.devices.map { it.record.name }}, and the key of it is still here: ${theirs.signingKeys.load("test")?.let { keyId(it.publicKey) } == listed.id}")
    }

    /** One answer in between that the ticket is not known. */
    @Test
    fun onePlainRefusalAfterThePressEndsNothing() = world {
        val (_, phone) = first()
        val (_, laptop, joiner) = ask(phone, "Laptop")
        joiner.theyMatch()
        service.ticketUnknown = true
        unless { joiner.state.value.step == JoinStep.OVER }
        val step = joiner.state.value
        service.ticketUnknown = false
        phone.approver!!.theyMatch(Decision())
        unless { phone.approver!!.state.value?.step == RequestStep.DONE }
        unless { laptop.member != null }
        assertNotNull(laptop.member, "the laptop said ${step.step}: ${step.words} The phone said ${phone.approver!!.state.value?.step}: ${phone.approver!!.state.value?.words}, and the list has ${service.list!!.devices.map { it.record.name }}")
    }

    @Test
    fun nobodyIsInBecauseTheServiceSaysSo() = world {
        val (platform, phone) = first()
        val _ = ask(phone, "Laptop")
        val asked = platform.signingKeys.asked.size
        phone.approver!!.theyMatch(Decision())
        service.lie = { path, answer -> if (path == "GET /v1/approvals") answer.state("revealed", "approved") else answer }
        unless { phone.approver!!.state.value?.waits == false }
        assertNotEquals(RequestStep.DONE, phone.approver!!.state.value?.step, "signed ${platform.signingKeys.asked.size - asked}, the phone's own list has ${phone.member!!.state.value.list.devices.map { it.record.name }}")
    }

    @Test
    fun twoEntriesAreNeverSignedForOnePlace() = world {
        val (_, phone) = first()
        var signed: List<String>? = null
        service.lie = { path, answer ->
            if (path == "POST /v1/trust/check") service.refuseWith = "somehow"
            if (path == "POST /v1/trust/entries") signed = phone.member!!.state.value.saved.sent?.entries
            answer
        }
        assertNotNull(runCatching { phone.member!!.newRecoveryCode() }.exceptionOrNull())
        service.lie = null
        service.refuseWith = null
        val began = checkNotNull(service.list)
        val _ = runCatching { phone.member!!.newRecoveryCode() }
        val one = began.add(checkNotNull(signed).single().fromBase64Url())
        val other = began.add(service.entries.last().fromBase64Url())
        assertEquals(one.head, other.head, "both are good at place ${began.size}")
    }

    @Test
    fun theRecoveryCodeAfterANoUsesNewKeys() = world {
        val (platform, phone) = first()
        val code = phone.newCode!!
        val (_, laptop, joiner) = ask(phone, "Laptop")
        val shown = checkNotNull(Offer.parse(checkNotNull(service.approval?.offer).fromBase64Url()).device)
        joiner.theyDiffer()
        phone.request(RequestStep.OVER)
        phone.approver!!.close()
        val entry = checkNotNull(service.list).next(phone.member!!.state.value.saved.keyId, 1, Body.Device(shown, false)).sign(checkNotNull(platform.signingKeys.load("test")))
        service.force(entry, shown.name)
        val error = runCatching { laptop.entering().recover(code, emptySet(), stopAgents = true) }.exceptionOrNull()
        assertNotNull(laptop.member, "the code gave ${error?.accountTrouble()}")
        assertNotEquals(shown.signKey, laptop.member!!.state.value.self?.record?.signKey)
    }

    /** Whoever has the lost phone lets another one in while the person looks at the list and ticks. */
    @Test
    fun theRecoveryCodeLeavesNobodyInWhomThePersonDidNotSee() = world {
        val (platform, phone) = first()
        val code = phone.newCode!!
        val (_, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val seen = laptop.entering().checkCode(code).devices.mapTo(mutableSetOf()) { it.id }
        val other = DeviceRecord(P256.publicKey(ByteArray(32) { 3 }).toHex(), P256.publicKey(ByteArray(32) { 4 }).toHex(), "Another", "android")
        service.put(checkNotNull(service.list).next(phone.member!!.state.value.saved.keyId, 1, Body.Device(other, true)).sign(checkNotNull(platform.signingKeys.load("test"))))
        // Everything on the page was ticked.
        val error = runCatching { laptop.entering().recover(code, seen, stopAgents = true) }.exceptionOrNull()
        val left = service.list!!.devices.map { it.record.name + if (it.mayApprove) " (may approve)" else "" }
        assertTrue(laptop.member == null || left.none { "Another" in it }, "the code gave ${error?.accountTrouble()}, and in the account are $left")
    }

    /** What was signed with the code and refused is still good at its place, also after the sign-in that asked is over. */
    @Test
    fun aWayBackInThatWasRefusedIsNotForgottenWithTheSignIn() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        service.lie = { path, answer -> answer.also { if (path == "POST /v1/trust/check") service.refuseWith = "somehow" } }
        assertNotNull(runCatching { laptop.entering().recover(code, emptySet(), stopAgents = true) }.exceptionOrNull())
        service.lie = null
        service.refuseWith = null
        val signed = checkNotNull(platform.saved<SavedEntering>(ENTERING)?.refused?.lastOrNull()).entries
        val began = checkNotNull(service.list)
        // A plain 401 for the session, and the person signs in once more.
        service.sessions.clear()
        laptop.entering().begin()
        laptop.signIn(EMAIL, PASSWORD)
        laptop.entering().recover(code, emptySet(), stopAgents = true)
        assertNotNull(laptop.member)
        val one = began.add(signed.first().fromBase64Url())
        val other = began.add(service.entries[began.size].fromBase64Url())
        val kept = laptop.member!!.state.value.saved.refused.any { it.entries == signed }
        assertTrue(one.head == other.head || kept, "both are good at place ${began.size}, and nothing here knows of the first one")
    }

    /** The person said no after it was signed. It turns up, and this phone was signed out in between. */
    @Test
    fun whatWasSignedAndRefusedIsStillSaidAfterSigningInAgain() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        val (_, _, joiner) = ask(phone, "Laptop")
        val approver = phone.approver!!
        var signed: List<String>? = null
        service.lie = { path, answer ->
            if (path == "POST /v1/trust/check") service.refuseWith = "somehow"
            if (path.endsWith("/approve")) signed = phone.member!!.state.value.saved.sent?.entries
            answer
        }
        joiner.theyMatch()
        approver.theyMatch(Decision())
        eventually("the answer") { approver.state.value?.words != null }
        approver.refuse()
        assertTrue("You are told when it is." in approver.state.value?.words.orEmpty())
        service.lie = null
        service.refuseWith = null
        val before = phone.member!!.state.value.saved.keyId
        service.force(checkNotNull(signed).single().fromBase64Url(), "Laptop")
        service.unknown = true
        val _ = runCatching { phone.look(phone.member!!) }
        service.unknown = false
        phone.signInAgain()
        phone.signIn(EMAIL, PASSWORD)
        phone.entering().recover(code, setOf(before), stopAgents = true)
        assertTrue("Laptop" in service.list!!.devices.map { it.record.name })
        assertEquals("Laptop", phone.member!!.state.value.saved.turnedUp.singleOrNull()?.letIn(), "nobody says that it is in")
    }

    /** The same bytes go first, and what the person ticked since then goes right after them. */
    @Test
    fun aRefusedWayBackInGoesOutAgainWithWhatWasTickedSince() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        val lost = phone.member!!.state.value.saved.keyId
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        service.lie = { path, answer -> answer.also { if (path == "POST /v1/trust/check") service.refuseWith = "somehow" } }
        laptop.entering().checkCode(code)
        assertNotNull(runCatching { laptop.entering().recover(code, emptySet(), stopAgents = true) }.exceptionOrNull())
        service.lie = null
        service.refuseWith = null
        val signed = checkNotNull(platform.saved<SavedEntering>(ENTERING)?.refused?.lastOrNull()).entries
        laptop.entering().recover(code, setOf(lost), stopAgents = true)
        assertNotNull(laptop.member)
        assertEquals(signed, service.entries.drop(1).take(signed.size))
        assertEquals(listOf("Laptop"), service.list!!.devices.map { it.record.name })
        assertEquals(emptyList(), laptop.member!!.state.value.saved.refused)
        assertNull(laptop.notice)
    }

    /** It was refused, and is in the list all the same when the person looks again. */
    @Test
    fun aRefusedWayBackInThatCountsAfterAllLetsTheDeviceIn() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        service.lie = { path, answer -> answer.also { if (path == "POST /v1/trust/check") service.refuseWith = "somehow" } }
        assertNotNull(runCatching { laptop.entering().recover(code, emptySet(), stopAgents = true) }.exceptionOrNull())
        service.lie = null
        service.refuseWith = null
        val refused = checkNotNull(platform.saved<SavedEntering>(ENTERING)?.refused?.lastOrNull())
        service.put(refused.entries.single().fromBase64Url())
        service.devices += StandInConnect.Device("device-late", refused.keyId, "Laptop", app.zerohead.mobile.connect.credentialHash(refused.credential), seen = service.now())
        laptop.entering().begin()
        assertEquals(refused.keyId, laptop.member?.state?.value?.saved?.keyId)
    }

    /** Signing out while the answer to the code is missing: it had worked, so the person is in and is told. */
    @Test
    fun signingOutWhileAWayBackInIsOnItsWay() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        service.lose = "POST /v1/trust/recover"
        laptop.entering().recover(code, emptySet(), stopAgents = true)
        assertIs<EnterStep.Failed>(laptop.entering().step.value)
        val before = platform.secrets.get(ENTERING)
        service.down = true
        assertFailsWith<AccountProblem> { laptop.stopEntering() }
        assertEquals(before, platform.secrets.get(ENTERING))
        service.down = false
        laptop.stopEntering()
        assertNotNull(laptop.member)
        assertTrue("was let in before that could be stopped" in laptop.notice.orEmpty())
        assertNotNull(platform.signingKeys.load("test"))
    }

    /** The stolen phone lets another one in while its owner looks at the page that removes it. */
    @Test
    fun removingADeviceStopsWhenItLetInAnother() = world {
        val (_, phone) = first()
        val (_, stolen, joiner) = ask(phone, "Stolen")
        joiner.theyMatch()
        phone.approver!!.theyMatch(Decision(mayApprove = true))
        eventually("it to be in") { stolen.member != null }
        phone.approver!!.close()
        phone.member!!.sync()
        val seen = phone.member!!.state.value.list
        val id = stolen.member!!.state.value.saved.keyId
        val (_, other, next) = ask(stolen, "Another")
        next.theyMatch()
        stolen.approver!!.theyMatch(Decision())
        eventually("the other one to be in") { other.member != null }
        val changed = assertFailsWith<ListChanged> { phone.member!!.remove(setOf(id), seen = seen) }.list
        assertEquals(3, service.list!!.devices.size)
        phone.member!!.remove(setOf(id) + changed.letInBy(setOf(id), phone.member!!.state.value.saved.keyId), seen = changed)
        assertEquals(listOf("Pixel 9"), service.list!!.devices.map { it.record.name })
    }

    // The fourth review

    /** Signs a way back in that the service then refuses. What it was. */
    private suspend fun World.refusedWayBackIn(platform: MemoryPlatform, on: Account, code: String, lost: Set<String> = emptySet(), stopAgents: Boolean = true): Begun {
        service.lie = { path, answer -> answer.also { if (path == "POST /v1/trust/check") service.refuseWith = "somehow" } }
        assertNotNull(runCatching { on.entering().recover(code, lost, stopAgents) }.exceptionOrNull())
        service.lie = null
        service.refuseWith = null
        return checkNotNull(platform.saved<SavedEntering>(ENTERING)?.refused?.lastOrNull())
    }

    /** The lost phone lets another one in between the bytes that go out again and the entry that takes it out. */
    @Test
    fun theSecondTryOfTheCodeHidesNobodyWhomTheLostPhoneLetIn() = world {
        val (platform, phone) = first()
        val code = phone.newCode!!
        val lost = phone.member!!.state.value.saved.keyId
        val key = checkNotNull(platform.signingKeys.load("test"))
        val (theirs, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val _ = refusedWayBackIn(theirs, laptop, code)
        val other = DeviceRecord(P256.publicKey(ByteArray(32) { 3 }).toHex(), P256.publicKey(ByteArray(32) { 4 }).toHex(), "Another", "android")
        service.lie = { path, answer ->
            if (path == "POST /v1/trust/recover") runBlocking {
                val entry = checkNotNull(service.list).next(lost, 1, Body.Device(other, true)).sign(key)
                service.list = checkNotNull(service.list).add(entry)
                service.entries += entry.toBase64Url()
            }
            answer
        }
        laptop.entering().recover(code, setOf(lost), stopAgents = true)
        service.lie = null
        assertNotNull(laptop.member)
        val left = service.list!!.devices.map { it.record.name + if (it.mayApprove) " (may approve)" else "" }
        assertEquals(listOf("Laptop (may approve)"), left)
        assertTrue("let in Another" in laptop.notice.orEmpty(), "the person is told ${laptop.notice}")
    }

    /** The phone was found meanwhile. "What you do not tick stays in your account", says the page. */
    @Test
    fun whatIsNotTickedAnyMoreStaysOrIsSaid() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val _ = refusedWayBackIn(platform, laptop, code, setOf(phone.member!!.state.value.saved.keyId))
        // Said before the old entry goes out again, and nothing is sent.
        val more = assertFailsWith<TakesMore> { laptop.entering().recover(code, emptySet(), stopAgents = true) }
        assertEquals(setOf(phone.member!!.state.value.saved.keyId), more.devices)
        assertTrue("takes Pixel 9 out of your account" in more.message.orEmpty(), more.message)
        assertEquals(listOf("Pixel 9"), service.list!!.devices.map { it.record.name })
        laptop.entering().recover(code, more.devices, stopAgents = true)
        assertNotNull(laptop.member)
        assertEquals(listOf("Laptop"), service.list!!.devices.map { it.record.name })
    }

    /** Both are signed for one place, and both were refused. Either can still turn up. */
    @Test
    fun aSecondRefusedWayBackInDoesNotTakeThePlaceOfTheFirst() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        val lost = phone.member!!.state.value.saved.keyId
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val one = refusedWayBackIn(platform, laptop, code).entries
        // The same bytes are refused once more, and so is what is signed with the tick.
        service.refuseWith = "somehow"
        service.lie = { path, answer ->
            answer.also {
                if (path == "POST /v1/trust/recover") service.refuseWith = null
                if (path == "POST /v1/trust/check") service.refuseWith = "somehow"
            }
        }
        assertNotNull(runCatching { laptop.entering().recover(code, setOf(lost), stopAgents = true) }.exceptionOrNull())
        service.lie = null
        service.refuseWith = null
        val saved = platform.secrets.get(ENTERING).orEmpty()
        val two = checkNotNull(platform.saved<SavedEntering>(ENTERING)?.refused?.lastOrNull()).entries
        assertNotEquals(one, two)
        val began = checkNotNull(service.list)
        assertNotEquals(began.add(one.first().fromBase64Url()).head, began.add(two.first().fromBase64Url()).head)
        assertTrue(one.first() in saved, "both are good at place ${began.size}, and nothing here knows of the first one")
    }

    /** "It did not work", so the person closes the app and opens it again. */
    @Test
    fun aRefusedWayBackInGoesOutAgainAfterTheAppWasClosedTwice() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val signed = refusedWayBackIn(platform, laptop, code).entries
        repeat(2) { account(platform).start() }
        val again = account(platform).also { it.start() }
        again.entering().recover(code, emptySet(), stopAgents = true)
        assertNotNull(again.member)
        assertEquals(signed, service.entries.drop(1).take(signed.size), "another entry was signed for the same place, and nobody looked at the first one again")
    }

    /** The service says that there is no list, minutes after it showed one that the code fits. */
    @Test
    fun whatWasSignedWithTheCodeStaysWhenTheServiceDeniesTheList() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        val (platform, old) = device("Old phone")
        platform.secrets.set(Account.SIGN_IN, WireJson.encodeToString(SignIn("ended", EMAIL, ConnectDevice("old-1", "Old phone", "key"), ConnectComputer("computer-x", "Office PC"))))
        platform.secrets.set("pin:computer-x", "key")
        old.signIn(EMAIL, PASSWORD)
        val refused = refusedWayBackIn(platform, old, code)
        withoutList(platform)
        old.entering().begin()
        val kept = platform.saved<SavedEntering>(ENTERING)?.refused?.singleOrNull()?.entries == refused.entries
        val key = platform.signingKeys.load("test")?.let { keyId(it.publicKey) } == refused.keyId
        assertTrue(kept && key, "what was signed is kept: $kept, its key is kept: $key, and the person reads: ${old.notice}")
    }

    /** The key of the device is gone, as after a new PIN. Without something refused it just gets another one. */
    @Test
    fun aRefusedWayBackInWithoutItsKeyStopsNobody() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val _ = refusedWayBackIn(platform, laptop, code)
        platform.signingKeys.lost = SigningRefused.gone()
        val again = account(platform).also { it.start() }
        again.entering().protect()
        assertIs<EnterStep.Approve>(again.entering().step.value, "pressing Go on gives ${again.entering().step.value}")
    }

    /** The yes was about one zerohead, which was off. The app then goes on with another one on the same computer. */
    @Test
    fun aYesForOneZeroheadIsNotToldToAnother() = world {
        val mine = StandInBeside("server-a", "Laptop", service).also { it.off = true }
        val (platform, laptop) = device("Laptop", "windows", beside = mine)
        laptop.signUp(EMAIL, PASSWORD)
        laptop.entering().confirmEmail("123456")
        assertFailsWith<LostError> { laptop.addThisComputer(accepted = true) }
        val linux = StandInBeside("server-b", "Laptop in Linux", service)
        val next = MemoryPlatform(SERVICE, service = service.engine, deviceName = "Laptop", system = "windows", beside = linux)
        next.secrets.set(MEMBERSHIP, platform.secrets.get(MEMBERSHIP))
        val again = account(next).also { it.start() }
        again.look(again.member!!)
        assertNull(linux.trusted, "nobody said that this account may use what is on it")
    }

    // The fifth review

    /** "Save your recovery code: this code gets you back into your account." So it has to be the one of the list. */
    private suspend fun World.whatIsShownCounts(on: Account) {
        val shown = on.newCode ?: return
        val list = checkNotNull(service.list)
        val key = recoveryKey(shown, list.accountId, list.firstDevice)?.publicKey?.toHex()
        assertEquals(list.recoveryKey, key, "the code on the page fits nothing, and the person keeps it in place of the right one")
    }

    /** Puts an entry into the list while the service answers. */
    private suspend fun World.meanwhile(signer: String, key: SigningKey, body: Body) {
        val entry = checkNotNull(service.list).next(signer, 1, body).sign(key)
        service.list = checkNotNull(service.list).add(entry)
        service.entries += entry.toBase64Url()
    }

    /** **Start again** with digits that were typed wrongly. Then the person finds the phone and lets this one in there. */
    @Test
    fun theCodeOfAListThatNeverBeganIsNotShown() = world {
        val (_, phone) = first()
        val (_, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val error = assertNotNull(runCatching { laptop.entering().restart("87654321") }.exceptionOrNull())
        assertEquals("That code is not right, or it ran out. Check it, or ask for a new one.", error.accountTrouble())
        laptop.entering().askAgain()
        val joiner = laptop.joiner()
        joiner.until(JoinStep.WAITING)
        phone.look(phone.member!!)
        phone.openRequest()
        joiner.until(JoinStep.COMPARE)
        phone.request(RequestStep.COMPARE)
        joiner.theyMatch()
        phone.approver!!.theyMatch(Decision())
        eventually("it to be in") { laptop.member != null }
        whatIsShownCounts(laptop)
    }

    /** Two tries were refused, and the first of them is taken the third time. */
    @Test
    fun theCodeThatIsShownIsOfTheTryThatCounted() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val one = refusedWayBackIn(platform, laptop, code)
        service.refuseWith = "somehow"
        service.lie = { path, answer ->
            answer.also {
                if (path == "POST /v1/trust/recover") service.refuseWith = null
                if (path == "POST /v1/trust/check") service.refuseWith = "somehow"
            }
        }
        assertNotNull(runCatching { laptop.entering().recover(code, emptySet(), stopAgents = true) }.exceptionOrNull())
        service.lie = null
        service.refuseWith = null
        assertEquals(2, platform.saved<SavedEntering>(ENTERING)?.refused?.size)
        laptop.entering().recover(code, emptySet(), stopAgents = true)
        assertNotNull(laptop.member)
        assertEquals(one.recoveryKey, service.list!!.recoveryKey)
        whatIsShownCounts(laptop)
    }

    /** Whoever has the lost phone makes a new code between the bytes that go out again and the entry that takes it out. */
    @Test
    fun aCodeThatTheLostPhoneMadeIsNotKeptQuiet() = world {
        val (platform, phone) = first()
        val code = phone.newCode!!
        val lost = phone.member!!.state.value.saved.keyId
        val key = checkNotNull(platform.signingKeys.load("test"))
        val (theirs, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val _ = refusedWayBackIn(theirs, laptop, code)
        val made = freshCode(service.accountId, service.list!!.firstDevice).key
        service.lie = { path, answer ->
            if (path == "POST /v1/trust/recover") runBlocking { meanwhile(lost, key, Body.Recovery(made)) }
            answer
        }
        laptop.entering().recover(code, setOf(lost), stopAgents = true)
        service.lie = null
        assertEquals(listOf("Laptop"), service.list!!.devices.map { it.record.name })
        whatIsShownCounts(laptop)
        assertNotEquals(made, service.list!!.recoveryKey, "the code of whoever has the lost phone counts, and the person is told ${laptop.notice}")
    }

    /** In the same moment the lost phone gives its own place to another one. */
    @Test
    fun theLostPhoneDoesNotStayByGivingItsPlaceAway() = world {
        val (platform, phone) = first()
        val code = phone.newCode!!
        val lost = phone.member!!.state.value.saved.keyId
        val key = checkNotNull(platform.signingKeys.load("test"))
        val (theirs, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val _ = refusedWayBackIn(theirs, laptop, code)
        val other = DeviceRecord(P256.publicKey(ByteArray(32) { 3 }).toHex(), P256.publicKey(ByteArray(32) { 4 }).toHex(), "Another", "android")
        service.lie = { path, answer ->
            if (path == "POST /v1/trust/recover") runBlocking { meanwhile(lost, key, Body.Device(other, true, replaces = lost)) }
            answer
        }
        laptop.entering().recover(code, setOf(lost), stopAgents = true)
        service.lie = null
        assertNotNull(laptop.member)
        assertEquals(listOf("Laptop"), service.list!!.devices.map { it.record.name }, "the person is told ${laptop.notice}")
    }

    /** What the lost phone let in gives its place to the next one, so nobody in the list let that one in. */
    @Test
    fun whatWasLetInByOneThatIsGoneAgainIsTakenOutToo() = world {
        val (platform, phone) = first()
        val code = phone.newCode!!
        val lost = phone.member!!.state.value.saved.keyId
        val key = checkNotNull(platform.signingKeys.load("test"))
        val (theirs, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val _ = refusedWayBackIn(theirs, laptop, code)
        val between = Crypto.signingKey(ByteArray(32) { 5 })
        val one = DeviceRecord(between.publicKey.toHex(), P256.publicKey(ByteArray(32) { 4 }).toHex(), "Between", "android")
        val two = DeviceRecord(P256.publicKey(ByteArray(32) { 3 }).toHex(), P256.publicKey(ByteArray(32) { 6 }).toHex(), "Another", "android")
        service.lie = { path, answer ->
            if (path == "POST /v1/trust/recover") runBlocking {
                meanwhile(lost, key, Body.Device(one, true))
                meanwhile(keyId(between.publicKey), between, Body.Device(two, true, replaces = keyId(between.publicKey)))
            }
            answer
        }
        laptop.entering().recover(code, setOf(lost), stopAgents = true)
        service.lie = null
        assertNotNull(laptop.member)
        assertEquals(listOf("Laptop"), service.list!!.devices.map { it.record.name }, "the person is told ${laptop.notice}")
    }

    /** The lost phone puts a computer into the account that names no app, as one that was added with a command. */
    @Test
    fun aComputerThatTheLostPhoneAddedIsNotKeptQuiet() = world {
        val (platform, phone) = first()
        val code = phone.newCode!!
        val lost = phone.member!!.state.value.saved.keyId
        val key = checkNotNull(platform.signingKeys.load("test"))
        val (theirs, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val _ = refusedWayBackIn(theirs, laptop, code)
        val host = HostRecord("server-x", P256.publicKey(ByteArray(32) { 3 }).toHex(), "computer-x", 1, "Attic", "linux", null)
        service.lie = { path, answer ->
            if (path == "POST /v1/trust/recover") runBlocking { meanwhile(lost, key, Body.Host(host)) }
            answer
        }
        laptop.entering().recover(code, setOf(lost), stopAgents = true)
        service.lie = null
        assertEquals(listOf("Laptop"), service.list!!.devices.map { it.record.name })
        assertTrue(service.list!!.hosts.isEmpty() || "Attic" in laptop.notice.orEmpty(), "in the account is ${service.list!!.hosts.map { it.record.name }}, and the person is told ${laptop.notice}")
    }

    /** "If one comes online again, its agents should stop." The try before left them working, and its bytes go out first. */
    @Test
    fun agentsOnALostComputerStopWhenThePersonSaysSoNow() = world {
        val (_, old) = device("Old PC", "windows", StandInBeside("server-a", "Old PC", service))
        old.signUp(EMAIL, PASSWORD)
        old.entering().confirmEmail("123456")
        val code = old.newCode!!
        assertNull(old.addThisComputer())
        val lost = setOf(old.member!!.state.value.saved.keyId)
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val _ = refusedWayBackIn(platform, laptop, code, lost, stopAgents = false)
        // The bytes from before go out first and leave them at work. That is said before anything is sent.
        val more = assertFailsWith<TakesMore> { laptop.entering().recover(code, lost, stopAgents = true) }
        assertTrue(more.leavesAgents)
        assertTrue("remove zerohead on that computer, or switch it off" in more.message.orEmpty(), more.message)
        assertEquals(listOf("Old PC"), service.list!!.devices.map { it.record.name })
        laptop.entering().recover(code, lost, stopAgents = false)
        assertNotNull(laptop.member)
        assertTrue(service.list!!.hosts.isEmpty())
        assertFalse(service.list!!.removedHosts.values.single())
    }

    // The sixth review

    @Test
    fun aMissingHelperAfterARefusalOffersAnotherTry() = world {
        val (platform, _) = device("Office PC", "windows")
        val keys = platform.signingKeys
        keys.with = Confirmation.WINDOWS_HELLO
        keys.refuse = SigningRefused.saidNo()
        val desktop = account(object : Platform by platform {
            override val signingKeys = object : SigningKeyStore by keys {
                override suspend fun asks(): Confirmation {
                    if (keys.asked.isNotEmpty() && keys.refuse != null) throw SigningRefused.failed("The helper could not start.")
                    return keys.with
                }
            }
        })
        desktop.signUp(EMAIL, PASSWORD)
        desktop.entering().confirmEmail("123456")
        assertIs<EnterStep.Protect>(desktop.entering().step.value)
        desktop.entering().protect()
        assertEquals(EnterStep.Failed("The helper could not start."), desktop.entering().step.value)
        assertNull(service.list)
        keys.refuse = null
        desktop.entering().begin()
        assertIs<EnterStep.Protect>(desktop.entering().step.value)
        desktop.entering().protect()
        assertNotNull(desktop.member)
    }

    @Test
    fun askingHowToConfirmDuringRecoveryCanFailOrBeCancelled() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        val (platform, _) = device("Laptop", "windows")
        var problem: Exception? = null
        val laptop = account(object : Platform by platform {
            override val signingKeys = object : SigningKeyStore by platform.signingKeys {
                override suspend fun asks(): Confirmation {
                    problem?.let { throw it }
                    return Confirmation.WINDOWS_HELLO
                }
            }
        })
        laptop.signIn(EMAIL, PASSWORD)
        val entering = laptop.entering()
        assertIs<EnterStep.Protect>(entering.step.value)
        problem = CancellationException()
        assertFailsWith<CancellationException> { entering.recover(code, emptySet(), true) }
        problem = SigningRefused.failed("The helper could not start.")
        entering.recover(code, emptySet(), true)
        assertEquals(EnterStep.Failed("The helper could not start."), entering.step.value)
        problem = null
        entering.begin()
        assertIs<EnterStep.Protect>(entering.step.value)
        assertEquals(1, service.list!!.devices.size)
    }

    /**
     * Finding A. The app was installed again on the computer it stands on, and its zerohead is still there. The first
     * try says that this computer goes on with the new app. When the same bytes are taken the second time, the
     * computer is taken for one that is lost, because it belonged to the old app in the list that the person saw.
     */
    @Test
    fun theComputerInFrontOfThePersonStaysWhenTheSecondTryIsTaken() = world {
        val pc = StandInBeside("server-a", "Office PC", service)
        val (_, old) = device("Office PC", "windows", pc)
        old.signUp(EMAIL, PASSWORD)
        old.entering().confirmEmail("123456")
        val code = old.newCode!!
        assertNull(old.addThisComputer())
        val lost = setOf(old.member!!.state.value.saved.keyId)
        val (platform, new) = device("Office PC", "windows", pc)
        new.signIn(EMAIL, PASSWORD)
        val signed = refusedWayBackIn(platform, new, code, lost)
        assertEquals(2, signed.entries.size, "the first try kept this computer")
        new.entering().recover(code, lost, stopAgents = true)
        assertNotNull(new.member)
        assertEquals(listOf(pc.computerId), service.list!!.hosts.map { it.record.computerId }, "this computer was taken out, with its agents to stop: ${service.list!!.removedHosts}, and the person is told ${new.notice}")
    }

    @Test
    fun gettingBackInWithTheLostPhonesCodeKeepsThisDeviceAndItsComputer() = world {
        val (_, phone) = first()
        val code = phone.member!!.newRecoveryCode().words
        val lost = setOf(phone.member!!.state.value.saved.keyId)
        val pc = StandInBeside("server-a", "Office PC", service)
        val (platform, laptop) = device("Laptop", "windows", pc)
        laptop.signIn(EMAIL, PASSWORD)
        val seen = laptop.entering().checkCode(code)
        val _ = refusedWayBackIn(platform, laptop, code)
        laptop.entering().recover(code, lost, stopAgents = true)
        val member = assertNotNull(laptop.member)
        val self = member.state.value.saved.keyId
        assertEquals(listOf(self), service.list!!.devices.map { it.id })
        assertTrue(service.list!!.letInBy(lost, self).isEmpty())
        assertNull(laptop.addThisComputer())
        val met = mutableSetOf<String>()
        assertFalse(member.removeLost(lost, setOf(service.list!!.hosts.single().record.computerId), true, seen, met))
        assertTrue(met.isEmpty())
        assertEquals(self, service.list!!.hosts.single().record.app)
        assertTrue(service.list!!.removedHosts.isEmpty())
    }

    /** Finding B. The stolen phone made a new code, and another device came in with that. */
    @Test
    fun removingADeviceStopsWhenItsCodeLetInAnother() = world {
        val (_, phone) = first()
        val (_, stolen, joiner) = ask(phone, "Stolen")
        joiner.theyMatch()
        phone.approver!!.theyMatch(Decision(mayApprove = true))
        eventually("it to be in") { stolen.member != null }
        phone.approver!!.close()
        phone.member!!.sync()
        val seen = phone.member!!.state.value.list
        val id = stolen.member!!.state.value.saved.keyId
        val code = stolen.member!!.newRecoveryCode().words
        val (_, other) = device("Another")
        other.signIn(EMAIL, PASSWORD)
        other.entering().recover(code, emptySet(), stopAgents = true)
        assertNotNull(other.member)
        val before = service.list!!.head
        val changed = assertFailsWith<ListChanged> { phone.member!!.remove(setOf(id), seen = seen) }.list
        assertEquals(before, service.list!!.head)
        assertEquals(setOf(other.member!!.state.value.saved.keyId), changed.letInBy(setOf(id), phone.member!!.state.value.saved.keyId))
    }

    /** Finding C. The code that counts was made by the device that is removed. On the way back in that is seen to, and here it is not. */
    @Test
    fun aCodeThatTheRemovedDeviceMadeIsNotKeptQuiet() = world {
        val (_, phone) = first()
        phone.member!!.recoverySaved()
        val (_, stolen, joiner) = ask(phone, "Stolen")
        joiner.theyMatch()
        phone.approver!!.theyMatch(Decision(mayApprove = true))
        eventually("it to be in") { stolen.member != null }
        phone.approver!!.close()
        val id = stolen.member!!.state.value.saved.keyId
        val theirs = stolen.member!!.newRecoveryCode().key
        phone.member!!.sync()
        phone.member!!.remove(setOf(id), seen = phone.member!!.state.value.list)
        val state = phone.member!!.state.value
        assertEquals(listOf("Pixel 9"), state.list.devices.map { it.record.name })
        assertTrue(state.list.recoveryKey != theirs || state.remindOfRecovery(service.now() + 100 * REMIND_AFTER), "the code of the removed device still counts, the one the person wrote down does not, and nobody says so")
    }
}
