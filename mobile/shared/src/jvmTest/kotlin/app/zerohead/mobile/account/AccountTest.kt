package app.zerohead.mobile.account

import app.zerohead.mobile.MemoryNotifications
import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.ConnectDevice
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.crypto.rawSignature
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.data.WireJson
import app.zerohead.mobile.platform.BrowserSignIn
import app.zerohead.mobile.platform.HostOffer
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.platform.SigningRefused
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.Problem
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.keyId
import app.zerohead.mobile.trust.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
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

private const val EMAIL = "jo@acme.example"
private const val PASSWORD = "correct horse"

/** The whole way of an account with a list of devices, with several devices against one stand-in service. */
class AccountTest {
    private class World(val scope: CoroutineScope) {
        val service = StandInConnect()
        val computers = Computers(service)
        val watching = mutableListOf<Job>()

        fun device(name: String, system: String = "android", browser: BrowserSignIn? = null, beside: ServerBeside? = null, platform: MemoryPlatform? = null) =
            (platform ?: MemoryPlatform(SERVICE, service = service.engine, deviceName = name, system = system, browser = browser, beside = beside)).let { it to account(it) }

        /** The app is started again with what is kept. */
        fun account(platform: MemoryPlatform) = Account(platform, scope, computers, 5.milliseconds, { service.now() })

        suspend fun first(name: String = "Pixel 9"): Pair<MemoryPlatform, Account> = device(name).also { (_, account) ->
            account.signUp(EMAIL, PASSWORD)
            account.entering().confirmEmail("123456")
        }

        /** Signs in, and stays until there is a number on both screens. */
        suspend fun ask(on: Account, name: String, system: String = "windows", beside: ServerBeside? = null): Triple<MemoryPlatform, Account, Joiner> {
            val (platform, account) = device(name, system, beside = beside)
            account.signIn(EMAIL, PASSWORD)
            val joiner = account.joiner()
            joiner.until(JoinStep.WAITING)
            on.look(on.member!!)
            assertEquals(shown(name), on.approver!!.state.value?.name)
            on.openRequest()
            joiner.until(JoinStep.COMPARE)
            on.request(RequestStep.COMPARE)
            return Triple(platform, account, joiner)
        }

        suspend fun approve(on: Account, name: String, system: String = "windows", decision: Decision = Decision()): Pair<MemoryPlatform, Account> {
            val (platform, account, joiner) = ask(on, name, system)
            assertEquals(joiner.state.value.number, on.approver!!.state.value!!.number)
            joiner.theyMatch()
            on.approver!!.theyMatch(decision)
            on.request(RequestStep.DONE)
            eventually("$name to be in") { account.member != null && account.stage !is Stage.Entering }
            on.approver!!.close()
            return platform to account
        }

        /** The screen that waits runs this in the app. */
        fun Account.joiner(): Joiner = assertIs<EnterStep.Approve>(entering().step.value).joiner.also { joiner -> watching += scope.launch { joiner.run() } }
    }

    private fun world(test: suspend World.() -> Unit) = runBlocking {
        withTimeout(60.seconds) {
            val scope = CoroutineScope(coroutineContext + Job())
            World(scope).test()
            scope.coroutineContext[Job]!!.cancelAndJoin()
        }
    }

    @Test
    fun theFirstDeviceBeginsTheList() = world {
        val (platform, account) = device("Pixel 9")
        account.start()
        assertEquals(Stage.SignedOut, account.stage)
        account.signUp(EMAIL, PASSWORD)
        val entering = account.entering()
        assertEquals(EnterStep.ConfirmEmail(EMAIL), entering.step.value)
        assertEquals("That code is not right, or it ran out. Check it, or ask for a new one.", runCatching { entering.confirmEmail("000000") }.exceptionOrNull()?.accountTrouble())
        entering.confirmEmail("123456")

        val member = assertNotNull(account.member)
        val state = member.state.value
        assertIs<Stage.Home>(account.stage)
        assertEquals("Pixel 9", state.self?.record?.name)
        assertEquals("android", state.self?.record?.platform)
        assertTrue(state.lastTrusted && state.list.accountId == service.accountId && state.list.service == SERVICE)
        // The session was only for signing in, and the credential is the device's own.
        assertTrue(service.sessions.isEmpty())
        assertTrue(state.saved.credential.matches(Regex("zhd_[A-Za-z0-9_-]{43}")))
        assertNull(platform.secrets.get(ENTERING))

        // The code is only in memory, and it is the list's.
        val code = assertNotNull(account.newCode)
        assertTrue(code.matches(Regex("([0-9A-Z]{5}-){5}[0-9A-Z]{5}")))
        assertFalse(code in platform.secrets.get(MEMBERSHIP).orEmpty())
        assertFalse(state.remindOfRecovery(service.now()))
        assertTrue(state.remindOfRecovery(service.now() + REMIND_AFTER))
        member.recoverySaved()
        assertFalse(member.state.value.remindOfRecovery(service.now() + 10 * REMIND_AFTER))

        // Started again it is still in, without asking anybody.
        service.down = true
        val again = account(platform)
        again.start()
        assertEquals(state.list, again.member?.state?.value?.list)
        assertNull(again.newCode)
    }

