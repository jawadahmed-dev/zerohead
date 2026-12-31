package app.zerohead.mobile.account

import app.zerohead.mobile.MemoryNotifications
import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.connect.AccountService
import app.zerohead.mobile.connect.AccountSession
import app.zerohead.mobile.connect.AskedApproval
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.ConnectDevice
import app.zerohead.mobile.connect.ConnectHttp
import app.zerohead.mobile.connect.RegisteredComputer
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.P256
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.rawSignature
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.data.WireJson
import app.zerohead.mobile.platform.ApprovalPassword
import app.zerohead.mobile.platform.BrowserSignIn
import app.zerohead.mobile.platform.Confirmation
import app.zerohead.mobile.platform.HostOffer
import app.zerohead.mobile.platform.OwnPlace
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.platform.SigningRefused
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.Problem
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.DeviceRecord
import app.zerohead.mobile.trust.Hex
import app.zerohead.mobile.trust.HostRecord
import app.zerohead.mobile.trust.Offer
import app.zerohead.mobile.trust.TrustList
import app.zerohead.mobile.trust.commitment
import app.zerohead.mobile.trust.keyId
import app.zerohead.mobile.trust.sign
import app.zerohead.mobile.trust.toHex
import dev.whyoleg.cryptography.random.CryptographyRandom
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private const val EMAIL = "jo@acme.example"
private const val PASSWORD = "correct horse"

/** The whole way of an account with a list of devices, with several devices against one stand-in service. */
class AccountTest {
    private class World(val scope: CoroutineScope) {
        val service = StandInConnect()
        val computers = Computers(service)
        val watching = mutableListOf<Job>()
        val platforms = mutableMapOf<String, MemoryPlatform>()

        fun device(name: String, system: String = "android", browser: BrowserSignIn? = null, beside: ServerBeside? = null, platform: MemoryPlatform? = null) =
            (platform ?: MemoryPlatform(SERVICE, service = service.engine, deviceName = name, system = system, browser = browser, beside = beside)).let { platforms[name] = it; it to account(it) }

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
            // Only the service has said a name so far.
            assertEquals("", on.approver!!.state.value?.name)
            on.openRequest()
            joiner.until(JoinStep.COMPARE)
            on.request(RequestStep.COMPARE)
            assertEquals(shown(name), on.approver!!.state.value?.name)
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
            val world = World(scope)
            // Also after a failure, or what still asks every few milliseconds keeps the test from ending.
            try {
                world.test()
                // Whatever was signed, the service had been asked about it first.
                assertEquals(emptyList(), world.service.unchecked)
            } finally {
                withContext(NonCancellable) { scope.coroutineContext[Job]!!.cancelAndJoin() }
            }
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

    /** The first entry says when the list began, so Connect takes none from a device with a wrong clock. */
    @Test
    fun aDeviceWithAWrongDateIsToldSo() = world {
        val platform = MemoryPlatform(SERVICE, service = service.engine, deviceName = "Pixel 9")
        var ahead = 2 * 86_400_000L
        val account = Account(platform, scope, computers, 5.milliseconds, { service.now() + ahead })
        account.signUp(EMAIL, PASSWORD)
        account.entering().confirmEmail("123456")
        assertTrue("The date on this device is wrong" in assertIs<EnterStep.Failed>(account.entering().step.value).words)
        assertNull(service.list)
        // Set right, and tried again with new keys.
        ahead = 0
        account.entering().begin()
        assertEquals(service.list, assertNotNull(account.member).state.value.list)
        assertNotNull(account.newCode)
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
        val code = again.member!!.newRecoveryCode().words
        assertEquals(2, service.list?.size)
        assertEquals(service.list?.head, again.member!!.state.value.list.head)
        assertEquals(service.list?.recoveryKey, app.zerohead.mobile.trust.recoveryKey(code, service.accountId, service.list!!.firstDevice)?.publicKey?.toHex())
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
        // The last thing it does, after it is in.
        eventually("the session to be over") { service.sessions.isEmpty() }
        // It has no right, so it signs nobody in and takes nobody out.
        assertEquals("This device cannot change that. Do it on a device that can approve others.", runCatching { laptop.member!!.remove(setOf(list.devices.first().id)) }.exceptionOrNull()?.accountTrouble())

        phone.member!!.mayApprove(list.devices.last().id, true)
        laptop.member!!.sync()
        assertTrue(laptop.member!!.state.value.mayApprove)
    }

    @Test
    fun anAppThatWasClosedWhileComparingBeginsAnew() = world {
        val (platform, phone) = first()
        val (theirs, laptop, joiner) = ask(phone, "Laptop")
        val number = joiner.state.value.number
        watching.forEach { it.cancelAndJoin() }
        assertNull(theirs.saved<SavedEntering>(ENTERING)?.join)
        // The laptop asks again, and with it the first request is gone.
        val laptop2 = account(theirs).also { it.start() }
        val joiner2 = laptop2.joiner()
        joiner2.until(JoinStep.WAITING)
        phone.request(RequestStep.OVER)
        phone.approver!!.close()
        phone.look(phone.member!!)
        phone.openRequest()
        joiner2.until(JoinStep.COMPARE)
        phone.request(RequestStep.COMPARE)
        assertNotEquals(number, joiner2.state.value.number)

        // Now the phone is closed. It has nothing to make the number from, so it says no.
        val phone2 = account(platform).also { it.start() }
        phone2.look(phone2.member!!)
        assertEquals(RequestStep.OVER, phone2.approver!!.state.value?.step)
        assertTrue("closed in between" in phone2.approver!!.state.value?.words.orEmpty())
        joiner2.until(JoinStep.OVER)
        assertEquals(1, service.list?.size)
        assertNull(laptop.member)
        assertNull(laptop2.member)
    }

    @Test
    fun anAppThatWasClosedAfterThePressGoesOn() = world {
        val (_, phone) = first()
        val (theirs, laptop, joiner) = ask(phone, "Laptop")
        joiner.theyMatch()
        watching.forEach { it.cancelAndJoin() }
        phone.approver!!.theyMatch(Decision())
        phone.request(RequestStep.DONE)
        val again = account(theirs).also { it.start() }
        again.joiner()
        eventually("the laptop to be in") { again.member != null }
        assertEquals(service.list, again.member!!.state.value.list)
        assertNull(laptop.member)
    }

    @Test
    fun aServiceBetweenThemShowsOtherNumbers() = world {
        val (_, phone) = first()
        // It tells the laptop another random value than the phone said, from the first answer on.
        val wrong = ByteArray(32) { 7 }.toBase64Url()
        service.lie = { path, answer -> if ("/approvals/mine" in path) answer.changed("approval") { it.with("random", wrong.takeIf { _ -> it["random"] != JsonNull }) } else answer }
        val (platform, laptop, joiner) = ask(phone, "Laptop")
        assertNotEquals(joiner.state.value.number, phone.approver!!.state.value?.number)
        joiner.theyDiffer()
        assertEquals(JoinStep.OVER, joiner.state.value.step)
        assertTrue(joiner.state.value.alarm)
        phone.request(RequestStep.OVER)
        assertEquals("The request is over. If it was you, start it again there.", phone.approver!!.state.value?.words)
        assertEquals(1, service.list?.size)
        assertNull(laptop.member)
        assertNull(platform.saved<SavedEntering>(ENTERING)?.join)
    }

    @Test
    fun differentNumbersAreAnAlarmOnTheOtherSideToo() = world {
        val (_, phone) = first()
        val (_, _, joiner) = ask(phone, "Laptop")
        phone.approver!!.refuse(differ = true)
        assertTrue(phone.approver!!.state.value!!.alarm)
        assertEquals(RequestStep.REFUSED, phone.approver!!.state.value?.step)
        joiner.until(JoinStep.OVER)
        assertEquals(1, service.list?.size)
    }