    @Test
    fun anAnswerThatIsLostLosesNothing() = world {
        val (platform, account) = device("Pixel 9")
        account.signUp(EMAIL, PASSWORD)
        service.lose = "POST /v1/trust/start"
        account.entering().confirmEmail("123456")
        assertIs<EnterStep.Failed>(account.entering().step.value)
        assertNotNull(service.list)
        // The app was closed in between, so nobody saw the code.
        val again = account(platform)
        again.start()
        eventually("the list") { again.member != null }
        assertNull(again.newCode)
        assertTrue(again.member!!.state.value.remindOfRecovery(service.now()))

        service.lose = "POST /v1/trust/entries"
        val code = again.member!!.newRecoveryCode()
        assertEquals(2, service.list?.size)
        assertEquals(service.list?.head, again.member!!.state.value.list.head)
        assertNotNull(app.zerohead.mobile.trust.recoveryKey(code, service.accountId))
    }

    @Test
    fun aSecondDeviceIsApprovedOnTheFirst() = world {
        val (_, phone) = first()
        val (platform, laptop, joiner) = ask(phone, "Laptop\u202e")
        assertEquals(listOf("Pixel 9"), joiner.state.value.on)
        val number = joiner.state.value.number
        assertTrue(number!!.matches(Regex("\\d{6}")))
        assertEquals(number, phone.approver!!.state.value?.number)
        assertEquals("windows", phone.approver!!.state.value?.system)

        // Pressed only on the phone, nothing is signed.
        phone.approver!!.theyMatch(Decision())
        delay(60)
        assertEquals(1, service.list?.size)
        joiner.theyMatch()
        phone.request(RequestStep.DONE)
        eventually("the laptop to be in") { laptop.member != null }

        val list = laptop.member!!.state.value.list
        assertEquals(service.list, list)
        assertEquals(list, phone.member!!.state.value.list)
        assertFalse(laptop.member!!.state.value.mayApprove)
        assertNull(laptop.newCode)
        assertNull(platform.secrets.get(ENTERING))
        assertTrue(service.sessions.isEmpty())
        // It has no right, so it signs nobody in and takes nobody out.
        assertEquals("This device cannot change that. Do it on a device that can approve others.", runCatching { laptop.member!!.remove(setOf(list.devices.first().id)) }.exceptionOrNull()?.accountTrouble())

        phone.member!!.mayApprove(list.devices.last().id, true)
        laptop.member!!.sync()
        assertTrue(laptop.member!!.state.value.mayApprove)
    }

    @Test
    fun anAppThatWasClosedGoesOnWithItsRequest() = world {
        val (platform, phone) = first()
        val (theirs, laptop, joiner) = ask(phone, "Laptop")
        val number = joiner.state.value.number
        watching.forEach { it.cancelAndJoin() }
        // Both are started again in the middle of it.
        val phone2 = account(platform).also { it.start() }
        phone2.look(phone2.member!!)
        phone2.request(RequestStep.COMPARE)
        assertEquals(number, phone2.approver!!.state.value?.number)
        val laptop2 = account(theirs).also { it.start() }
        val joiner2 = laptop2.joiner()
        joiner2.until(JoinStep.COMPARE)
        assertEquals(number, joiner2.state.value.number)
        joiner2.theyMatch()
        phone2.approver!!.theyMatch(Decision())
        eventually("the laptop to be in") { laptop2.member != null }
        assertNull(laptop.member)
    }

    @Test
    fun aServiceBetweenThemShowsOtherNumbers() = world {
        val (_, phone) = first()
        // It tells the laptop another random value than the phone said.
        val wrong = ByteArray(32) { 7 }.toBase64Url()
        service.lie = { path, answer -> if ("/approvals/mine" in path) answer.changed("approval") { it.with("random", wrong.takeIf { _ -> it["random"] != JsonNull }) } else answer }
        val (platform, laptop, joiner) = ask(phone, "Laptop")
        assertNotEquals(joiner.state.value.number, phone.approver!!.state.value?.number)
        joiner.giveUp("The numbers were different.")
        assertEquals(JoinStep.OVER, joiner.state.value.step)
        phone.request(RequestStep.OVER)
        assertEquals("It was stopped on the other device.", phone.approver!!.state.value?.words)
        assertEquals(1, service.list?.size)
        assertNull(laptop.member)
        assertNull(platform.saved<SavedEntering>(ENTERING)?.join)
    }

    @Test
    fun keysThatWereNotPromisedAreRefused() = world {
        val (_, phone) = first()
        val other = ByteArray(32) { 9 }.toBase64Url()
        // The service knows the phone's number now, and shows it another random value of the laptop.
        service.lie = { path, answer -> if (path == "GET /v1/approvals") answer.changed("approval") { if (it["random"].let { one -> one == null || one == JsonNull }) it else it.with("random", other) } else answer }
        val (_, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        laptop.joiner().until(JoinStep.WAITING)
        phone.look(phone.member!!)
        phone.openRequest()
        phone.request(RequestStep.OVER)
        assertTrue("not what the other device promised" in phone.approver!!.state.value?.words.orEmpty())
        assertNull(phone.approver!!.state.value?.number)
        eventually("the laptop to be told") { service.approval?.state == "refused" }
    }

    @Test
    fun aFalseListIsNotTaken() = world {
        val (_, phone) = first()
        val (platform, laptop, joiner) = ask(phone, "Laptop")
        // Another list with the same names, made by whoever has the service.
        val thief = World(scope).also { it.first() }
        service.lie = { path, answer ->
            if (path == "GET /v1/trust") answer.with("entries", kotlinx.serialization.json.JsonArray(thief.service.entries.map(::JsonPrimitive))) else answer
        }
        joiner.theyMatch()
        phone.approver!!.theyMatch(Decision())
        joiner.until(JoinStep.OVER)
        assertTrue("not what you compared" in joiner.state.value.words.orEmpty())
        assertNull(laptop.member)
        assertNull(platform.secrets.get(MEMBERSHIP))
    }

    @Test
    fun aServiceThatApprovesBeforeThePressIsNotBelieved() = world {
        val (_, phone) = first()
        service.lie = { path, answer -> if (path == "GET /v1/approvals/mine") answer.changed("approval") { if (it["state"] == JsonPrimitive("revealed")) it.with("state", "approved") else it } else answer }
        val (_, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val joiner = laptop.joiner()
        joiner.until(JoinStep.WAITING)
        phone.look(phone.member!!)
        phone.openRequest()
        joiner.until(JoinStep.OVER)
        assertNull(laptop.member)
    }

    @Test
    fun thisWasNotMe() = world {
        val (_, phone) = first()
        val (_, laptop, joiner) = ask(phone, "Laptop")
        phone.approver!!.refuse()
        assertEquals(RequestStep.REFUSED, phone.approver!!.state.value?.step)
        joiner.until(JoinStep.OVER)
        assertEquals("This computer was refused on Pixel 9.", joiner.state.value.words)
        // Asked again it has other keys.
        val before = service.approval?.commitment
        laptop.entering().askAgain()
        laptop.joiner().until(JoinStep.WAITING)
        assertNotEquals(before, service.approval?.commitment)
    }

    @Test
    fun thePersonDoesNotConfirmOnThePhone() = world {
        val (platform, phone) = first()
        val (_, laptop, joiner) = ask(phone, "Laptop")
        platform.signingKeys.refuse = SigningRefused.saidNo()
        joiner.theyMatch()
        phone.approver!!.theyMatch(Decision())
        eventually("the refusal") { phone.approver!!.state.value?.words != null }
        assertEquals(RequestStep.COMPARE, phone.approver!!.state.value?.step)
        assertEquals("Approve Laptop", platform.signingKeys.asked.last())
        assertEquals(1, service.list?.size)
        platform.signingKeys.refuse = null
        phone.approver!!.theyMatch(Decision())
        eventually("the laptop to be in") { laptop.member != null }
    }

    @Test
    fun aFullAccountSwapsInOneStep() = world {
        val (_, phone) = first()
        val (_, old) = approve(phone, "Old PC")
        approve(phone, "Tablet", "android")
        val gone = phone.member!!.state.value.list.devices[1].id
        val (_, laptop, joiner) = ask(phone, "Laptop")
        assertEquals(3, joiner.state.value.full)
        assertTrue(phone.member!!.state.value.me!!.full)
        joiner.theyMatch()
        // Without a choice there is no room.
        phone.approver!!.theyMatch(Decision())
        eventually("no room") { phone.approver!!.state.value?.words != null }
        assertEquals("Your account has as many devices as it can have. Choose one that goes.", phone.approver!!.state.value?.words)
        phone.approver!!.theyMatch(Decision(mayApprove = true, replaces = gone))
        eventually("the laptop to be in") { laptop.member != null }
        val list = service.list!!
        assertEquals(listOf("Pixel 9", "Tablet", "Laptop"), list.devices.map { it.record.name })
        assertTrue(laptop.member!!.state.value.mayApprove)
        assertFailsWith<Exception> { old.look(old.member!!) }
        assertEquals(Standing.SIGNED_OUT, old.member!!.state.value.standing)
    }

    @Test
    fun aRemovalCountsAtTheComputersToo() = world {
        val (_, phone) = first()
        val (platform, laptop) = approve(phone, "Laptop")
        val office = computers.add(phone.member!!, "Office PC", ANSWERS)
        laptop.member!!.sync()
        // The service never tells the computer.
        office.hears = false
        laptop.openComputer(office.id)
        assertIs<ConnectionState.Connected>(laptop.settled())
        assertEquals(1, office.hellos.size)

        phone.removeDevices(setOf(phone.member!!.state.value.list.devices.last().id), emptySet(), stopAgents = true)
        eventually("the computer to be told") { office.held.devices.size == 1 }
        assertNotNull(office.hellos.last().entries)
        laptop.member!!.sync()
        assertEquals(Standing.SIGNED_OUT, laptop.member!!.state.value.standing)
        // With the entry itself it is an order.
        laptop.member!!.take(service.entries)
        assertEquals(Standing.REMOVED, laptop.member!!.state.value.standing)
        val signedOut = account(platform)
        signedOut.start()
        assertIs<Stage.Home>(signedOut.stage)
    }

    @Test
    fun aComputerThatIsBehindGetsTheListOnce() = world {
        val (_, phone) = first()
        val office = computers.add(phone.member!!, "Office PC", ANSWERS)
        office.hears = false
        val (_, laptop) = approve(phone, "Laptop")
        // The laptop opens its only computer by itself. That one has never heard of it.
        val stage = assertIs<Stage.Open>(laptop.stage)
        assertEquals("Office PC", stage.computer.name)
        assertIs<ConnectionState.Connected>(laptop.settled())
        assertEquals(listOf(false, true), office.hellos.map { it.entries != null })
        assertEquals(service.list!!.head, office.hellos.first().head)
        assertEquals(service.list, office.held)
        // The next time it needs no entries.
        laptop.leaveComputer()
        assertIs<Stage.Home>(laptop.stage)
        laptop.openComputer(office.id)
        laptop.settled()
        assertNull(office.hellos.last().entries)
    }

    @Test
    fun aComputerWithAnotherListStaysShut() = world {
        val (_, phone) = first()
        val office = computers.add(phone.member!!, "Office PC", ANSWERS)
        val other = World(scope).also { it.first() }
        office.held = other.service.list!!
        office.hears = false
        val held = office.held
        phone.openComputer(office.id)
        val blocked = withTimeout(20.seconds) { assertIs<Stage.Open>(phone.stage).api.rpc.state.first { it is ConnectionState.Blocked || office.hellos.size > 3 } }
        assertEquals(held, office.held)
        assertIs<ConnectionState>(blocked)
    }

    @Test
    fun theKeyOfAComputerComesFromTheList() = world {
        val (_, phone) = first()
        val office = computers.add(phone.member!!, "Office PC", ANSWERS)
        // `StandInConnect` answers a pass with a key that is none.
        phone.openComputer(office.id)
        assertIs<ConnectionState.Connected>(phone.settled())
        // A computer that is not in the list is not opened, whatever the service says.
        val stranger = service.register("Stranger", "key")
        phone.openComputer(stranger.id)
        assertEquals(Problem.COMPUTER_UNLINKED, assertIs<ConnectionState.Blocked>(phone.settled()).problem)
    }

    @Test
    fun aDeviceNeverGoesBack() = world {
        val (platform, phone) = first()
        val before = service.entries.toList() to service.list
        approve(phone, "Laptop")
        val member = phone.member!!
        val held = member.state.value.list

        // An old list is a delay and no order.
        service.entries = before.first.toMutableList()
        service.list = before.second
        member.sync()
        assertEquals(held, member.state.value.list)
        assertEquals(Standing.IN, member.state.value.standing)
        assertFalse(member.state.value.saved.branch)

        // Another entry in the place of one it knows.
        val key = platform.signingKeys.loadOrCreate("test")
        val id = keyId(key.publicKey)
        val host = app.zerohead.mobile.trust.HostRecord("srv", app.zerohead.mobile.crypto.P256.publicKey(ByteArray(32) { 5 }).let { it.joinToString("") { byte -> "%02x".format(byte) } }, "comp", 1, "PC", "linux", null)
        var forged = checkNotNull(before.second)
        repeat(3) { at ->
            val body = if (at == 0) Body.Host(host) else Body.RemoveHost("comp", true).takeIf { at == 1 } ?: Body.Recovery(app.zerohead.mobile.crypto.P256.publicKey(ByteArray(32) { 6 }).joinToString("") { "%02x".format(it) })
            val bytes = forged.next(id, 5, body).sign(key)
            forged = forged.add(bytes)
            service.entries += bytes.toBase64Url()
        }
        service.list = forged
        member.sync()
        assertTrue(member.state.value.saved.branch)
        assertEquals(held, member.state.value.list)
        // Kept, so it is still said after a restart, until it is put away.
        assertTrue(platform.saved<SavedMembership>(MEMBERSHIP)!!.branch)
        member.putBranchAway()
        assertFalse(member.state.value.saved.branch)
        // Nothing is signed on top of a list that is not the service's.
        assertFailsWith<Exception> { member.newRecoveryCode() }
        assertEquals(held, member.state.value.list)
    }

    @Test
    fun whateverIsNoOrderChangesNothing() = world {
        val (_, phone) = first()
        val held = phone.member!!.state.value.list
        for (lie in listOf<(JsonObject) -> JsonObject>({ it.with("list", null).with("entries", null) }, { it.with("account_id", "somebody") }, { it.with("entries", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("!!")))) })) {
            service.lie = { path, answer -> if (path == "GET /v1/trust") lie(answer) else answer }
            val _ = runCatching { phone.member!!.sync() }
            assertEquals(held, phone.member!!.state.value.list)
            assertEquals(Standing.IN, phone.member!!.state.value.standing)
        }
        service.lie = null
        service.devices.first().gone = true
        phone.member!!.sync()
        assertEquals(Standing.SIGNED_OUT, phone.member!!.state.value.standing)
        service.devices.first().gone = false
        phone.member!!.sync()
        assertEquals(Standing.IN, phone.member!!.state.value.standing)
    }