    /**
     * Every value the service carries, changed from every step on. The device that asks finds it, or both
     * show different numbers. In no case is anything signed or anybody in.
     */
    @Test
    fun whatTheServiceChangesForTheOneThatAsks() {
        val other = "ab".repeat(32)
        val values = mapOf("random" to ByteArray(32) { 7 }.toBase64Url(), "list_id" to other, "head" to other, "approver" to other)
        for ((field, value) in values) for (from in listOf("opened", "revealed", "confirmed")) world {
            val (_, phone) = first()
            val at = listOf("opened", "revealed", "confirmed", "approved").let { it.drop(it.indexOf(from)) }
            service.lie = { path, answer -> if ("/approvals/mine" in path) answer.changed("approval") { if (it.getValue("state").jsonPrimitive.content in at) it.with(field, value) else it } else answer }
            val (_, laptop) = device("Laptop", "windows")
            laptop.signIn(EMAIL, PASSWORD)
            val joiner = laptop.joiner()
            joiner.until(JoinStep.WAITING)
            phone.look(phone.member!!)
            phone.openRequest()
            val what = "$field from $from"
            if (from == "opened" && field == "random") {
                joiner.until(JoinStep.COMPARE)
                phone.request(RequestStep.COMPARE)
                assertNotEquals(phone.approver!!.state.value?.number, joiner.state.value.number, what)
            } else {
                if (from == "confirmed") {
                    joiner.until(JoinStep.COMPARE)
                    joiner.theyMatch()
                }
                joiner.until(JoinStep.OVER)
                assertTrue(joiner.state.value.alarm, what)
                assertNull(joiner.state.value.number, what)
            }
            // Nothing was shown to a service whose first answer does not hold.
            if (from == "opened" && field != "random") assertEquals(0, service.asked.count { "reveal" in it }, what)
            assertEquals(1, service.list?.size, what)
            assertNull(laptop.member, what)
        }
    }

    @Test
    fun whatTheServiceChangesForTheOneThatApproves() {
        val other = "ab".repeat(32)
        val bytes = ByteArray(32) { 7 }.toBase64Url()
        val values = mapOf("commitment" to other, "approver_random" to bytes, "list_id" to other, "head" to other, "approver" to other, "offer" to bytes, "random" to bytes)
        for ((field, value) in values) for (from in listOf("opened", "revealed", "confirmed")) world {
            val (platform, phone) = first()
            val at = listOf("opened", "revealed", "confirmed", "approved").let { it.drop(it.indexOf(from)) }
            service.lie = { path, answer ->
                if (path == "GET /v1/approvals") answer.changed("approval") { if (it.getValue("state").jsonPrimitive.content in at && it[field].let { now -> now != null && now != JsonNull }) it.with(field, value) else it } else answer
            }
            val (_, laptop) = device("Laptop", "windows")
            laptop.signIn(EMAIL, PASSWORD)
            val joiner = laptop.joiner()
            joiner.until(JoinStep.WAITING)
            phone.look(phone.member!!)
            phone.openRequest()
            if (from == "confirmed") {
                phone.request(RequestStep.COMPARE)
                joiner.until(JoinStep.COMPARE)
                joiner.theyMatch()
            }
            val what = "$field from $from"
            phone.request(RequestStep.OVER)
            assertTrue(phone.approver!!.state.value!!.alarm, what)
            assertNull(phone.approver!!.state.value?.number, what)
            eventually("$what: the laptop to be told") { service.approval?.state == "refused" }
            assertEquals(1, service.list?.size, what)
            assertEquals(1, platform.signingKeys.asked.size, what)
            assertNull(laptop.member, what)
        }
    }