    @Test
    fun twoChangesAtOnce() = world {
        val (_, phone) = first()
        val (_, laptop) = approve(phone, "Laptop", decision = Decision(mayApprove = true))
        phone.member!!.newRecoveryCode()
        // The laptop has not heard of it, and signs again on top.
        val code = laptop.member!!.newRecoveryCode()
        assertEquals(4, service.list?.size)
        assertEquals(service.list, laptop.member!!.state.value.list)
        phone.member!!.sync()
        // The phone's code was replaced, so it no longer says that it was made here.
        assertNull(phone.member!!.state.value.recovery)
        assertNotNull(laptop.member!!.state.value.recovery)
        assertTrue(code.length == 35)
    }

    @Test
    fun theRecoveryCodeLetsANewDeviceIn() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        approve(phone, "Tablet")
        approve(phone, "Old PC")
        val (_, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val joiner = laptop.joiner()
        joiner.until(JoinStep.WAITING)
        val entering = laptop.entering()
        suspend fun words(typed: String) = runCatching { entering.checkCode(typed) }.exceptionOrNull()?.accountTrouble()
        assertEquals("A recovery code has 30 letters and digits. Check what you typed.", words("abc"))
        assertEquals("That is not the recovery code of this account, or a newer one was made since.", words("0".repeat(30)))
        val list = entering.checkCode(code.lowercase().replace("-", " "))
        assertEquals(3, list.devices.size)
        // Full, so it takes the place of one.
        entering.recover(code, setOf(list.devices.first().id), stopAgents = true)
        val member = assertNotNull(laptop.member)
        assertTrue(member.state.value.mayApprove)
        assertEquals(listOf("Tablet", "Old PC", "Laptop"), service.list!!.devices.map { it.record.name })
        assertNotEquals(code, assertNotNull(laptop.newCode))
        assertNotNull(member.state.value.recovery)
        // The request it had made before is given up.
        assertEquals("cancelled", service.approval?.state)

        val (_, thief) = device("Thief")
        thief.signIn(EMAIL, PASSWORD)
        assertFailsWith<AccountProblem> { thief.entering().checkCode(code) }
        phone.member!!.sync()
        assertEquals(Standing.SIGNED_OUT, phone.member!!.state.value.standing)
    }

    @Test
    fun startingAgainWaitsForADay() = world {
        val (_, phone) = first()
        val office = computers.add(phone.member!!, "Office PC", ANSWERS)
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        laptop.entering().restart("12345678")
        assertIs<EnterStep.Restarting>(laptop.entering().step.value)
        assertNotNull(laptop.entering().takeCode())
        laptop.entering().codeShown(kept = true)

        // The phone is told and stops it.
        phone.look(phone.member!!)
        assertNotNull(phone.member!!.state.value.restart)
        phone.connect.stopRestart(phone.member!!.credential)
        laptop.entering().begin()
        assertEquals(EnterStep.Stopped, laptop.entering().step.value)
        assertEquals(phone.member!!.state.value.list.id, service.list?.id)

        laptop.entering().restart("12345678")
        laptop.entering().takeCode()
        laptop.entering().codeShown(kept = true)
        service.restartNow()
        // Also when the app was closed all day.
        val again = account(platform)
        again.start()
        eventually("the new list") { again.member != null }
        val state = again.member!!.state.value
        assertEquals(listOf("Laptop"), state.list.devices.map { it.record.name })
        assertNotNull(state.recovery?.savedAt)
        assertIs<Stage.Home>(again.stage)
        // The old device keeps its own list, and the computer too.
        phone.member!!.sync()
        assertEquals(Standing.SIGNED_OUT, phone.member!!.state.value.standing)
        assertNotEquals(state.list.id, office.held.id)
    }