    @Test
    fun oneRandomValueForEachRequest() = world {
        val (_, phone) = first()
        val (_, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        val joiner = laptop.joiner()
        joiner.until(JoinStep.WAITING)
        phone.look(phone.member!!)
        // It arrived, and the answer was lost.
        service.lose = "POST /v1/approvals/${service.approval!!.id}/open"
        assertFailsWith<Exception> { phone.openRequest() }
        val said = assertNotNull(service.approval?.random)
        phone.openRequest()
        phone.request(RequestStep.COMPARE)
        joiner.until(JoinStep.COMPARE)
        assertEquals(said, service.approval?.random)
        assertEquals(joiner.state.value.number, phone.approver!!.state.value?.number)
    }

    @Test
    fun aFalseListIsNotTaken() {
        // Another list with the same names, made by whoever has the service. It is found before anything is
        // shown, and also when it only comes at the end.
        for (late in listOf(false, true)) world {
            val (_, phone) = first()
            val thief = World(scope).also { it.first() }
            val lie: (String, JsonObject) -> JsonObject = { path, answer ->
                if (path == "GET /v1/trust") answer.with("entries", JsonArray(thief.service.entries.map(::JsonPrimitive))) else answer
            }
            val (platform, laptop) = device("Laptop", "windows")
            laptop.signIn(EMAIL, PASSWORD)
            val joiner = laptop.joiner()
            joiner.until(JoinStep.WAITING)
            phone.look(phone.member!!)
            if (late) {
                phone.openRequest()
                joiner.until(JoinStep.COMPARE)
                phone.request(RequestStep.COMPARE)
                service.lie = lie
                joiner.theyMatch()
                phone.approver!!.theyMatch(Decision())
            } else {
                phone.member!!.sync()
                service.lie = { path, answer -> if (service.approval?.state == "opened") lie(path, answer) else answer }
                phone.openRequest()
            }
            joiner.until(JoinStep.OVER)
            assertTrue(joiner.state.value.alarm)
            assertNull(laptop.member)
            assertNull(platform.secrets.get(MEMBERSHIP))
            if (!late) assertEquals(0, service.asked.count { "reveal" in it })
        }
    }

    @Test
    fun aListOfAnotherAccountOrServiceIsNotTaken() {
        for (lie in listOf<(JsonObject) -> JsonObject>({ it.with("account_id", "somebody") })) world {
            first()
            service.lie = { path, answer -> if (path == "GET /v1/trust") lie(answer) else answer }
            val (_, laptop) = device("Laptop", "windows")
            laptop.signIn(EMAIL, PASSWORD)
            val joiner = laptop.joiner()
            joiner.until(JoinStep.OVER)
            assertTrue(joiner.state.value.alarm)
            assertEquals(0, service.asked.count { it == "POST /v1/approvals" })
        }
    }

    /** What Connect does after a no: it puts the keys it was shown into the list, so that the next try finds them there. */
    @Test
    fun afterANoTheKeysAreNeverUsedAgain() = world {
        val (platform, phone) = first()
        val (theirs, laptop, joiner) = ask(phone, "Laptop")
        val shown = checkNotNull(Offer.parse(checkNotNull(service.approval?.offer).fromBase64Url()).device)
        joiner.theyDiffer()
        phone.request(RequestStep.OVER)
        phone.approver!!.close()
        val entry = checkNotNull(service.list).next(phone.member!!.state.value.saved.keyId, 1, Body.Device(shown, true)).sign(checkNotNull(platform.signingKeys.load("test")))
        service.force(entry, shown.name)
        phone.member!!.sync()

        // At once, and after the app was closed: another key, and another number to compare.
        laptop.entering().askAgain()
        val next = laptop.joiner()
        next.until(JoinStep.WAITING)
        assertNull(laptop.member)
        watching.forEach { it.cancelAndJoin() }
        val again = account(theirs).also { it.start() }
        val last = again.joiner()
        last.until(JoinStep.WAITING)
        assertNull(again.member)
        phone.look(phone.member!!)
        phone.openRequest()
        last.until(JoinStep.COMPARE)
        val offered = checkNotNull(Offer.parse(checkNotNull(service.approval?.offer).fromBase64Url()).device)
        assertNotEquals(shown.signKey, offered.signKey)
        assertNotEquals(shown.agreeKey, offered.agreeKey)
        assertNull(again.member)
    }

    /** The key of the zerohead beside an app is offered together with those of the app, so the same holds for it. */
    @Test
    fun afterANoTheKeyOfTheComputerIsNeverUsedAgain() = world {
        val (platform, phone) = first()
        val pc = Beside("server-b", "Laptop", service)
        val (theirs, laptop) = device("Laptop", "windows", beside = pc)
        laptop.signIn(EMAIL, PASSWORD)
        suspend fun Account.asks(): Joiner {
            entering().withComputer = true
            entering().askAgain()
            return joiner().also { it.until(JoinStep.WAITING) }
        }
        // The service saw it when the computer got its place.
        laptop.asks().giveUp()
        assertEquals(1, pc.withdrawn)
        assertTrue(service.computers.isEmpty())

        suspend fun Joiner.compares(): HostRecord {
            phone.look(phone.member!!)
            phone.openRequest()
            until(JoinStep.COMPARE)
            return checkNotNull(Offer.parse(checkNotNull(service.approval?.offer).fromBase64Url()).host)
        }
        val differs = laptop.asks()
        val shown = differs.compares()
        differs.theyDiffer()
        assertEquals(2, pc.withdrawn)
        assertNotEquals(shown.hostKey, pc.key.toHex())
        phone.request(RequestStep.OVER)
        phone.approver!!.close()

        // The app is closed over it, and nobody sees the end.
        laptop.asks().compares()
        watching.forEach { it.cancelAndJoin() }
        assertEquals(2, pc.withdrawn)
        val again = account(theirs).also { it.start() }
        again.asks().giveUp()
        assertEquals(4, pc.withdrawn)

        // The service put a key into the list that nobody here said yes to.
        pc.withdrawn = 1
        val entry = checkNotNull(service.list).next(phone.member!!.state.value.saved.keyId, 1, Body.Host(shown.copy(app = null))).sign(checkNotNull(platform.signingKeys.load("test")))
        service.put(entry)
        again.asks()
        assertEquals(2, pc.withdrawn)
        assertNotEquals(shown.hostKey, service.computers.last().key.fromBase64Url().toHex())
    }

    /** Its record and its key are of the list that it is in. */
    @Test
    fun aComputerOfAnotherAccountIsNotOffered() = world {
        val pc = Beside("server-b", "Laptop", service).also { it.computerId = "computer-of-somebody" }
        val (_, laptop) = device("Laptop", "windows", beside = pc)
        laptop.signUp(EMAIL, PASSWORD)
        laptop.entering().confirmEmail("123456")
        assertEquals(NOT_THIS_ACCOUNT, assertFailsWith<AccountProblem> { laptop.addThisComputer() }.message)

        val (_, other) = device("Desk", "windows", beside = pc)
        other.signIn(EMAIL, PASSWORD)
        other.entering().withComputer = true
        other.entering().askAgain()
        val joiner = other.joiner()
        joiner.until(JoinStep.OVER)
        assertEquals(NOT_THIS_ACCOUNT, joiner.state.value.words)
        assertFalse(joiner.state.value.alarm)
        assertTrue(service.computers.isEmpty())
        assertNull(service.approval)
        assertEquals(0, pc.withdrawn)
    }

    /** A list that somebody else began, with the public keys of [victim] in it as a trusted device. */
    private suspend fun World.falseList(victim: Account): Pair<TrustList, List<String>> {
        val thief = World(scope).also { it.first("Pixel 9") }
        val signer = checkNotNull(thief.platforms.getValue("Pixel 9").signingKeys.load("test"))
        val began = checkNotNull(thief.service.list)
        val entry = began.next(began.devices.single().id, 1, Body.Device(checkNotNull(victim.member!!.state.value.self).record, true)).sign(signer)
        return began.add(entry) to thief.service.entries + entry.toBase64Url()
    }

    private fun shows(list: Pair<TrustList, List<String>>): (String, JsonObject) -> JsonObject = { path, answer ->
        if (path == "GET /v1/trust") answer.with("list", of("id" to list.first.id, "head" to list.first.head, "count" to list.first.size)).with("entries", list.second) else answer
    }

    @Test
    fun nothingIsApprovedOrSignedForAnotherList() = world {
        val (platform, phone) = first()
        approve(phone, "Tablet", "android")
        val held = phone.member!!.state.value.list
        val old = Pair(TrustList.verify(service.entries.take(1).map { it.fromBase64Url() }), emptyList<String>())
        // Another list with this phone in it, and an older state of its own.
        for (list in listOf(falseList(phone), old)) {
            val (_, laptop) = device("Laptop", "windows")
            laptop.signIn(EMAIL, PASSWORD)
            laptop.joiner().until(JoinStep.WAITING)
            phone.look(phone.member!!)
            val asked = platform.signingKeys.asked.size
            val opened = service.asked.count { it.endsWith("/open") }
            service.lie = shows(list)
            assertTrue("another list" in assertFailsWith<AccountProblem> { phone.openRequest() }.message.orEmpty())
            assertFailsWith<AccountProblem> { phone.member!!.newRecoveryCode() }
            assertFailsWith<AccountProblem> { phone.member!!.remove(setOf(held.devices.last().id)) }
            assertEquals(opened, service.asked.count { it.endsWith("/open") })
            assertEquals(asked, platform.signingKeys.asked.size)
            assertEquals(held, phone.member!!.state.value.list)
            service.lie = null
            phone.member!!.sync()
            laptop.stopEntering()
        }
    }

    @Test
    fun aListThatOnlyHasThisDeviceInItIsNotEnoughToAddItsComputer() = world {
        val (_, phone) = first()
        val pc = Beside("server-b", "Laptop", service)
        val (_, laptop, joiner) = ask(phone, "Laptop", "windows", pc)
        joiner.theyMatch()
        phone.approver!!.theyMatch(Decision())
        eventually("the laptop to be in") { laptop.member != null }
        val requests = service.asked.count { it == "POST /v1/approvals" }
        service.lie = shows(falseList(laptop))
        val adding = assertNotNull(laptop.addThisComputer())
        adding.run()
        assertEquals(JoinStep.OVER, adding.state.value.step)
        assertTrue(adding.state.value.alarm)
        assertEquals(requests, service.asked.count { it == "POST /v1/approvals" })
        assertNull(pc.attached)
    }

    @Test
    fun theOneThatLetItInHasToBeTheOneOfTheNumber() = world {
        val (_, phone) = first()
        val (_, tablet) = approve(phone, "Tablet", "android", Decision(mayApprove = true))
        val (_, laptop, joiner) = ask(phone, "Laptop")
        // The service gives the promise to another trusted device, which signs without any number.
        joiner.theyMatch()
        val offer = checkNotNull(Offer.parse(checkNotNull(service.approval?.offer).fromBase64Url()).device)
        val signer = checkNotNull(tablet.member).state.value.saved.keyId
        val keys = checkNotNull(platforms.getValue("Tablet").signingKeys.load("test"))
        val entry = checkNotNull(service.list).next(signer, 1, Body.Device(offer, false)).sign(keys)
        service.force(entry, offer.name)
        joiner.until(JoinStep.OVER)
        assertTrue(joiner.state.value.alarm)
        assertNull(laptop.member)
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
        // The sign-in that asked is over too.
        assertTrue(service.sessions.isEmpty())
        laptop.entering().askAgain()
        assertEquals(Stage.SignedOut, laptop.stage)
        assertNotNull(laptop.notice)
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
        assertEquals(3, platform.signingKeys.asked.size)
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
        phone.member!!.sync()
        // The service never tells the computer.
        office.hears = false
        laptop.openComputer(office.id)
        assertIs<ConnectionState.Connected>(laptop.settled())
        assertEquals(1, office.hellos.size)

        phone.member!!.remove(setOf(phone.member!!.state.value.list.devices.last().id))
        eventually("the computer to be told") { office.held.devices.size == 1 }
        assertNotNull(office.hellos.last().entries)
        assertEquals(listOf(service.entries.size), office.told)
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
        val key = checkNotNull(platform.signingKeys.load("test"))
        val id = keyId(key.publicKey)
        val host = HostRecord("srv", P256.publicKey(ByteArray(32) { 5 }).let { it.joinToString("") { byte -> "%02x".format(byte) } }, "comp", 1, "PC", "linux", null)
        var forged = checkNotNull(before.second)
        repeat(3) { at ->
            val body = if (at == 0) Body.Host(host) else Body.RemoveHost("comp", true).takeIf { at == 1 } ?: Body.Recovery(P256.publicKey(ByteArray(32) { 6 }).joinToString("") { "%02x".format(it) })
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
        for (lie in listOf<(JsonObject) -> JsonObject>({ it.with("list", null).with("entries", null) }, { it.with("account_id", "somebody") }, { it.with("entries", JsonArray(listOf(JsonPrimitive("!!")))) })) {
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
        val code = laptop.member!!.newRecoveryCode().words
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
    fun startingAgainWaitsForAWeek() = world {
        val (_, phone) = first()
        val office = computers.add(phone.member!!, "Office PC", ANSWERS)
        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        laptop.entering().restart("12345678")
        assertEquals(EnterStep.Restarting(service.now() + 7 * 86_400_000L), laptop.entering().step.value)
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
        // Also when the app was closed all the time.
        val again = account(platform)
        again.start()
        eventually("the new list") { again.member != null }
        val state = again.member!!.state.value
        assertEquals(listOf("Laptop"), state.list.devices.map { it.record.name })
        assertNotNull(state.recovery?.savedAt)
        assertIs<Stage.Home>(again.stage)
        // What is left of the old computer can be put away.
        again.member!!.refresh()
        assertEquals("rejoin", again.member!!.state.value.waiting.single().state)
        again.connect.discardComputer(state.saved.credential, office.id)
        again.member!!.refresh()
        assertTrue(again.member!!.state.value.waiting.isEmpty())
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
    private class Beside(val server: String, val name: String, val service: StandInConnect) : ServerBeside {
        /** How often an offer was taken back. Each time there is another key. */
        var withdrawn = 0
        val key get() = P256.publicKey(ByteArray(32) { (1 + withdrawn).toByte() }.also { bytes -> server.encodeToByteArray().copyInto(bytes, 1) })
        var computerId: String? = null
        var attached: List<String>? = null
        var detached: Boolean? = null
        var fails = false
        var agrees = true
        var link: String? = null
        override suspend fun linkCredential(service: String) = link
        override suspend fun serverId() = server
        override suspend fun offer(service: String, app: String?, anew: Boolean): HostOffer {
            val id = computerId
            if (id != null && app != null && agrees) this.service.vouched[id] = app
            return HostOffer(server, key, 1, name, "windows", id)
        }
        override suspend fun withdraw(service: String, anew: Boolean) {
            withdrawn++
        }
        var trusted: Pair<String, String>? = null
        override suspend fun trust(accountId: String, listId: String) {
            trusted = accountId to listId
        }
        override suspend fun ownPlace(accountId: String, listId: String) = computerId?.let { OwnPlace(it, server) }
        override suspend fun attach(service: String, accountId: String, email: String, computerId: String, credential: String, entries: List<String>) {
            if (fails) error("it does not answer")
            assertTrue(this.service.computers.any { it.id == computerId && it.credential == credential })
            attached = entries
            this.computerId = computerId
        }
        override suspend fun detach(stopAgents: Boolean) {
            detached = stopAgents
        }
    }

    @Test
    fun aDesktopAddsTheZeroheadBesideIt() = world {
        val beside = Beside("server-a", "Office PC", service)
        val (platform, desktop) = device("Office PC", "windows", beside = beside)
        desktop.signUp(EMAIL, PASSWORD)
        desktop.entering().confirmEmail("123456")
        // It does not answer just now, and hears of it later.
        beside.fails = true
        assertFailsWith<Exception> { desktop.addThisComputer() }
        assertEquals(1, service.list?.hosts?.size)
        assertEquals(1, platform.saved<SavedMembership>(MEMBERSHIP)?.attach?.size)
        beside.fails = false
        desktop.look(desktop.member!!)
        assertEquals(service.entries, beside.attached)
        assertEquals(emptyList(), platform.saved<SavedMembership>(MEMBERSHIP)?.attach)
        val host = service.list!!.hosts.single().record
        assertEquals(service.list!!.devices.single().id, host.app)
        // The app and its computer count as one.
        assertEquals(1, desktop.member!!.state.value.installations.size)

        // One without the right asks for it.
        val other = Beside("server-b", "Laptop", service)
        val (_, laptop, joiner) = ask(desktop, "Laptop", "linux", other)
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
        assertEquals(service.entries, other.attached)
        assertEquals(service.list!!.device(laptop.member!!.state.value.saved.keyId)!!.id, service.list!!.hosts.last().record.app)

        laptop.signOut(stopAgents = false)
        assertEquals(1, service.list!!.hosts.size)
        assertEquals(false, service.list!!.removedHosts.values.single())
        desktop.signOut(stopAgents = true)
        assertEquals(true, beside.detached)
        assertTrue(service.list!!.hosts.isEmpty())
    }

    /** Only the answer is lost, or the approval itself. Either way the page does not say that it failed. */
    @Test
    fun anApprovalWithoutAnAnswerIsStillAnApproval() {
        for (arrives in listOf(true, false)) world {
            val (platform, phone) = first()
            val (_, laptop, joiner) = ask(phone, "Laptop")
            val before = platform.signingKeys.asked.size
            val at = "POST /v1/approvals/${service.approval!!.id}/approve"
            if (arrives) service.lie = { path, answer ->
                if (path == at) {
                    service.lie = null
                    service.down = true
                    throw java.io.IOException("no network")
                }
                answer
            } else service.block = at
            joiner.theyMatch()
            phone.approver!!.theyMatch(Decision())
            eventually("the trouble to be said") { phone.approver!!.state.value?.words != null }
            service.block = null
            service.down = false
            phone.request(RequestStep.DONE)
            eventually("the laptop to be in") { laptop.member != null }
            assertEquals(before + 1, platform.signingKeys.asked.size)
            assertEquals(service.list, phone.member!!.state.value.list)
            assertNull(phone.member!!.state.value.saved.sent)
        }
    }

    /** A zerohead that was in the list before starts to count at one again, and the list knows better (PROTOCOL.md §17.5). */
    @Test
    fun aComputerThatComesBackIsApprovedOnce() = world {
        val (_, phone) = first()
        repeat(2) { round ->
            // The computer signs in without an app, as `zerohead sign-in` does it.
            val asks = AccountService(ConnectHttp(MemoryPlatform(SERVICE, service = service.engine)))
            val token = service.session()
            val key = Crypto.ephemeralKey().publicKey
            val made = asks.registerComputer(token, "server-a", key, "Laptop")
            val offer = Offer(null, HostRecord("server-a", key.toHex(), made.id, 1, "Laptop", "linux", null)).encode()
            val random = freshRandom()
            val asked = asks.askApproval(token, commitment(offer, random), "host", "Laptop", "linux")
            phone.look(phone.member!!)
            phone.openRequest()
            asks.reveal(asked.ticket, offer, random, null)
            phone.request(RequestStep.COMPARE)
            asks.confirm(asked.ticket)
            phone.approver!!.theyMatch(Decision())
            eventually("the end") { phone.approver!!.state.value!!.step.let { it == RequestStep.DONE || it == RequestStep.OVER } }
            assertEquals(RequestStep.DONE, phone.approver!!.state.value?.step, phone.approver!!.state.value?.words)
            assertEquals(round + 1L, service.list!!.hosts.single().record.epoch)
            assertEquals(2 + 2 * round, service.list!!.size)
            phone.approver!!.close()
            if (round == 0) phone.member!!.remove(emptySet(), setOf(made.id))
        }
    }

    /** A data folder says which place is its own. A copy of another computer's says so too, and must not take that place. */
    @Test
    fun aCopiedFolderTakesNoPlaceOfAnotherComputer() = world {
        val pc = Beside("server-a", "Office PC", service)
        val (_, office) = device("Office PC", "windows", beside = pc)
        office.signUp(EMAIL, PASSWORD)
        office.entering().confirmEmail("123456")
        office.addThisComputer()
        val (_, laptop) = approve(office, "Laptop", decision = Decision(mayApprove = true))
        laptop.member!!.sync()
        val own = service.list!!.hosts.single().record
        assertNull(office.member!!.placeBefore(pc))
        val restored = Beside("server-from-file", "Office PC", service).apply { computerId = own.computerId }
        assertEquals(own, office.member!!.placeBefore(restored))
        assertNull(laptop.member!!.placeBefore(restored))

        // The commands put this one in, so it is beside no app.
        val made = service.register("Laptop", restored.key.toBase64Url(), "server-b")
        laptop.member!!.change("Add") { list -> if (list.host(made.id) == null) listOf(Body.Host(HostRecord("server-b", restored.key.toHex(), made.id, 1, "Laptop", "windows", null))) else emptyList() }
        restored.computerId = made.id
        assertEquals("server-b", laptop.member!!.placeBefore(restored)?.serverId)
    }

    /** PC A and PC B, each with its app and its agents, and one phone are three. */
    @Test
    fun threeDevicesThatOpenEachOther() = world {
        val pcA = Beside("server-a", "PC A", service)
        val pcB = Beside("server-b", "PC B", service)
        val (platformA, appA) = device("PC A", "windows", beside = pcA)
        appA.signUp(EMAIL, PASSWORD)
        appA.entering().confirmEmail("123456")
        appA.addThisComputer()

        // On PC B zerohead was signed in first, by command, and its app comes later.
        val added = service.register("PC B", pcB.key.toBase64Url(), "server-b").also { it.waiting = true }
        val record = HostRecord("server-b", pcB.key.toHex(), added.id, 1, "PC B", "windows", null)
        appA.member!!.change("Add PC B") { list -> if (list.host(added.id) == null) listOf(Body.Host(record)) else emptyList() }
        pcB.computerId = added.id
        assertEquals(2, appA.member!!.state.value.installations.size)
        val questions = platformA.signingKeys.asked.size
        val (_, appB, joiner) = ask(appA, "PC B app", "windows", pcB)
        val request = appA.approver!!.state.value!!
        assertEquals("PC B", request.joins)
        assertNull(request.moves)
        assertFalse(request.oneMore)
        assertEquals(2, service.computers.size)
        joiner.theyMatch()
        appA.approver!!.theyMatch(Decision())
        eventually("PC B to be in") { appB.member != null }
        appA.request(RequestStep.DONE)
        appA.approver!!.close()
        // The device and its computer with one question to the person.
        assertEquals(questions + 1, platformA.signingKeys.asked.size)
        assertEquals(record.copy(app = appB.member!!.state.value.saved.keyId), service.list!!.host(added.id)?.record)
        assertNull(pcB.attached)

        val (_, phone) = approve(appA, "Pixel 9", "android")
        for (app in listOf(appA, appB, phone)) {
            app.member!!.refresh()
            val state = app.member!!.state.value
            assertEquals(3, state.installations.size)
            assertEquals(3, state.me?.usage?.devices)
            assertEquals(listOf(true, true, false), state.installations.map { it.runsAgents })
        }
        for (pc in listOf(pcA, pcB)) computers.hosts += StandInHost(service, checkNotNull(pc.computerId), pc.key, checkNotNull(service.list), ANSWERS)
        for (app in listOf(appA, appB, phone)) for (pc in listOf(pcA, pcB, pcA)) {
            app.openComputer(checkNotNull(pc.computerId))
            assertIs<ConnectionState.Connected>(app.settled())
            assertEquals(pc.name, assertIs<Stage.Open>(app.stage).computer.name)
        }

        // A second phone is the fourth, so one has to go.
        val (_, second, waits) = ask(appA, "Pixel 10", "android")
        assertEquals(3, waits.state.value.full)
        assertTrue(appA.approver!!.state.value!!.oneMore)
        assertTrue(appA.member!!.state.value.me!!.full)
        waits.theyMatch()
        appA.approver!!.theyMatch(Decision(replaces = phone.member!!.state.value.saved.keyId))
        eventually("the second phone to be in") { second.member != null }
        assertEquals(listOf("PC A", "PC B app", "Pixel 10"), service.list!!.devices.map { it.record.name })
        assertEquals(2, service.list!!.hosts.size)
    }

    @Test
    fun aComputerThatDoesNotVouchForTheAppIsNotJoined() = world {
        val (platform, phone) = first()
        val pc = Beside("server-b", "PC B", service)
        val added = service.register("PC B", pc.key.toBase64Url(), "server-b").also { it.waiting = true }
        phone.member!!.change("Add") { list -> if (list.host(added.id) == null) listOf(Body.Host(HostRecord("server-b", pc.key.toHex(), added.id, 1, "PC B", "windows", null))) else emptyList() }
        pc.computerId = added.id
        pc.agrees = false
        val (_, app, joiner) = ask(phone, "PC B app", "windows", pc)
        val before = platform.signingKeys.asked.size
        joiner.theyMatch()
        phone.approver!!.theyMatch(Decision())
        eventually("the refusal") { phone.approver!!.state.value?.words != null }
        assertEquals("The zerohead on that computer did not confirm this app. Try again on that computer.", phone.approver!!.state.value?.words)
        assertEquals(before, platform.signingKeys.asked.size)
        assertNull(app.member)
    }

    @Test
    fun aFullListSaysSo() = world {
        val (platform, phone) = first()
        val before = platform.signingKeys.asked.size
        service.refuseWith = "list_full"
        assertTrue("list of devices is full" in runCatching { phone.member!!.newRecoveryCode() }.exceptionOrNull()?.accountTrouble().orEmpty())
        assertEquals(before, platform.signingKeys.asked.size)
    }

    /** Whatever the service says without an order, the keys and the list stay until this device gets new ones. */
    @Test
    fun aPlainRefusalWipesNothing() = world {
        val (platform, phone) = first()
        val key = checkNotNull(platform.signingKeys.load("test")).publicKey
        val saved = platform.secrets.get(MEMBERSHIP)
        service.unknown = true
        assertFailsWith<Exception> { phone.look(phone.member!!) }
        assertEquals(Standing.SIGNED_OUT, phone.member!!.state.value.standing)
        assertFalse(phone.member!!.state.value.saidRemoved)
        phone.signInAgain()
        assertEquals(Stage.SignedOut, phone.stage)
        assertTrue(phone.hasOld())
        assertEquals(saved, platform.secrets.get(MEMBERSHIP))
        assertContentEquals(key, checkNotNull(platform.signingKeys.load("test")).publicKey)
        // It was the service's mistake: everything goes on.
        service.unknown = false
        phone.start()
        phone.look(phone.member!!)
        assertEquals(Standing.IN, phone.member!!.state.value.standing)
        assertEquals(service.list, phone.member!!.state.value.list)

        // Said to be removed, and no device of the account ordered it: that is only the service's word too.
        service.devices.single().gone = true
        assertFailsWith<Exception> { phone.look(phone.member!!) }
        assertTrue(phone.member!!.state.value.saidRemoved)
        phone.signInAgain()
        assertEquals(saved, platform.secrets.get(MEMBERSHIP))
        assertContentEquals(key, checkNotNull(platform.signingKeys.load("test")).publicKey)
    }

    @Test
    fun theFirstListOfAnOlderAccountIsMadeOnItsComputer() = world {
        service.email = EMAIL
        service.password = PASSWORD
        service.confirmed = true
        val pc = Beside("server-a", "Office PC", service)
        val linked = service.register("Office PC", pc.key.toBase64Url())
        service.register("Nobody knows it", "key")
        pc.link = linked.credential
        val (_, desktop) = device("Office PC", "windows", beside = pc)
        desktop.signIn(EMAIL, PASSWORD)
        assertEquals(listOf("Office PC", "Nobody knows it"), assertIs<EnterStep.KnownComputers>(desktop.entering().step.value).computers.map { it.name })
        assertNull(service.list)
        desktop.entering().removeComputer(service.computers.last().id)
        assertEquals(1, assertIs<EnterStep.KnownComputers>(desktop.entering().step.value).computers.size)
        desktop.entering().knowComputers()
        assertNotNull(desktop.member)
        desktop.addThisComputer()
        assertEquals(linked.id, service.list!!.hosts.single().record.computerId)
        assertEquals(1, service.computers.size)
        assertEquals(service.entries, pc.attached)
    }

    @Test
    fun aLostComputerIsReplacedInOneStep() = world {
        val (platform, phone) = first()
        val old = Beside("server-a", "Old PC", service)
        val (_, desktop, joiner) = ask(phone, "Old PC", "windows", old)
        joiner.theyMatch()
        phone.approver!!.theyMatch(Decision(mayApprove = true))
        eventually("the old PC to be in") { desktop.member != null }
        phone.approver!!.close()
        desktop.member!!.sync()
        desktop.addThisComputer()
        approve(phone, "Tablet", "android")
        phone.member!!.sync()
        val goes = desktop.member!!.state.value.saved.keyId
        val (_, new, again) = ask(phone, "New PC")
        val before = platform.signingKeys.asked.size
        again.theyMatch()
        // Its computer stays and counts, so there is no room.
        phone.approver!!.theyMatch(Decision(replaces = goes, withComputers = false))
        eventually("no room") { phone.approver!!.state.value?.words != null }
        assertEquals(before, platform.signingKeys.asked.size)
        phone.approver!!.theyMatch(Decision(replaces = goes))
        eventually("the new PC to be in") { new.member != null }
        assertEquals(before + 1, platform.signingKeys.asked.size)
        assertEquals(listOf("Pixel 9", "Tablet", "New PC"), service.list!!.devices.map { it.record.name })
        assertTrue(service.list!!.hosts.isEmpty())
    }

    @Test
    fun aNewPasswordStopsWhatWaits() = world {
        val (_, phone) = first()
        val (_, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        laptop.entering().restart("12345678")
        phone.look(phone.member!!)
        assertNotNull(phone.member!!.state.value.restart)
        val request = phone.connect.sendPasswordCode(EMAIL, phone.member!!.state.value.saved.credential)
        assertFailsWith<Exception> { phone.connect.resetPassword(EMAIL, "12345678", "another password", "none") }
        assertFalse(phone.connect.resetPassword(EMAIL, "12345678", "another password", request))
        phone.look(phone.member!!)
        assertNull(phone.member!!.state.value.restart)
        assertEquals(Standing.IN, phone.member!!.state.value.standing)
    }

    @Test
    fun anAppInThePlaceOfTheOneOnTheSameComputer() = world {
        val (_, phone) = first()
        val pc = Beside("server-b", "PC B", service)
        val (_, old, joiner) = ask(phone, "Old app", "windows", pc)
        joiner.theyMatch()
        phone.approver!!.theyMatch(Decision(mayApprove = true))
        eventually("the old app to be in") { old.member != null }
        phone.approver!!.close()
        old.member!!.sync()
        old.addThisComputer()
        phone.member!!.sync()
        // The app was installed again and has lost its keys.
        val (_, new, again) = ask(phone, "New app", "windows", pc)
        val request = phone.approver!!.state.value!!
        assertEquals("Old app", request.instead)
        assertEquals("PC B", request.joins)
        assertFalse(request.oneMore)
        again.theyMatch()
        phone.approver!!.theyMatch(Decision())
        eventually("the new app to be in") { new.member != null }
        assertEquals(listOf("Pixel 9", "New app"), service.list!!.devices.map { it.record.name })
        assertEquals(new.member!!.state.value.saved.keyId, service.list!!.hosts.single().record.app)
    }

    /** What was signed goes out again with the same bytes, and nothing else is signed before its end is known. */
    @Test
    fun aSignedEntryWithoutAnAnswerIsSentAgain() = world {
        val (platform, phone) = first()
        val (_, laptop) = approve(phone, "Laptop")
        val device = laptop.member!!.state.value.saved.keyId
        val before = platform.signingKeys.asked.size
        service.block = "POST /v1/trust/entries"
        assertFailsWith<Exception> { phone.member!!.mayApprove(device, true) }
        val sent = assertNotNull(platform.saved<SavedMembership>(MEMBERSHIP)?.sent)
        assertEquals(before + 1, platform.signingKeys.asked.size)
        // Something else is not signed for the same place.
        assertFailsWith<Exception> { phone.member!!.newRecoveryCode() }
        assertEquals(before + 1, platform.signingKeys.asked.size)
        assertEquals(sent, phone.member!!.state.value.saved.sent)

        // The app is started again, and the service answers again.
        service.block = null
        val again = account(platform).also { it.start() }
        again.look(again.member!!)
        assertEquals(sent.entries, service.entries.takeLast(1))
        assertNull(again.member!!.state.value.saved.sent)
        assertTrue(service.list!!.device(device)!!.mayApprove)
        assertEquals(before + 1, platform.signingKeys.asked.size)

        // Somebody else was faster while it was on its way: its place is taken, so it is over.
        service.block = "POST /v1/trust/entries"
        assertFailsWith<Exception> { again.member!!.newRecoveryCode() }
        service.block = null
        laptop.member!!.sync()
        laptop.member!!.newRecoveryCode()
        again.member!!.sync()
        assertNull(again.member!!.state.value.saved.sent)
        assertNull(again.member!!.state.value.recovery)
        assertEquals(service.list, again.member!!.state.value.list)
    }

    @Test
    fun aRecoveryCodeNobodySawIsAskedForAgain() = world {
        val (_, phone) = first()
        phone.member!!.recoverySaved()
        service.block = "POST /v1/trust/entries"
        assertFailsWith<Exception> { phone.member!!.newRecoveryCode() }
        // The old one still counts, until the new one is in the list.
        assertNotNull(phone.member!!.state.value.recovery?.savedAt)
        service.block = null
        phone.look(phone.member!!)
        assertTrue(phone.member!!.state.value.remindOfRecovery(service.now()))
    }

    @Test
    fun whatNobodyWouldTakeIsNotSigned() = world {
        val (platform, phone) = first()
        val before = platform.signingKeys.asked.size
        assertFailsWith<Exception> { phone.member!!.mayApprove(phone.member!!.state.value.saved.keyId, false) }
        assertFailsWith<Exception> { phone.member!!.change("Add") { listOf(Body.Host(HostRecord("s", "04".padEnd(130, '1'), "c", 1, "PC", "linux", null))) } }
        assertEquals(before, platform.signingKeys.asked.size)
        assertNull(phone.member!!.state.value.saved.sent)
    }

    @Test
    fun anOpenComputerIsToldEachNewEntry() = world {
        val (_, phone) = first()
        val office = computers.add(phone.member!!, "Office PC", ANSWERS + ("connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90")) + ("trust.follow" to """{"head":"x","count":3}"""))
        office.hears = false
        phone.openComputer(office.id)
        phone.settled()
        phone.member!!.newRecoveryCode()
        eventually("the computer to be told") { office.held == service.list }
        assertEquals(listOf(1), office.told)
        // Nothing was removed, so nobody else had to be reached.
        assertEquals(1, office.hellos.size)
    }

    /** The computer passes on that the service said something. Nobody waits for the look of every minute. */
    @Test
    fun aRequestIsSeenAsSoonAsTheComputerSaysSo() = world {
        val (_, phone) = first()
        val office = computers.add(phone.member!!, "Office PC", ANSWERS + ("connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90")))
        phone.openComputer(office.id)
        phone.settled()
        val (_, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        laptop.joiner().until(JoinStep.WAITING)
        assertNull(phone.approver!!.state.value)
        office.opened.last().event("account.changed")
        phone.request(RequestStep.ASKED)
    }

    /** A list that the service begins with devices of its own and [key], the person's public recovery key. */
    private suspend fun World.ownList(key: Hex, devices: Int, later: Boolean = false, with: DeviceRecord? = null): Pair<TrustList, List<String>> {
        suspend fun record(name: String) = Crypto.signingKey(CryptographyRandom.nextBytes(32).also { it[0] = 1 }).let { it to DeviceRecord(it.publicKey.toHex(), Crypto.ephemeralKey().publicKey.toHex(), name, "android") }
        val (signer, first) = record("Stranger 1")
        val other = Crypto.signingKey(ByteArray(32) { 9 }).publicKey.toHex()
        val entries = mutableListOf(TrustList.first(1, Body.Start(service.accountId, SERVICE, first, if (later) other else key)).sign(signer))
        var list = TrustList.start(entries.single())
        suspend fun add(body: Body) {
            val entry = list.next(keyId(signer.publicKey), 1, body).sign(signer)
            list = list.add(entry)
            entries += entry
        }
        for (n in 2..devices) add(Body.Device(record("Stranger $n").second, n <= 3))
        with?.let { add(Body.Device(it, false)) }
        if (later) add(Body.Recovery(key))
        assertEquals(key, list.recoveryKey)
        return list to entries.map { it.toBase64Url() }
    }

    /** The service can read the public recovery key. A list that it begins with it is sound, and the code does not fit. */
    @Test
    fun theCodeDoesNotFitAListTheServiceBegan() = world {
        val (_, phone) = first()
        val codes = mutableListOf(phone.newCode!!)
        val keys = mutableListOf(service.list!!.recoveryKey)
        val self = checkNotNull(phone.member!!.state.value.self).record
        // The person started again since, so there are two genuine codes with their keys.
        val (_, tablet) = device("Tablet")
        tablet.signIn(EMAIL, PASSWORD)
        tablet.entering().restart("12345678")
        codes += assertNotNull(tablet.entering().takeCode())
        service.restartNow()
        keys += service.list!!.recoveryKey
        assertNotEquals(keys[0], keys[1])

        val (platform, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        laptop.joiner().until(JoinStep.WAITING)
        assertEquals(service.list, laptop.entering().checkCode(codes[1]))
        for (key in keys) for (list in listOf(ownList(key, 1), ownList(key, 4), ownList(key, 2, later = true), ownList(key, 2, with = self))) {
            service.lie = shows(list)
            for (code in codes) for (step in listOf<suspend () -> Unit>({ laptop.entering().checkCode(code) }, { laptop.entering().recover(code, setOf(list.first.devices.first().id), stopAgents = true) })) {
                val refused = assertFailsWith<AccountProblem> { step() }.accountTrouble()
                assertEquals("That is not the recovery code of this account, or a newer one was made since.", refused)
            }
        }
        assertEquals(emptyList(), platform.signingKeys.asked)
        assertEquals(0, service.asked.count { it == "POST /v1/trust/recover" || it == "POST /v1/trust/check" })
        assertNull(platform.saved<SavedEntering>(ENTERING)?.begun)
        assertNull(laptop.member)
        // The person's own list is still there for the code.
        service.lie = null
        laptop.entering().recover(codes[1], emptySet(), stopAgents = true)
        assertNotNull(laptop.member)
    }

    @Test
    fun theCodeStillFitsAfterTheFirstDeviceLeft() = world {
        val (_, phone) = first()
        val code = phone.newCode!!
        val began = phone.member!!.state.value.saved.keyId
        val (_, tablet) = approve(phone, "Tablet", "android", Decision(mayApprove = true))
        tablet.member!!.sync()
        tablet.member!!.remove(setOf(began))
        assertNull(service.list!!.device(began))
        val (_, laptop) = device("Laptop", "windows")
        laptop.signIn(EMAIL, PASSWORD)
        laptop.joiner().until(JoinStep.WAITING)
        laptop.entering().recover(code, emptySet(), stopAgents = true)
        assertNotNull(laptop.member)
        // The one that was made instead belongs to the same first device, and so does each later one.
        assertEquals(began, service.list!!.firstDevice)
        val shown = laptop.newCode!!
        for (next in listOf(shown, laptop.member!!.newRecoveryCode().words)) {
            val key = app.zerohead.mobile.trust.recoveryKey(next, service.accountId, began)
            assertNotNull(key)
            if (next != shown) assertEquals(service.list!!.recoveryKey, key.publicKey.toHex())
        }
    }

    @Test
    fun theCodeTakesTheComputersOfLostDevicesWithIt() = world {
        val old = Beside("server-a", "Old PC", service)
        val (_, desktop) = device("Old PC", "windows", beside = old)
        desktop.signUp(EMAIL, PASSWORD)
        desktop.entering().confirmEmail("123456")
        desktop.addThisComputer()
        val code = desktop.newCode!!
        val (platform, phone) = device("Pixel 9")
        phone.signIn(EMAIL, PASSWORD)
        phone.joiner().until(JoinStep.WAITING)
        val lost = phone.entering().checkCode(code).devices.single().id
        phone.entering().recover(code, setOf(lost), stopAgents = true)
        assertNotNull(phone.member)
        assertEquals(listOf("Pixel 9"), service.list!!.devices.map { it.record.name })
        assertTrue(service.list!!.hosts.isEmpty())
        assertEquals(1, service.asked.count { it == "POST /v1/trust/recover" })
        // The one before is the desktop's own, when it added its computer.
        assertEquals(1, service.asked.count { it == "POST /v1/trust/entries" })
        assertEquals(1, platform.signingKeys.asked.size)
    }

    /** A desktop says what the key is for before it is made, and a no leaves nothing behind. */
    @Test
    fun aDesktopSaysWhatTheKeyIsFor() = world {
        val (platform, desktop) = device("Office PC", "windows")
        platform.signingKeys.with = Confirmation.WINDOWS_HELLO
        desktop.signUp(EMAIL, PASSWORD)
        desktop.entering().confirmEmail("123456")
        assertEquals(EnterStep.Protect(Confirmation.WINDOWS_HELLO, null), desktop.entering().step.value)
        assertEquals(0, platform.signingKeys.made)
        platform.signingKeys.refuseMaking = SigningRefused.saidNo()
        desktop.entering().protect()
        assertEquals(EnterStep.Protect(Confirmation.WINDOWS_HELLO, SigningRefused.saidNo().message), desktop.entering().step.value)
        assertNull(service.list)
        assertNull(platform.saved<SavedEntering>(ENTERING)?.begun)
        // Made, and then no to the first signature.
        platform.signingKeys.refuseMaking = null
        platform.signingKeys.refuse = SigningRefused.saidNo()
        desktop.entering().protect()
        assertIs<EnterStep.Protect>(desktop.entering().step.value)
        assertNull(service.list)
        assertNull(platform.saved<SavedEntering>(ENTERING)?.begun)
        platform.signingKeys.refuse = null
        desktop.entering().protect()
        assertNotNull(desktop.member)
        // The key that nothing was signed with was thrown away.
        assertEquals(2, platform.signingKeys.made)
    }

    @Test
    fun aPhoneWithoutAScreenLockIsToldSo() = world {
        val (platform, phone) = device("Pixel 9")
        platform.signingKeys.refuseMaking = SigningRefused.noLock()
        phone.signUp(EMAIL, PASSWORD)
        phone.entering().confirmEmail("123456")
        assertEquals(EnterStep.Protect(Confirmation.SCREEN_LOCK, SigningRefused.noLock().message), phone.entering().step.value)
        platform.signingKeys.refuseMaking = null
        phone.entering().protect()
        assertNotNull(phone.member)
    }

    @Test
    fun anApprovalPasswordIsAskedForOnTheScreen() = world {
        val password = ApprovalPassword()
        suspend fun ask(answer: (ApprovalPassword.Question) -> Unit): Result<String> {
            val asking = scope.async { runCatching { password.ask("Approve Laptop") } }
            answer(password.question.first { it != null }!!)
            return asking.await().also { assertNull(password.question.value) }
        }
        var first: ApprovalPassword.Question? = null
        assertEquals("secret", ask { it.answer("secret"); first = it }.getOrNull())
        // A late answer to the one before reaches nobody.
        val asking = scope.async { runCatching { password.ask("Approve Phone", trouble = "That was not right.") } }
        val second = password.question.first { it != null }!!
        first!!.answer("wrong")
        delay(20)
        assertTrue(asking.isActive)
        second.answer(null)
        assertEquals(SigningRefused.Reason.SAID_NO, (asking.await().exceptionOrNull() as SigningRefused).reason)
        assertEquals(SigningRefused.Reason.GONE, (ask { it.forgotten() }.exceptionOrNull() as SigningRefused).reason)
    }

    @Test
    fun aTrustedDeviceDiscardsWaitingComputers() = world {
        val (_, phone) = first()
        val (_, laptop) = approve(phone, "Laptop")
        service.register("Unknown", "key", "server-x").waiting = true
        phone.member!!.refresh()
        assertEquals(listOf("Unknown"), phone.member!!.state.value.waiting.map { it.name })
        assertTrue(phone.member!!.state.value.computers.isEmpty())
        laptop.member!!.refresh()
        assertTrue(laptop.member!!.state.value.waiting.isEmpty())
        phone.connect.discardComputer(phone.member!!.state.value.saved.credential, phone.member!!.state.value.waiting.single().id)
        phone.member!!.refresh()
        assertTrue(phone.member!!.state.value.waiting.isEmpty())
    }

    @Test
    fun anAccountFromBeforeWorksAsBefore() = world {
        service.email = EMAIL
        service.password = PASSWORD
        val studio = service.register("Studio Mac", "key")
        val attic = service.register("Attic", "key")
        val (platform, phone) = device("Pixel 9")
        val session = service.session()
        val mine = ConnectComputer(studio.id, "Studio Mac")
        platform.secrets.set(Account.SIGN_IN, WireJson.encodeToString(SignIn(session, EMAIL, ConnectDevice("old-1", "Pixel 9", "key"), mine)))
        platform.secrets.set("pin:${studio.id}", "key")
        phone.start()
        assertEquals(studio.id, assertIs<Stage.Open>(phone.stage).computer.id)
        // It asks to be let in, and there is no list yet.
        phone.joinTheList()
        eventually("the way back") { phone.stage is Stage.Open }
        assertNotNull(phone.notice)
        assertTrue(session in service.sessions)
        assertNull(platform.secrets.get(ENTERING))

        // One that it never opened is only a name from the service.
        phone.leaveComputer()
        phone.open(assertIs<Stage.Computers>(phone.stage).signIn, ConnectComputer(attic.id, "Attic"))
        assertEquals(EnterStep.NeedsComputer, phone.entering().step.value)
        phone.stopEntering()
        assertIs<Stage.Computers>(phone.stage)
    }

    /** A removal ends every session without a credential of its own. Such a phone signs in again and has what it had. */
    @Test
    fun anOlderSignInThatEndedGoesOnAfterTheNextOne() = world {
        service.email = EMAIL
        service.password = PASSWORD
        val studio = service.register("Studio Mac", "key")
        val (platform, phone) = device("Pixel 9")
        val old = SignIn(service.session(), EMAIL, ConnectDevice("old-1", "Pixel 9", "key"), ConnectComputer(studio.id, "Studio Mac"))
        platform.secrets.set(Account.SIGN_IN, WireJson.encodeToString(old))
        platform.secrets.set("pin:${studio.id}", "key")
        phone.start()
        service.sessions.clear()
        phone.signInAgain()
        assertEquals(Stage.SignedOut, phone.stage)
        assertEquals(EMAIL, phone.knownEmail())
        assertTrue(phone.hasOld())
        assertEquals("key", platform.secrets.get("pin:${studio.id}"))
        phone.signIn(EMAIL, PASSWORD)
        val now = assertIs<Stage.Open>(phone.stage).signIn
        assertTrue(now.token in service.sessions)
        assertEquals(old.copy(token = now.token), now)
    }

    @Test
    fun aPhoneThatIsNewToAnOlderAccountOpensNothing() = world {
        service.email = EMAIL
        service.password = PASSWORD
        service.register("Studio Mac", "key")
        val (platform, phone) = device("Pixel 9")
        phone.signIn(EMAIL, PASSWORD)
        assertEquals(EnterStep.NeedsComputer, phone.entering().step.value)
        assertNull(platform.secrets.get(Account.SIGN_IN))
        assertTrue(service.asked.none { "access-pass" in it })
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
        eventually("the session to be over") { session !in service.sessions }
    }

    /** It has nothing but its session, and the service ends that when another device is removed (PROTOCOL.md §18.1). */
    @Test
    fun aPhoneFromBeforeThatWasSignedOutKeepsEverythingAndGetsIn() = world {
        val (_, first) = first("Office PC")
        val (platform, phone) = device("Pixel 9")
        val session = service.session()
        val old = SignIn(session, EMAIL, ConnectDevice("old-1", "Pixel 9", "key"), ConnectComputer("computer-9", "Studio Mac"))
        service.devices += StandInConnect.Device("old-1", "key", "Pixel 9", "none", before = true)
        platform.secrets.set(Account.SIGN_IN, WireJson.encodeToString(old))
        platform.secrets.set("pin:computer-9", "key")
        val key = platform.deviceKeys.loadOrCreate().publicKey
        phone.start()
        assertIs<Stage.Open>(phone.stage)
        val _ = approve(first, "Laptop")
        first.member!!.remove(setOf(first.member!!.state.value.list.devices.last().id))
        assertFalse(session in service.sessions)

        phone.signInAgain()
        assertEquals(Stage.SignedOut, phone.stage)
        assertTrue(phone.hasOld())
        assertEquals(WireJson.encodeToString(old), platform.secrets.get(Account.SIGN_IN))
        assertEquals("key", platform.secrets.get("pin:computer-9"))
        assertContentEquals(key, platform.deviceKeys.loadOrCreate().publicKey)

        // Signed in and not approved: what it had works again, with the new session.
        phone.signIn(EMAIL, PASSWORD)
        phone.joiner().until(JoinStep.WAITING)
        phone.stopEntering()
        val back = assertIs<Stage.Open>(phone.stage).signIn
        assertTrue(back.token in service.sessions)
        assertEquals(old.copy(token = back.token), back)
        assertContentEquals(key, platform.deviceKeys.loadOrCreate().publicKey)

        // In the list, it is no device from before any more.
        phone.signInAgain()
        phone.signIn(EMAIL, PASSWORD)
        val joiner = phone.joiner()
        joiner.until(JoinStep.WAITING)
        first.look(first.member!!)
        first.openRequest()
        joiner.until(JoinStep.COMPARE)
        first.request(RequestStep.COMPARE)
        joiner.theyMatch()
        first.approver!!.theyMatch(Decision())
        eventually("the phone to be in") { phone.member != null && phone.stage is Stage.Home }
        assertNull(platform.secrets.get(Account.SIGN_IN))
        assertNull(platform.secrets.get("pin:computer-9"))
        assertTrue(service.devices.none { it.before })
        eventually("every session to be over") { service.sessions.isEmpty() }
    }

    /** Its session can end without a list too, and then the way back is to sign in. */
    @Test
    fun aPhoneFromBeforeSignsInAgainWithoutAList() = world {
        service.email = EMAIL
        service.password = PASSWORD
        val studio = service.register("Studio Mac", "key")
        val (platform, phone) = device("Pixel 9")
        val old = SignIn("over", EMAIL, ConnectDevice("old-1", "Pixel 9", "key"), ConnectComputer(studio.id, "Studio Mac"))
        platform.secrets.set(Account.SIGN_IN, WireJson.encodeToString(old))
        platform.secrets.set("pin:${studio.id}", "key")
        phone.start()
        phone.signInAgain()
        phone.signIn(EMAIL, PASSWORD)
        val back = assertIs<Stage.Open>(phone.stage).signIn
        assertEquals(old.copy(token = back.token), back)
        assertTrue(back.token in service.sessions)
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
        assertEquals("A new device wants to sign in", notice.title)
        assertFalse("Laptop" in notice.title + notice.body)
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
    fun noCredentialIsPrinted() = world {
        val (platform, phone) = first()
        phone.member!!.attachLater(SavedAttach("computer-1", "secret-computer"))
        service.block = "POST /v1/trust/entries"
        assertFailsWith<Exception> { phone.member!!.newRecoveryCode() }
        val member = checkNotNull(platform.saved<SavedMembership>(MEMBERSHIP))
        val session = AccountSession("secret-session", EMAIL)
        val begun = Begun(Begun.Kind.START, listOf("entry"), "secret-device", "key", "recovery", proof = "secret-proof")
        val join = SavedJoin("secret-ticket", "offer", "123456", 1, "secret-device", SavedAttach("computer-1", "secret-computer"), "user-1", SavedAnswer("random", "list", "head", "approver", "Pixel 9", 1))
        val all = listOf(
            member, member.sent, member.attach, session, begun, join, SavedEntering(session, begun, join), phone.member!!.state.value,
            AskedApproval("approval-1", 1, "secret-ticket"), RegisteredComputer("computer-1", "secret-computer"), SignIn("secret-session", EMAIL),
        ).map { it.toString() }
        for (text in all) for (secret in listOf("secret", "zhd_", "123456")) assertFalse(secret in text, text)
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