    @Test
    fun startingAgainIsAtOnceWhenNobodyWasThere() = world {
        first()
        service.now = { 1_800_000_000_000 + 40 * 86_400_000L }
        val (_, laptop) = device("Laptop")
        laptop.signIn(EMAIL, PASSWORD)
        laptop.entering().restart("12345678")
        assertEquals("Laptop", laptop.member?.state?.value?.list?.devices?.single()?.record?.name)
        assertNotNull(laptop.newCode)
    }

    @Test
    fun signingOut() = world {
        val (platform, phone) = first()
        val (_, laptop) = approve(phone, "Laptop")
        laptop.signOut()
        assertEquals(Stage.SignedOut, laptop.stage)
        assertEquals(1, service.list?.devices?.size)
        // The only one that may approve stays in the list, and its credential is over.
        phone.member!!.sync()
        service.down = true
        assertFailsWith<Exception> { phone.signOut() }
        assertNotNull(phone.member)
        service.down = false
        phone.signOut()
        assertEquals(1, service.list?.devices?.size)
        assertTrue(service.devices.first().gone)
        assertNull(phone.member)
        assertNull(platform.secrets.get(MEMBERSHIP))
    }

    @Test
    fun theAccountIsDeletedByATrustedDevice() = world {
        val (_, phone) = first()
        val (_, laptop) = approve(phone, "Laptop")
        val session = phone.connect.signIn(EMAIL, PASSWORD)
        phone.deleteAccount(session, stopAgents = false)
        assertEquals(Stage.SignedOut, phone.stage)
        assertEquals(false, service.list?.closed)
        // The entry is the order for everybody else.
        laptop.member!!.sync()
        assertEquals(Standing.CLOSED, laptop.member!!.state.value.standing)
    }

    /** The zerohead beside a desktop app. */
    private class Beside(val key: ByteArray) : ServerBeside {
        var attached: List<String>? = null
        var detached: Boolean? = null
        override suspend fun offer(service: String) = HostOffer("server-1", key, 1, "Office PC", "windows")
        override suspend fun attach(service: String, accountId: String, email: String, computerId: String, credential: String, entries: List<String>) {
            assertTrue(credential.startsWith("zhc_"))
            attached = entries
        }
        override suspend fun detach(stopAgents: Boolean) {
            detached = stopAgents
        }
    }

    @Test
    fun aDesktopAddsTheZeroheadBesideIt() = world {
        val beside = Beside(app.zerohead.mobile.crypto.Crypto.ephemeralKey().publicKey)
        val (_, desktop) = device("Office PC", "windows", beside = beside)
        desktop.signUp(EMAIL, PASSWORD)
        desktop.entering().confirmEmail("123456")
        assertNull(desktop.addThisComputer())
        assertEquals(service.entries, beside.attached)
        val host = service.list!!.hosts.single().record
        assertEquals(service.list!!.devices.single().id, host.app)
        // The app and its computer count as one.
        assertEquals(1, desktop.member!!.state.value.installations.size)

        // One without the right asks for it.
        val other = Beside(app.zerohead.mobile.crypto.Crypto.ephemeralKey().publicKey).let { object : ServerBeside by it {
            override suspend fun offer(service: String) = it.offer(service).run { HostOffer("server-2", hostKey, 1, "Laptop", "linux") }
            override suspend fun attach(service: String, accountId: String, email: String, computerId: String, credential: String, entries: List<String>) = it.attach(service, accountId, email, computerId, credential, entries)
        } to it }
        val (_, laptop, joiner) = ask(desktop, "Laptop", "linux", other.first)
        joiner.theyMatch()
        desktop.approver!!.theyMatch(Decision())
        eventually("the laptop to be in") { laptop.member != null }
        desktop.approver!!.close()
        val adding = assertNotNull(laptop.addThisComputer())
        watching += scope.launch { adding.run() }
        adding.until(JoinStep.WAITING)
        desktop.look(desktop.member!!)
        desktop.openRequest()
        desktop.request(RequestStep.COMPARE)
        assertFalse(desktop.approver!!.state.value!!.newDevice)
        assertFalse(desktop.approver!!.state.value!!.oneMore)
        adding.until(JoinStep.COMPARE)
        assertEquals(adding.state.value.number, desktop.approver!!.state.value?.number)
        adding.theyMatch()
        desktop.approver!!.theyMatch(Decision())
        adding.until(JoinStep.DONE)
        assertEquals(service.entries, other.second.attached)
        assertEquals(service.list!!.device(laptop.member!!.state.value.saved.keyId)!!.id, service.list!!.hosts.last().record.app)

        laptop.signOut(stopAgents = false)
        assertEquals(1, service.list!!.hosts.size)
        assertEquals(false, service.list!!.removedHosts.values.single())
        desktop.signOut(stopAgents = true)
        assertEquals(true, beside.detached)
        assertTrue(service.list!!.hosts.isEmpty())
    }

    @Test
    fun anAccountFromBeforeWorksAsBefore() = world {
        service.email = EMAIL
        service.password = PASSWORD
        service.register("Studio Mac", "key")
        service.register("Attic", "key")
        val (platform, phone) = device("Pixel 9")
        phone.signIn(EMAIL, PASSWORD)
        assertEquals(EMAIL, assertIs<Stage.Computers>(phone.stage).signIn.email)
        assertNull(phone.member)
        assertNull(platform.secrets.get(ENTERING))
        assertEquals(2, phone.computers((phone.stage as Stage.Computers).signIn).size)
        // It asks to be let in, and there is no list yet.
        phone.joinTheList()
        eventually("the way back") { phone.stage is Stage.Computers }
        assertNotNull(phone.notice)
    }

    @Test
    fun anOldSignInGoesOnceThePhoneIsIn() = world {
        val (_, first) = first("Office PC")
        val (platform, phone) = device("Pixel 9")
        val session = service.session()
        val old = SignIn(session, EMAIL, ConnectDevice("old-1", "Pixel 9", "key"), ConnectComputer("computer-9", "Studio Mac"))
        service.devices += StandInConnect.Device("old-1", "key", "Pixel 9", "none", before = true)
        platform.secrets.set(Account.SIGN_IN, WireJson.encodeToString(old))
        platform.secrets.set("pin:computer-9", "key")
        phone.start()
        assertIs<Stage.Open>(phone.stage)
        phone.joinTheList()
        val joiner = phone.joiner()
        joiner.until(JoinStep.WAITING)
        // Changed their mind: the old one still works.
        phone.stopEntering()
        assertIs<Stage.Open>(phone.stage)
        assertTrue(session in service.sessions)

        phone.joinTheList()
        val again = phone.joiner()
        again.until(JoinStep.WAITING)
        first.look(first.member!!)
        first.openRequest()
        again.until(JoinStep.COMPARE)
        first.request(RequestStep.COMPARE)
        again.theyMatch()
        first.approver!!.theyMatch(Decision(mayApprove = true))
        eventually("the phone to be in") { phone.member != null && phone.stage is Stage.Home }
        assertNull(platform.secrets.get(Account.SIGN_IN))
        assertNull(platform.secrets.get("pin:computer-9"))
        assertTrue(service.devices.none { it.before })
        assertFalse(session in service.sessions)
    }

    @Test
    fun googleComesBackWithWhatWasAsked() = world {
        service.email = EMAIL
        service.confirmed = true
        var answer: (String) -> String? = { null }
        val addresses = mutableListOf<String>()
        val (_, phone) = device("Pixel 9", browser = object : BrowserSignIn {
            override suspend fun ask(address: (to: String) -> String): String? = answer(address("to=android").also { addresses += it })
        })
        assertFalse(phone.signInWithGoogle())
        fun state(address: String) = address.substringAfter("&state=")
        assertTrue(addresses.single().matches(Regex("https://connect\\.invalid/sign-in/google\\?to=android&challenge=[A-Za-z0-9_-]{43}&state=[A-Za-z0-9_-]{43}")))
        answer = { "$SERVICE/app/signed-in?code=good&state=somebody" }
        assertFailsWith<AccountProblem> { phone.signInWithGoogle() }
        answer = { "$SERVICE/app/signed-in?error=not_linked&state=${state(it)}" }
        assertTrue("has a password" in assertFailsWith<AccountProblem> { phone.signInWithGoogle() }.message.orEmpty())
        assertEquals(0, service.asked.count { "exchange" in it })
        answer = { "$SERVICE/app/signed-in?code=good&state=${state(it)}" }
        assertTrue(phone.signInWithGoogle())
        assertTrue(phone.member!!.state.value.saved.google)
        assertEquals(addresses.size, addresses.map(::state).toSet().size)
    }

    @Test
    fun aPushSaysWhoSignsIn() = world {
        val notifications = MemoryNotifications()
        val platform = MemoryPlatform(SERVICE, service = service.engine, deviceName = "Pixel 9", notifications = notifications)
        assertNull(accountNotice(platform))
        val phone = account(platform)
        phone.signUp(EMAIL, PASSWORD)
        phone.entering().confirmEmail("123456")
        assertNull(accountNotice(platform))
        val (_, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        laptop.joiner().until(JoinStep.WAITING)
        val notice = assertNotNull(accountNotice(platform))
        assertEquals("New sign-in: Laptop, Windows", notice.title)
        assertEquals(ACCOUNT_PATH, notice.path)
        service.down = true
        assertEquals("Something about your account may need you.", accountNotice(platform)?.body)
        service.down = false
        // Looked at already, so there is nothing more to say.
        phone.look(phone.member!!)
        phone.openRequest()
        assertNull(accountNotice(platform))
    }

    @Test
    fun signaturesOfThePhonesBecomeSixtyFourBytes() {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        repeat(300) { round ->
            val message = "message $round".encodeToByteArray()
            val der = Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(message); sign() }
            val raw = rawSignature(der)
            assertEquals(64, raw.size)
            assertTrue(Signature.getInstance("SHA256withECDSAinP1363Format").run { initVerify(pair.public); update(message); verify(raw) })
        }
        // Short numbers keep their place.
        assertContentEquals(ByteArray(64).also { it[31] = 5; it[63] = 7 }, rawSignature(byteArrayOf(0x30, 6, 2, 1, 5, 2, 1, 7)))
        for (bad in listOf(byteArrayOf(), byteArrayOf(0x30, 6, 2, 1, 5, 2, 1), byteArrayOf(0x30, 7, 2, 1, 5, 2, 1, 7, 0), byteArrayOf(0x31, 6, 2, 1, 5, 2, 1, 7), byteArrayOf(0x30, 6, 2, 5, 5, 2, 1, 7))) {
            assertFailsWith<IllegalArgumentException> { rawSignature(bad) }
        }
    }

    @Test
    fun namesAreCutToWhatAnEntryTakes() {
        assertEquals("Device", recordName(" \u0000\n "))
        assertEquals("Jo's phone", recordName("Jo's\u0007 phone"))
        val long = recordName("é".repeat(100))
        assertEquals(64, long.length)
        assertTrue(recordName("a" + "😀".repeat(60)).encodeToByteArray().size <= 128)
        assertFalse('\uFFFD' in recordName("a" + "😀".repeat(60)).encodeToByteArray().decodeToString())
        assertEquals("Laptop", shown("Lap\u202etop\u200b"))
        assertEquals("Pixel 9, Office PC or iPad", either(listOf("Pixel 9", "Office PC", "iPad")))
    }
}

private fun JsonObject.with(name: String, value: Any?): JsonObject = JsonObject(this + of(name to value))

private fun JsonObject.changed(name: String, change: (JsonObject) -> JsonObject): JsonObject = (this[name] as? JsonObject)?.let { with(name, change(it.jsonObject)) } ?: this

internal fun Account.entering(): Entering = assertIs<Stage.Entering>(stage).entering

internal suspend fun eventually(what: String, look: () -> Boolean) = try {
    withTimeout(20.seconds) { while (!look()) delay(5) }
} catch (error: kotlinx.coroutines.TimeoutCancellationException) {
    throw AssertionError("Waiting for $what", error)
}

internal suspend fun Joiner.until(step: JoinStep) = eventually("$step, and it is ${state.value}") { state.value.step == step }

internal suspend fun Account.request(step: RequestStep) = eventually("$step") { approver?.state?.value?.step == step }

/** Connected, or stopped for good. */
internal suspend fun Account.settled(): ConnectionState = withTimeout(20.seconds) { assertIs<Stage.Open>(stage).api.rpc.state.first { it is ConnectionState.Connected || it is ConnectionState.Blocked } }
