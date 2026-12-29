package app.zerohead.mobile.account

import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.connect.ConnectService
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.CompanyApi
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.Problem
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.screens.data.AccountData
import app.zerohead.mobile.rpc.start
import app.zerohead.mobile.trust.Hex
import app.zerohead.mobile.trust.keyId
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.junit.FixMethodOrder
import org.junit.runners.MethodSorters

/**
 * Accounts with every part being the real one: this app's own code, `zerohead serve` with its commands,
 * and the Connect service. One test for each step of a life with it. Skipped unless
 * `pnpm --dir connect interop:accounts` started them.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class AccountsEndToEndTest {
    private val stage = System.getenv("ZEROHEAD_LIVE_STAGE")?.let(::Backstage)

    /** The app on one device, with what it keeps. It runs in [life], which ends when the app is closed. */
    private class Device(val name: String, val platform: MemoryPlatform, private val scope: CoroutineScope) {
        var life = begin()
            private set
        var account = app()
            private set

        private fun begin() = CoroutineScope(scope.coroutineContext + Job(scope.coroutineContext[Job]))

        /** How far its own clock is off. */
        var clock = Duration.ZERO

        // More often than the app itself asks, and under the service's limit of 240 a minute.
        private fun app() = Account(platform, life, pace = 400.milliseconds, now = { System.currentTimeMillis() + clock.inWholeMilliseconds })

        /** The app is closed and started again, with what it keeps. */
        suspend fun restart() {
            life.coroutineContext[Job]!!.cancelAndJoin()
            life = begin()
            account = app()
            account.start()
        }

        val member: Member get() = assertNotNull(account.member, "$name is not in the list: ${account.stage}")
        val state: MemberState get() = member.state.value
        val id: Hex get() = state.saved.keyId
        val approver: Approver get() = assertNotNull(account.approver)

        /** Where it stands, for the log of a step that failed. */
        override fun toString(): String {
            val at = when (val stage = account.stage) {
                is Stage.Entering -> stage.entering.step.value.let { (it as? EnterStep.Approve)?.joiner?.state?.value ?: it }
                is Stage.Open -> "Open, ${stage.api.rpc.state.value}"
                else -> stage::class.simpleName
            }
            val inList = account.member?.state?.value?.run { "$standing, ${list.size} entries" + if (saved.sent != null) ", one on its way" else "" }
            return listOfNotNull("$name: $at", inList, account.approver?.state?.value, account.notice).joinToString("; ")
        }
    }

    private inner class World(val scope: CoroutineScope, private val backstage: Backstage, val service: String) {
        var email = "jo-${UUID.randomUUID()}@interop.test"
        var password: String = UUID.randomUUID().toString()
        private val servers = mutableListOf<LiveServer>()
        val devices = mutableListOf<Device>()

        suspend fun ask(what: String, vararg fields: Pair<String, Any?>) = backstage.ask(what, *fields)

        /** Shown in the log of the run, for whoever wonders how something went. */
        suspend fun say(words: String) {
            ask("said", "words" to words)
        }

        suspend fun server(name: String): LiveServer {
            val made = ask("server", "server" to name)
            return LiveServer(name, backstage, Path.of(checkNotNull(made.text("home"))), checkNotNull(made.text("agent")), scope).also { servers += it }
        }

        fun device(name: String, system: String = "android", beside: LiveServer? = null) =
            Device(name, MemoryPlatform(service, deviceName = name, system = system, beside = beside), scope).also { devices += it }

        suspend fun digits(what: String): String = checkNotNull(ask("digits", "email" to email, "what" to what).text("digits"))

        /** What the service has of the account. */
        suspend fun atConnect() = ask("account", "email" to email)
        suspend fun installations(): Long? = (atConnect()["head"] as? JsonObject)?.number("installations")

        suspend fun secret(code: String) {
            for (words in listOf(code, code.replace("-", ""))) ask("secret", "words" to words)
        }

        /** Makes the account on [on], and gives the recovery code that it shows. */
        suspend fun signUp(on: Device): String {
            on.account.start()
            assertEquals(Stage.SignedOut, on.account.stage)
            on.account.signUp(email, password)
            assertEquals(EnterStep.ConfirmEmail(email), on.account.entering().step.value)
            on.account.entering().sendEmailCode()
            on.account.entering().confirmEmail(digits("confirm"))
            val code = assertNotNull(on.account.newCode, "it stands at ${(on.account.stage as? Stage.Entering)?.entering?.step?.value}")
            secret(code)
            on.member.recoverySaved()
            return code
        }

        fun Device.joiner(): Joiner = assertIs<EnterStep.Approve>(account.entering().step.value).joiner.also { life.launch { it.run() } }

        /** Signs in on [new], up to where it waits for somebody. [withComputer]: the zerohead beside it comes too. */
        suspend fun signIn(new: Device, withComputer: Boolean = false): Joiner {
            if (new.account.stage == Stage.Starting) new.account.start()
            new.account.bringsComputer = { withComputer }
            new.account.signIn(email, password)
            return new.joiner().also { it.until(JoinStep.WAITING) }
        }

        /** [on] looks at the request of [joiner], until both screens show the number. */
        suspend fun open(on: Device, joiner: Joiner) {
            on.account.look(on.member)
            on.account.openRequest()
            joiner.until(JoinStep.COMPARE)
            on.account.request(RequestStep.COMPARE)
            assertEquals(joiner.state.value.number, on.approver.state.value?.number)
        }

        suspend fun match(on: Device, joiner: Joiner, decision: Decision = Decision()) {
            joiner.theyMatch()
            on.approver.theyMatch(decision)
            on.account.request(RequestStep.DONE)
            on.approver.close()
        }

        suspend fun approve(on: Device, new: Device, decision: Decision = Decision()) {
            val joiner = signIn(new)
            open(on, joiner)
            match(on, joiner, decision)
            eventually("${new.name} to be in") { new.account.member != null && new.account.stage !is Stage.Entering }
        }

        /** `zerohead sign-in` on [server], up to where a trusted device is asked. */
        suspend fun signInCommand(server: LiveServer, vararg answers: Pair<String, String>): LiveCommand {
            val command = server.run("sign-in")
            command.hear("and enter the code ")
            val code = command.hear("\n").trim()
            ask("approve_code", "code" to code, "email" to email, "password" to password)
            for ((question, answer) in answers) {
                command.hear(question)
                command.say(answer)
            }
            return command
        }

        /** The person compares the number of [command] with the one on [on], and says yes on both. */
        suspend fun match(on: Device, command: LiveCommand, decision: Decision = Decision(), look: (RequestState) -> Unit = { }) {
            command.hear("approve this computer.")
            on.account.look(on.member)
            on.account.openRequest()
            on.account.request(RequestStep.COMPARE)
            look(checkNotNull(on.approver.state.value))
            command.hear("Is it ")
            assertEquals(on.approver.state.value?.number, command.hear("?").filter(Char::isDigit))
            command.say("y")
            on.approver.theyMatch(decision)
            on.account.request(RequestStep.DONE)
            on.approver.close()
        }

        /** Something at the computer or the service that takes its time, such as a connection that is made again. */
        suspend fun later(what: String, within: Duration = 100.seconds, look: suspend () -> Boolean) = try {
            withTimeout(within) { while (!look()) delay(100) }
        } catch (error: TimeoutCancellationException) {
            throw AssertionError("Waiting for $what", error)
        }

        suspend fun LiveServer.state(): String? = account().text("state")
        suspend fun LiveServer.online() = later("$name to reach the relay") { link().text("relay") == "online" }
        suspend fun LiveServer.computerId(): String = checkNotNull(account().text("computer_id"))

        /** Every one of them and the service have the same newest entry. */
        suspend fun agree(vararg who: Any) {
            val head = checkNotNull(atConnect()["head"]).jsonObject.text("head")
            for (one in who) when (one) {
                is Device -> {
                    one.member.sync()
                    assertEquals(head, one.state.list.head, one.name)
                }
                is LiveServer -> later("${one.name} to hear of the newest entry") { one.account().text("head") == head }
                else -> error("nobody")
            }
        }

        /** Opens a computer through the relay, and gives it. */
        suspend fun Device.opens(server: LiveServer): Computer {
            server.online()
            account.openComputer(server.computerId())
            val state = account.settled()
            assertIs<ConnectionState.Connected>(state, "$name opens ${server.name}: $state")
            return assertIs<Stage.Open>(account.stage).api
        }

        /** The agents work: a task is done. */
        suspend fun works(company: CompanyApi, task: Task) = later("“${task.title}” to be done", 40.seconds) { company.runsOf(task).any { it.status == "succeeded" } }

        /** The agents are on hold: nothing began, and nothing can be begun. Gives a task that waits. */
        suspend fun LiveServer.isOnHold(company: CompanyApi, vararg why: String): Task {
            assertEquals(why.toSet(), holds().toSet(), name)
            assertTrue(account().yes("agents_held"), name)
            val waits = company.give("Ada", "Waits for ${why.first()}")
            val refused = assertFailsWith<ApiError> { company.change("agents.run_now") { put("agent_id", checkNotNull(waits.assigneeAgentId)) } }
            assertEquals("Your agents are on hold, so nothing starts.", refused.message)
            assertEquals(emptyList(), company.runsOf(waits))
            return waits
        }

        // From before there were accounts with a list

        /** A browser or phone that was paired with a code, with its own key, as it is still out there. */
        suspend fun paired(name: String, with: LiveServer): Pair<MemoryPlatform, SignIn> {
            with.online()
            val code = checkNotNull(with.change("connect.pair_start").jsonObject.text("code"))
            val platform = MemoryPlatform(service, deviceName = name)
            return platform to ConnectService(platform).pair(code)
        }

        /** One that signed in with the password then, and had the computer open. */
        suspend fun signedInBefore(platform: MemoryPlatform, with: LiveServer): Pair<MemoryPlatform, SignIn> {
            val app = ConnectService(platform)
            val signedIn = app.signIn(email, password)
            val id = with.computerId()
            val old = platform to signedIn.copy(device = app.registerDevice(signedIn.token), computer = app.computers(signedIn.token).single { it.id == id })
            assertIs<ConnectionState.Connected>(opens(old))
            return old
        }

        /** A phone with the app from before, updated to this one. */
        suspend fun phoneFromBefore(name: String, computer: LiveServer): Device = device(name).also { phone ->
            phone.platform.save(Account.SIGN_IN, signedInBefore(phone.platform, computer).second)
            phone.account.start()
        }

        fun client(old: Pair<MemoryPlatform, SignIn>) = RpcClient { ConnectService(old.first).openChannel(old.second, checkNotNull(old.second.computer).id) }

        /** What such a one gets when it opens its computer. */
        suspend fun opens(old: Pair<MemoryPlatform, SignIn>): ConnectionState {
            val rpc = client(old)
            val connection = rpc.start(scope)
            return withTimeout(30.seconds) { rpc.state.first { it is ConnectionState.Connected || it is ConnectionState.Blocked } }.also { connection.cancelAndJoin() }
        }

        /** Why the computer does not let such a one in, also when the app would go on asking. [at]: at another place. */
        suspend fun turnedAway(old: Pair<MemoryPlatform, SignIn>, at: String): Problem {
            val rpc = client(old.first to old.second.copy(computer = checkNotNull(old.second.computer).copy(id = at)))
            val connection = rpc.start(scope)
            val said = withTimeout(30.seconds) { rpc.state.first { it !is ConnectionState.Connecting } }
            connection.cancelAndJoin()
            return when (said) {
                is ConnectionState.Blocked -> said.problem
                is ConnectionState.Waiting -> said.problem
                else -> throw AssertionError("it was let in: $said")
            }
        }

        /** `zerohead sign-in` on a computer from before, which begins the list. Gives the recovery code and all it said. */
        suspend fun beginsTheList(server: LiveServer): Pair<String, String> {
            val command = signInCommand(server)
            command.hear("The digits: ")
            command.say(digits("confirm"))
            assertTrue(server.name in command.hear("Are they all yours?"))
            command.say("y")
            command.hear("nobody can send it to you.")
            val code = command.hear("Type its last five characters:").trim()
            assertTrue(code.matches(Regex("([0-9A-Z]{5}-){5}[0-9A-Z]{5}")), code)
            secret(code)
            command.say(code.takeLast(5))
            val said = command.ends()
            assertTrue("This computer is signed in to $email." in said, said)
            return code to said
        }

        /** `zerohead devices approve` on [server] lets in the one that [asks]. Gives all it said. */
        suspend fun approveCommand(server: LiveServer, asks: suspend () -> Joiner): String {
            val approve = server.run("devices", "approve", "--may-approve")
            approve.hear("Sign in on it now.")
            val joiner = asks()
            approve.hear("Did you just start that?")
            approve.say("y")
            approve.hear("Is it ")
            val number = approve.hear("?").filter(Char::isDigit)
            joiner.until(JoinStep.COMPARE)
            assertEquals(number, joiner.state.value.number)
            approve.say("y")
            joiner.theyMatch()
            return approve.ends()
        }

        fun close() = servers.forEach { it.close() }
    }

    private fun world(name: String, test: suspend World.() -> Unit) {
        assumeTrue("nobody started a service and computers", stage != null)
        runBlocking {
            val service = checkNotNull(checkNotNull(stage).ask("begin", "name" to name).text("service"))
            val scope = CoroutineScope(coroutineContext + Job())
            val world = World(scope, stage, service)
            val began = TimeSource.Monotonic.markNow()
            val error = try {
                withTimeout(LIMIT) { world.test() }
                null
            } catch (error: Throwable) {
                if (began.elapsedNow() < LIMIT) error else AssertionError("“$name” took longer than $LIMIT", error)
            }
            stage.ask("end", "error" to error?.stackTraceToString(), "devices" to world.devices.map { it.toString() })
            world.close()
            scope.coroutineContext[Job]!!.cancelAndJoin()
            if (error != null) throw error
        }
    }

    @Test
    fun step01aNewAccountOnTheComputerItself() = world("1. A new account, on a computer with zerohead") {
        val pc = server("Office PC")
        val company = pc.company("Acme")
        val app = device("Office PC", "linux", pc)
        assertEquals("none", pc.state())
        app.account.start()
        app.account.signUp(email, password)
        val entering = app.account.entering()
        assertEquals(EnterStep.ConfirmEmail(email), entering.step.value)
        entering.sendEmailCode()
        val right = digits("confirm")
        val wrong = right.map { if (it == '9') '0' else it + 1 }.joinToString("")
        assertEquals("That code is not right, or it ran out. Check it, or ask for a new one.", assertFails { entering.confirmEmail(wrong) }.accountTrouble())
        assertNull(atConnect()["head"] as? JsonObject)
        entering.confirmEmail(right)
        val code = assertNotNull(app.account.newCode)
        assertTrue(code.matches(Regex("([0-9A-Z]{5}-){5}[0-9A-Z]{5}")))
        secret(code)
        app.member.recoverySaved()
        assertTrue(app.state.lastTrusted)
        assertIs<Stage.Home>(app.account.stage)
        assertEquals(1, installations())

        // Its zerohead comes into the account beside it, and both are one device.
        assertNull(app.account.addThisComputer())
        val status = pc.account()
        val host = app.state.list.hosts.single().record
        assertEquals("attached", status.text("state"))
        assertEquals(email, status.text("email"))
        assertEquals(app.state.saved.accountId, status.text("account_id"))
        assertEquals(app.state.list.id, status.text("list_id"))
        assertEquals(host.computerId, status.text("computer_id"))
        assertEquals(host.serverId, status.text("server_id"))
        assertEquals(app.id, host.app)
        assertFalse(status.yes("commands_may_approve") || status.yes("agents_held") || status.yes("runs_elsewhere"))
        assertEquals(emptyList(), status.all("devices_from_before"))
        assertEquals(1, installations())
        app.member.refresh()
        assertEquals(1, app.state.me?.usage?.devices)
        assertEquals(1, app.state.installations.size)
        agree(app, pc)
        // The session was only for signing in.
        assertEquals(0, atConnect().number("sessions"))
        works(company, company.give("Ada", "Count the chairs"))

        // Both are started again, and nobody signs in.
        pc.stop()
        pc.start()
        assertEquals("attached", pc.state())
        pc.online()
        app.restart()
        assertIs<ConnectionState.Connected>(app.account.settled())
        assertNull(app.account.newCode)
        assertEquals(listOf("Acme"), assertIs<Stage.Open>(app.account.stage).api.companies().map { it.name })
    }

    @Test
    fun step01bAWrongDate() = world("1b. The first device has a wrong date") {
        for ((wrong, near) in listOf(-8.days to -6.days, 2.days to 20.hours)) {
            email = "jo-${UUID.randomUUID()}@interop.test"
            val phone = device("Pixel 9")
            phone.clock = wrong
            phone.account.start()
            phone.account.signUp(email, password)
            phone.account.entering().sendEmailCode()
            phone.account.entering().confirmEmail(digits("confirm"))
            assertEquals(EnterStep.Failed(WRONG_DATE), phone.account.entering().step.value)
            assertNull(atConnect()["head"] as? JsonObject)
            assertNull(phone.account.newCode)
            // A little off is nothing. The list was begun when the device says, and nothing goes by that.
            phone.clock = near
            phone.account.entering().begin()
            secret(assertNotNull(phone.account.newCode, "$phone"))
            assertEquals(1, installations())
            val tablet = device("Tablet")
            val joiner = signIn(tablet)
            open(phone, joiner)
            assertTrue(joiner.state.value.since!! - System.currentTimeMillis() - near.inWholeMilliseconds in -120_000L..0L)
            match(phone, joiner)
            eventually("the tablet to be in") { tablet.account.member != null }
        }
    }

    @Test
    fun step02anotherAppIsApprovedAndAStrangerIsNot() = world("2. A phone is approved by its number, and a stranger is refused") {
        val pc = server("Office PC")
        val company = pc.company("Acme")
        val office = device("Office PC", "linux", pc)
        signUp(office)
        office.account.addThisComputer()
        pc.online()

        val phone = device("Pixel 9")
        val joiner = signIn(phone)
        assertEquals(listOf("Office PC"), joiner.state.value.on)
        assertNull(joiner.state.value.full)
        open(office, joiner)
        assertNotNull(joiner.state.value.since)
        office.approver.state.value!!.run {
            assertEquals("Pixel 9" to "android", name to system)
            assertTrue(newDevice && oneMore)
            assertFalse(runsAgents)
        }
        match(office, joiner, Decision(mayApprove = true))
        eventually("the phone to be in") { phone.account.member != null && phone.account.stage is Stage.Open }
        assertTrue(phone.state.mayApprove)
        assertEquals(2, installations())

        // It opens the only computer there is by itself, and does something real there.
        assertIs<ConnectionState.Connected>(phone.account.settled())
        val there = assertIs<Stage.Open>(phone.account.stage).api
        assertEquals(listOf("Acme"), there.companies().map { it.name })
        val task = there.company(company.id).give("Ada", "Water the plants")
        works(there.company(company.id), task)
        assertTrue(company.tasks.list().any { it.id == task.id })
        // What only the person at the computer may do is not for it.
        val refused = assertFailsWith<ApiError> { there.change("account.detach") { put("stop_agents", false) } }
        assertEquals("Only the zerohead app or the zerohead command on the computer itself can do this.", refused.message)
        agree(office, phone, pc)

        // Somebody with the password, who brings a zerohead too.
        val theirs = server("Stranger")
        val stranger = device("Stranger", "windows", theirs)
        val asks = signIn(stranger, withComputer = true)
        assertEquals(2, atConnect().all("computers").size)
        val offered = theirs.offer(stranger.account.connect.address, null).hostKey.toList()
        open(phone, asks)
        phone.approver.state.value!!.run {
            assertEquals("Stranger", name)
            assertTrue(runsAgents)
        }
        val before = atConnect()
        phone.approver.refuse()
        phone.approver.close()
        asks.until(JoinStep.OVER)
        assertEquals("This computer was refused on Pixel 9.", asks.state.value.words)
        stranger.account.entering().askAgain()
        assertEquals(Stage.SignedOut, stranger.account.stage)
        // Nothing of it is left: not at the service, not in a list, not on the device itself.
        atConnect().run {
            assertEquals(before["head"], this["head"])
            assertEquals(before["devices"], this["devices"])
            assertEquals(listOf("Office PC"), all("computers").map { it.text("name") })
            assertEquals(0, number("sessions"))
            assertEquals(emptyList(), all("requests"))
        }
        assertNull(stranger.platform.signingKeys.load("test"))
        assertNull(stranger.platform.secrets.get(ENTERING))
        assertNull(stranger.platform.secrets.get(MEMBERSHIP))
        assertEquals("none", theirs.state())
        assertNotEquals(offered, theirs.offer(stranger.account.connect.address, null).hostKey.toList(), "the key that was offered is offered again")
        agree(office, phone, pc)
    }

    @Test
    fun step03aSecondComputerSignsInWithTheCommands() = world("3. A second computer signs in with the commands, and both open each other") {
        val pc = server("Office PC")
        pc.company("Acme")
        val office = device("Office PC", "linux", pc)
        signUp(office)
        office.account.addThisComputer()
        val phone = device("Pixel 9")
        approve(office, phone, Decision(mayApprove = true))

        val laptop = server("Laptop")
        val side = laptop.company("Side business")
        val command = signInCommand(laptop)
        match(phone, command) {
            assertEquals("Laptop" to "linux", it.name to it.system)
            assertTrue(it.runsAgents && it.oneMore)
            assertFalse(it.newDevice)
        }
        assertTrue("This computer is signed in to $email." in command.ends())
        assertEquals("attached", laptop.state())
        assertEquals(3, installations())
        assertEquals(0, atConnect().number("sessions"))
        agree(office, phone, laptop, pc)
        val devices = laptop.run("devices").ends()
        for (name in listOf("Office PC (linux), may approve others", "Pixel 9 (android), may approve others", "Laptop (linux), runs agents, this computer")) assertTrue(name in devices, devices)
        assertTrue("This computer is signed in to" in laptop.run("sign-in").ends())

        assertEquals(listOf("Side business"), phone.opens(laptop).companies().map { it.name })
        assertEquals(listOf("Acme"), phone.opens(pc).companies().map { it.name })
        works(office.opens(laptop).company(side.id), side.give("Ada", "Write to the printer"))

        // The app on the laptop comes later. It joins the zerohead that is there, and both are one.
        val app = device("Laptop app", "linux", laptop)
        val joiner = signIn(app)
        assertNull(joiner.state.value.full)
        open(phone, joiner)
        phone.approver.state.value!!.run {
            assertEquals("Laptop", joins)
            assertFalse(oneMore)
        }
        match(phone, joiner)
        eventually("the app to be in") { app.account.member != null }
        assertEquals(3, installations())
        agree(office, phone, app, laptop, pc)
        assertEquals(app.id, app.state.list.host(laptop.computerId())?.record?.app)
        assertEquals(listOf("Acme"), app.opens(pc).companies().map { it.name })
        assertEquals(listOf("Side business"), app.opens(laptop).companies().map { it.name })
    }

    /** The old way to link a computer: the server signs up and keeps a link without a list. */
    private suspend fun World.linkedBefore(name: String): LiveServer = server(name).also {
        it.change("connect.account", "mode" to "sign_up", "name" to "Owner", "email" to email, "password" to password)
        assertEquals("none", it.state())
        it.online()
    }

    @Test
    fun step04aComputerFromBeforeGetsItsFirstList() = world("4. A computer that was linked before, with an old paired browser, gets its first list") {
        val pc = linkedBefore("Studio Mac")
        val company = pc.company("Acme")
        val browser = paired("Old browser", pc)
        assertIs<ConnectionState.Connected>(opens(browser))
        val before = pc.account()

        // A phone that had the computer open goes on as before, and begins no list.
        val phone = phoneFromBefore("Pixel 9", pc)
        assertIs<ConnectionState.Connected>(phone.account.settled())
        assertNull(phone.account.member)

        // Another one only has Connect's word for the computer. So it opens nothing, and says where to go.
        val tablet = device("Tablet")
        tablet.account.start()
        tablet.account.signIn(email, password)
        assertEquals(EnterStep.NeedsComputer, tablet.account.entering().step.value)
        assertNull(tablet.platform.secrets.get(Account.SIGN_IN))
        tablet.account.stopEntering()
        assertEquals(Stage.SignedOut, tablet.account.stage)
        assertEquals(setOf<String?>("Old browser", "Pixel 9"), atConnect().all("devices").map { it.text("name") }.toSet())
        assertNull(atConnect()["head"] as? JsonObject)

        val app = device("Studio Mac", "linux", pc)
        app.account.start()
        app.account.signIn(email, password)
        val entering = app.account.entering()
        assertEquals(EnterStep.ConfirmEmail(email), entering.step.value)
        entering.sendEmailCode()
        entering.confirmEmail(digits("confirm"))
        assertEquals(listOf("Studio Mac"), assertIs<EnterStep.KnownComputers>(entering.step.value).computers.map { it.name })
        entering.knowComputers()
        secret(assertNotNull(app.account.newCode))
        assertNull(app.account.addThisComputer())

        // The same computer, now in the list. What it knew before goes on, and is shown.
        val status = pc.account()
        assertEquals("attached", status.text("state"))
        for (same in listOf("account_id", "computer_id", "server_id", "host_key")) assertEquals(before.text(same), status.text(same), same)
        val old = status.all("devices_from_before").associate { it.text("name") to it.text("connect_device_id") }
        assertEquals(setOf<String?>("Old browser", "Pixel 9"), old.keys)
        assertFalse(status.yes("commands_may_approve"))
        assertEquals(1, installations())
        agree(app, pc)
        pc.online()
        assertIs<ConnectionState.Connected>(opens(browser))
        works(company, company.give("Ada", "Sort the letters"))

        // The ways from before are over: no code, and no device with nothing but the password.
        assertFailsWith<ApiError> { pc.change("connect.pair_start") }
        val thief = ConnectService(MemoryPlatform(app.account.connect.address))
        assertEquals("approval_needed", assertFailsWith<ServiceError> { thief.registerDevice(thief.signIn(email, password).token) }.code)

        // Turned away at the computer, the browser is out for good.
        pc.change("connect.refuse", "connect_device_id" to old["Old browser"])
        assertEquals(Problem.REFUSED, assertIs<ConnectionState.Blocked>(opens(browser)).problem)
        assertEquals(listOf("Pixel 9"), pc.account().all("devices_from_before").map { it.text("name") })

        // The phone has worked all the time. It gets into the list with the sign-in it had.
        phone.account.joinTheList()
        val joiner = phone.joiner()
        joiner.until(JoinStep.WAITING)
        open(app, joiner)
        match(app, joiner)
        eventually("the phone to be in") { phone.account.member != null && phone.account.stage is Stage.Open }
        assertIs<ConnectionState.Connected>(phone.account.settled())
        assertNull(phone.platform.secrets.get(Account.SIGN_IN))
        assertEquals(2, installations())
        assertEquals(listOf("Pixel 9", "Studio Mac"), atConnect().all("devices").filter { it.number("from_before") == 0L }.map { it.text("name").orEmpty() }.sorted())
        assertEquals(emptyList(), atConnect().all("devices").filter { it.number("from_before") == 1L && it.text("name") == "Pixel 9" })
    }

    /** What the owner does with the computer and the phone he has (`plan/61` §10, stage A7). */
    @Test
    fun step04bTheOwnersComputerAndPhone() = world("4b. The same with the commands, and the phone that was paired with a code") {
        val pc = linkedBefore("Studio Mac")
        pc.company("Acme")
        val browser = paired("Old browser", pc)
        // The computer keeps the key of a device when it comes in, so one that never did is not from before.
        paired("Never opened", pc)
        assertIs<ConnectionState.Connected>(opens(browser))
        val phone = device("Pixel 9")
        phone.account.start()
        phone.account.pair(checkNotNull(pc.change("connect.pair_start").jsonObject.text("code")))
        assertIs<ConnectionState.Connected>(phone.account.settled())
        assertTrue("There is only one version" in pc.run("devices", "choose").ends())

        val (code, said) = beginsTheList(pc)
        assertTrue("Old browser" in said && "Pixel 9" in said && "Never opened" !in said, said)
        var status = pc.account()
        assertEquals("attached", status.text("state"))
        assertTrue(status.yes("commands_may_approve"))
        assertTrue(Files.exists(pc.file("cli-device.json")))
        // The commands are a device until another one may approve.
        assertEquals(2, installations())
        pc.online()
        assertIs<ConnectionState.Connected>(opens(browser))

        // The phone gets into the list, and the commands let it in.
        phone.restart()
        assertIs<ConnectionState.Connected>(phone.account.settled())
        // The service does not know the commands for a moment. That is no order, so they keep their keys.
        val keys = Files.readString(pc.file("cli-device.json"))
        ask("fault", "at" to "GET /v1/(trust|approvals)", "status" to 401, "code" to "unauthenticated", "times" to 50)
        val _ = pc.run("devices", "approve", "--may-approve").ends(well = false)
        ask("faults_over")
        assertEquals(keys, Files.readString(pc.file("cli-device.json")))
        assertTrue(pc.account().yes("commands_may_approve"))
        assertEquals("attached", pc.state())

        val end = approveCommand(pc) {
            phone.account.joinTheList()
            assertEquals(Stage.SignedOut, phone.account.stage)
            phone.account.signIn(email, password)
            phone.joiner().also { it.until(JoinStep.WAITING) }
        }
        for (words in listOf("It is Pixel 9 (android).", "It is in.", "cannot approve devices any more")) assertTrue(words in end, end)
        eventually("the phone to be in") { phone.account.member != null }
        assertTrue(phone.state.mayApprove)

        // The commands gave their right away by themselves.
        agree(phone, pc)
        status = pc.account()
        assertFalse(status.yes("commands_may_approve"))
        assertFalse(Files.exists(pc.file("cli-device.json")))
        assertEquals(listOf("Pixel 9"), phone.state.list.devices.map { it.record.name })
        assertEquals(2, installations())
        assertEquals(listOf("Acme"), phone.opens(pc).companies().map { it.name })
        // The code the commands showed is the one of the list.
        val lost = device("Laptop")
        signIn(lost)
        assertEquals(phone.state.list, lost.account.entering().checkCode(code))
    }

    @Test
    fun step05theLimits() = world("5. A fourth device on the free plan, and a fourth that may approve") {
        val office = device("Office PC", "linux")
        signUp(office)
        val phone = device("Pixel 9")
        val tablet = device("Tablet")
        approve(office, phone)
        approve(office, tablet)
        assertEquals(3, installations())

        val laptop = device("Laptop", "windows")
        val joiner = signIn(laptop)
        assertEquals(3, joiner.state.value.full)
        open(office, joiner)
        assertTrue(office.approver.state.value!!.oneMore)
        assertTrue(office.state.me!!.full)
        joiner.theyMatch()
        office.approver.theyMatch(Decision())
        eventually("no room") { office.approver.state.value?.words != null }
        assertEquals("Your account has as many devices as it can have. Choose one that goes.", office.approver.state.value?.words)
        assertEquals(3, installations())
        // The way out: one goes in the same step.
        office.approver.theyMatch(Decision(replaces = tablet.id))
        office.account.request(RequestStep.DONE)
        office.approver.close()
        eventually("the laptop to be in") { laptop.account.member != null }
        assertEquals(listOf("Office PC", "Pixel 9", "Laptop"), office.state.list.devices.map { it.record.name })
        assertEquals(3, installations())
        val _ = runCatching { tablet.account.look(tablet.member) }
        assertTrue(tablet.state.saidRemoved)
        assertEquals(Standing.SIGNED_OUT, tablet.state.standing)

        // With more room, a fourth may come, but not a fourth that may approve.
        ask("plan", "email" to email, "plan" to "unlimited")
        val fourth = device("Desk")
        approve(office, fourth)
        office.member.mayApprove(phone.id, true)
        office.member.mayApprove(laptop.id, true)
        val head = office.state.list.head
        assertEquals(
            "3 devices can approve others already, and more are not possible. Take the right from one of them first.",
            assertFails { office.member.mayApprove(fourth.id, true) }.accountTrouble(),
        )
        assertEquals(head, office.state.list.head)
        office.member.mayApprove(phone.id, false)
        office.member.mayApprove(fourth.id, true)
        agree(office, phone, laptop, fourth)
        assertEquals(listOf(true, false, true, true), listOf(office, phone, laptop, fourth).map { it.state.mayApprove })
    }

    @Test
    fun step06removing() = world("6. A removed device is cut off at the computer, and a removed computer stops, or goes on") {
        val pc = server("Office PC")
        pc.company("Acme")
        val office = device("Office PC", "linux", pc)
        signUp(office)
        ask("plan", "email" to email, "plan" to "unlimited")
        office.account.addThisComputer()
        val phone = device("Pixel 9")
        val tablet = device("Tablet")
        approve(office, phone, Decision(mayApprove = true))
        approve(office, tablet)

        // Open now, and cut off by the removal.
        tablet.opens(pc)
        val connection = assertIs<Stage.Open>(tablet.account.stage).api.rpc
        suspend fun sessions(name: String) = pc.link().all("devices").filter { it.text("name") == name }.sumOf { it.number("sessions") ?: 0 }
        later("the tablet to be shown as connected") { sessions("Tablet") == 1L }
        phone.member.sync()
        phone.member.remove(setOf(tablet.id))
        later("the tablet to be cut off", 20.seconds) { connection.state.value !is ConnectionState.Connected }
        withTimeout(60.seconds) { connection.state.first { it is ConnectionState.Blocked } }
        assertEquals(Problem.DEVICE_REMOVED, assertIs<ConnectionState.Blocked>(connection.state.value).problem)
        agree(phone, office, pc)
        assertEquals(0, sessions("Tablet"))

        // Two computers with work that is going.
        val servers = listOf("Workshop", "Shed").map { name ->
            val server = server(name)
            val company = server.company("$name Ltd")
            val command = signInCommand(server)
            match(phone, command)
            command.ends()
            val watch = company.give("Hal", "Watch the door")
            later("$name to be at work") { company.runsOf(watch).any { it.status == "running" } }
            Triple(server, company, watch)
        }
        val (workshop, shed) = servers
        phone.member.remove(emptySet(), setOf(workshop.first.computerId()), stopAgents = true)
        phone.member.remove(emptySet(), setOf(shed.first.computerId()), stopAgents = false)
        for ((server, _, _) in servers) later("${server.name} to hear that it was removed") { server.state() == "removed" }
        agree(phone, office, pc)

        workshop.let { (server, company, watch) ->
            later("the work to end") { company.runsOf(watch).none { it.status == "running" } }
            val waits = server.isOnHold(company, "removed")
            // Also after it was off.
            server.stop(killed = true)
            server.start()
            assertEquals(listOf("removed"), server.holds())
            assertEquals(emptyList(), company.runsOf(waits))
            server.change("agents.release_hold", "reason" to "removed")
            works(company, waits)
        }
        shed.let { (server, company, watch) ->
            assertEquals(emptyList(), server.holds())
            assertTrue(company.runsOf(watch).any { it.status == "running" })
            works(company, company.give("Ada", "Oil the hinges"))
        }
        // Nobody gets in there any more.
        phone.account.openComputer(shed.first.computerId())
        assertEquals(Problem.COMPUTER_UNLINKED, assertIs<ConnectionState.Blocked>(phone.account.settled()).problem)
        assertEquals(listOf("Office PC"), atConnect().all("computers").map { it.text("name") })
    }

    @Test
    fun step07theRecoveryCode() = world("7. The recovery code on a new device") {
        val pc = server("Office PC")
        val company = pc.company("Acme")
        val office = device("Office PC", "linux", pc)
        val code = signUp(office)
        office.account.addThisComputer()
        val phone = device("Pixel 9")
        approve(office, phone, Decision(mayApprove = true))
        phone.opens(pc)

        // Both are lost. The new one waits for somebody who will never look.
        val next = device("Pixel 10")
        signIn(next)
        val entering = next.account.entering()
        val wrong = code.dropLast(1) + if (code.last() == '7') '8' else '7'
        assertEquals("A recovery code has 30 letters and digits. Check what you typed.", assertFails { entering.checkCode("abc") }.accountTrouble())
        for (use in listOf<suspend () -> Unit>({ entering.checkCode(wrong) }, { entering.recover(wrong, setOf(office.id, phone.id), stopAgents = true) })) {
            assertEquals("That is not the recovery code of this account, or a newer one was made since.", assertFails { use() }.accountTrouble())
        }
        assertEquals(office.state.list, entering.checkCode(code.lowercase().replace("-", " ")))
        entering.recover(code, setOf(office.id, phone.id), stopAgents = true, withComputers = false)
        val fresh = assertNotNull(next.account.newCode, "it stands at ${(next.account.stage as? Stage.Entering)?.entering?.step?.value}")
        secret(fresh)
        assertNotEquals(code, fresh)
        assertEquals(listOf("Pixel 10"), next.state.list.devices.map { it.record.name })
        assertEquals(listOf("Office PC"), next.state.list.hosts.map { it.record.name })
        assertTrue(next.state.mayApprove)
        assertTrue("Your zerohead recovery code was used to add a trusted device." in ask("letters", "email" to email)["subjects"].toString())

        // The lost ones are out: at the service, and at the computer, which goes on.
        val connection = assertIs<Stage.Open>(phone.account.stage).api.rpc
        withTimeout(60.seconds) { connection.state.first { it is ConnectionState.Blocked } }
        for (lost in listOf(office, phone)) {
            val _ = runCatching { lost.account.look(lost.member) }
            assertTrue(lost.state.saidRemoved, lost.name)
        }
        agree(next, pc)
        assertEquals(emptyList(), pc.holds())
        assertEquals(listOf("Acme"), next.opens(pc).companies().map { it.name })

        // The app on the computer comes back with the new code, and takes its zerohead with it.
        val again = device("Office PC", "linux", pc)
        signIn(again)
        assertEquals("That is not the recovery code of this account, or a newer one was made since.", assertFails { again.account.entering().checkCode(code) }.accountTrouble())
        again.account.entering().recover(fresh, setOf(next.id), stopAgents = true)
        secret(assertNotNull(again.account.newCode))
        assertEquals(again.id, again.state.list.hosts.single().record.app)
        assertEquals(1, installations())
        agree(again, pc)
        assertEquals("attached", pc.state())
        works(company, company.give("Ada", "Find the keys"))
    }

    @Test
    fun step08startAgain() = world("8. Start again waits, is stopped, and happens after a week") {
        val pc = server("Office PC")
        val company = pc.company("Acme")
        val office = device("Office PC", "linux", pc)
        signUp(office)
        office.account.addThisComputer()
        pc.online()
        val began = office.state.list.id

        val laptop = device("Laptop", "windows")
        signIn(laptop)
        val entering = laptop.account.entering()
        entering.sendRestartCode()
        assertEquals("That code is not right, or it ran out. Check it, or ask for a new one.", assertFails { entering.restart("00000000") }.accountTrouble())
        entering.restart(digits("restart"))
        val at = assertIs<EnterStep.Restarting>(entering.step.value).at
        assertTrue(at - System.currentTimeMillis() in 6 * 86_400_000L..7 * 86_400_000L)
        secret(assertNotNull(entering.takeCode()))
        entering.codeShown(kept = true)
        assertTrue("Someone asked to start a new list of devices for your zerohead account." in ask("letters", "email" to email)["subjects"].toString())

        // One of the devices sees it and stops it.
        office.account.look(office.member)
        assertEquals("Laptop", office.state.restart?.deviceName)
        office.account.connect.stopRestart(office.member.credential)
        entering.begin()
        assertEquals(EnterStep.Stopped, entering.step.value)
        office.account.look(office.member)
        assertNull(office.state.restart)
        assertEquals(began, office.state.list.id)

        // Now nobody does, and the app is closed for the week.
        entering.sendRestartCode()
        entering.restart(digits("restart"))
        secret(assertNotNull(entering.takeCode()))
        entering.codeShown(kept = true)
        ask("week", "email" to email)
        later("the new list") {
            laptop.restart()
            laptop.account.member != null
        }
        assertEquals(listOf("Laptop"), laptop.state.list.devices.map { it.record.name })
        assertNotEquals(began, laptop.state.list.id)
        assertNotNull(laptop.state.recovery?.savedAt)
        assertNull(laptop.account.newCode)
        assertEquals(1, installations())
        laptop.member.refresh()
        assertEquals(listOf("Office PC" to "rejoin"), laptop.state.waiting.map { it.name to it.state })

        // The old device is out, and the computer goes on with its own list until somebody there accepts the new one.
        val _ = runCatching { office.account.look(office.member) }
        assertNotEquals(Standing.IN, office.state.standing)
        later("the computer to see the new list") { pc.state() == "new_list" }
        assertEquals(laptop.state.list.id, pc.account().text("new_list_id"))
        assertEquals(began, pc.account().text("list_id"))
        assertEquals(emptyList(), pc.holds())
        works(company, company.give("Ada", "Carry on"))
        assertFailsWith<ApiError> { pc.attach(laptop.state.saved.service, laptop.state.saved.accountId, email, pc.computerId(), "zhc_none", laptop.state.saved.entries) }

        val command = signInCommand(pc, "Trust this list?" to "y")
        match(laptop, command)
        command.ends()
        assertEquals("attached", pc.state())
        assertEquals(laptop.state.list.id, pc.account().text("list_id"))
        agree(laptop, pc)
        assertEquals(listOf("Acme"), laptop.opens(pc).companies().map { it.name })
        assertEquals(2, installations())
        // It has another key and place now, and gives up the old one by itself.
        later("the old place of the computer to go", 20.seconds) { atConnect().all("computers").map { it.text("state") } == listOf("active") }
        laptop.member.refresh()
        assertEquals(emptyList(), laptop.state.waiting)
    }

    @Test
    fun step08bAtOnceWhenNobodyWasThere() = world("8b. Start again is at once when no other device was seen for 30 days") {
        val office = device("Office PC", "linux")
        signUp(office)
        val laptop = device("Laptop", "windows")
        signIn(laptop)
        ask("unseen", "email" to email, "days" to 31)
        laptop.account.entering().sendRestartCode()
        val digits = digits("restart")
        laptop.clock = -8.days
        assertEquals(WRONG_DATE, assertFails { laptop.account.entering().restart(digits) }.accountTrouble())
        // The digits are still good.
        laptop.clock = Duration.ZERO
        laptop.account.entering().restart(digits)
        secret(assertNotNull(laptop.account.newCode))
        assertEquals(listOf("Laptop"), laptop.state.list.devices.map { it.record.name })
        assertEquals(1, installations())
        val _ = runCatching { office.account.look(office.member) }
        assertNotEquals(Standing.IN, office.state.standing)
        // Nothing of it was an order, so the old device keeps what it had.
        assertNotNull(office.platform.signingKeys.load("test"))
        assertNotNull(office.platform.secrets.get(MEMBERSHIP))
    }

    /** Whoever signs out while a new list waits means that too. Nobody loses the keys of a list that came all the same. */
    @Test
    fun step08csigningOutWhileItWaits() = world("8c. Signing out while the new list waits") {
        val office = device("Office PC", "linux")
        signUp(office)
        val began = office.state.list.id
        val laptop = device("Laptop", "windows")
        suspend fun asks() {
            signIn(laptop)
            laptop.account.entering().sendRestartCode()
            laptop.account.entering().restart(digits("restart"))
            assertIs<EnterStep.Restarting>(laptop.account.entering().step.value)
            secret(assertNotNull(laptop.account.entering().takeCode()))
            laptop.account.entering().codeShown(kept = true)
            assertEquals(1, atConnect().all("waits").size)
        }
        asks()
        // It cannot be stopped now, so nothing is deleted.
        ask("service", "down" to true)
        assertTrue("could not be stopped" in assertFails { laptop.account.stopEntering() }.accountTrouble())
        ask("service", "down" to false)
        assertIs<Stage.Entering>(laptop.account.stage)
        assertNotNull(laptop.platform.secrets.get(ENTERING))
        assertNotNull(laptop.platform.signingKeys.load("test"))
        // Now it can.
        laptop.account.stopEntering()
        assertEquals(Stage.SignedOut, laptop.account.stage)
        assertNull(laptop.platform.secrets.get(ENTERING))
        assertNull(laptop.platform.signingKeys.load("test"))
        assertEquals(emptyList(), atConnect().all("waits"))
        ask("week", "email" to email)
        office.account.look(office.member)
        assertEquals(began, office.state.list.id)
        assertEquals(Standing.IN, office.state.standing)

        // The week was over before the person signed out, so this device is in the new list and says so.
        asks()
        ask("week", "email" to email)
        laptop.account.stopEntering()
        assertNotNull(laptop.account.member, "$laptop")
        assertTrue("was let in before that could be stopped" in laptop.account.notice.orEmpty(), laptop.account.notice)
        assertNotEquals(began, laptop.state.list.id)
        assertEquals(1, installations())
        agree(laptop)
    }

    @Test
    fun step09signingOut() = world("9. Signing out in the app, with the agents stopping and going on, and in again") {
        val pc = server("Office PC")
        val company = pc.company("Acme")
        val office = device("Office PC", "linux", pc)
        val code = signUp(office)
        office.account.addThisComputer()
        val phone = device("Pixel 9")
        val tablet = device("Tablet")
        approve(office, phone, Decision(mayApprove = true))
        approve(office, tablet)

        tablet.account.signOut()
        assertEquals(Stage.SignedOut, tablet.account.stage)
        assertNull(tablet.platform.signingKeys.load("test"))
        assertNull(tablet.platform.secrets.get(MEMBERSHIP))
        agree(office, phone, pc)
        assertEquals(listOf("Office PC", "Pixel 9"), office.state.list.devices.map { it.record.name })
        assertEquals(2, installations())

        // The app and its zerohead, and the agents stop.
        val watch = company.give("Hal", "Watch the door")
        later("the work to begin") { company.runsOf(watch).any { it.status == "running" } }
        val before = pc.account()
        office.account.signOut(stopAgents = true)
        assertEquals(Stage.SignedOut, office.account.stage)
        assertEquals("none", pc.state())
        assertFalse(Files.exists(pc.file("connect-link.json")))
        later("the work to end") { company.runsOf(watch).none { it.status == "running" } }
        val waits = pc.isOnHold(company, "signed_out")
        phone.member.sync()
        assertEquals(listOf("Pixel 9"), phone.state.list.devices.map { it.record.name })
        assertEquals(emptyList(), phone.state.list.hosts)
        assertEquals(1, installations())

        // In again. The computer has another key and place, and what waited goes on.
        val again = device("Office PC", "linux", pc)
        approve(phone, again, Decision(mayApprove = true))
        assertNull(again.account.addThisComputer())
        val now = pc.account()
        assertEquals("attached", now.text("state"))
        assertEquals(before.text("server_id"), now.text("server_id"))
        for (other in listOf("computer_id", "host_key")) assertNotEquals(before.text(other), now.text(other), other)
        assertEquals(2, now.number("epoch"))
        assertEquals(emptyList(), pc.holds())
        works(company, waits)
        agree(phone, again, pc)

        // Out again, and the agents go on.
        again.account.signOut(stopAgents = false)
        assertEquals("none", pc.state())
        assertEquals(emptyList(), pc.holds())
        works(company, company.give("Ada", "Lock up"))

        // The last one that may approve stays in the list, and only the recovery code brings anybody back.
        phone.member.sync()
        assertTrue(phone.state.lastTrusted)
        val old = phone.id
        phone.account.signOut()
        assertEquals(listOf(0L), atConnect().all("devices").map { it.number("signed_in") })
        val back = device("Pixel 9")
        signIn(back)
        back.account.entering().recover(code, setOf(old), stopAgents = true)
        secret(assertNotNull(back.account.newCode))
        assertEquals(listOf(back.id), back.state.list.devices.map { it.id })
        assertEquals(1, installations())
    }

    @Test
    fun step09bsigningOutByCommandAndWhileTheServiceIsAway() = world("9b. Signing out with the commands, and all of it while the service is away") {
        val office = device("Office PC", "linux")
        signUp(office)
        val laptop = server("Laptop")
        val company = laptop.company("Side business")
        suspend fun signIn() {
            val command = signInCommand(laptop)
            match(office, command)
            command.ends()
            agree(office, laptop)
            assertEquals(emptyList(), laptop.holds())
        }
        signIn()
        val out = laptop.run("sign-out")
        out.hear("Should your agents here go on working?")
        out.say("n")
        out.ends().let {
            assertTrue("Its agents are on hold" in it, it)
            assertTrue("Remove it on your phone" in it, it)
        }
        assertEquals("none", laptop.state())
        val waits = laptop.isOnHold(company, "signed_out")
        // It is still in the list, so it comes back in the same place of the list.
        assertEquals(2, installations())
        signIn()
        works(company, waits)
        assertEquals(2, installations())
        assertEquals(1, office.state.list.hosts.size)

        // The service is away: the computer signs out alone, and the app keeps everything until it is there again.
        ask("service", "down" to true)
        laptop.run("sign-out", "--let-them-work").ends()
        assertEquals("none", laptop.state())
        works(company, company.give("Ada", "Sweep the floor"))
        val computer = office.state.list.hosts.single().record.computerId
        assertFails { office.member.remove(emptySet(), setOf(computer), stopAgents = false) }
        assertFails { office.account.signOut() }
        assertEquals(1, office.state.list.hosts.size)
        assertNotNull(office.platform.secrets.get(MEMBERSHIP))
        ask("service", "down" to false)
        office.member.remove(emptySet(), setOf(computer), stopAgents = false)
        assertEquals(1, installations())
        assertEquals("none", laptop.state())
        signIn()
        assertEquals(2, installations())
    }

    /** A plain refusal is no order, so whoever signs in again because of one keeps the way back until it is in. */
    @Test
    fun step09csigningInAgain() = world("9c. Signing in again, given up and to the end") {
        val office = device("Office PC", "linux")
        signUp(office)
        val phone = device("Pixel 9")
        approve(office, phone, Decision(mayApprove = true))
        val before = phone.id
        suspend fun keys() = listOf(phone.platform.signingKeys, phone.platform.spareKeys.sign).mapNotNull { it.load("test") }.map { keyId(it.publicKey) }
        suspend fun refusedAndAgain(): Joiner {
            for (at in listOf("GET /v1/trust", "GET /v1/account/changes", "GET /v1/devices")) ask("fault", "at" to at, "status" to 401, "code" to "unauthenticated", "times" to 3)
            val _ = runCatching { phone.account.look(phone.member) }
            assertEquals(Standing.SIGNED_OUT, phone.state.standing)
            ask("faults_over")
            phone.account.signInAgain()
            assertEquals(Stage.SignedOut, phone.account.stage)
            return signIn(phone)
        }

        refusedAndAgain()
        assertEquals(2, keys().size)
        assertTrue(before in keys())
        // Also when the app is closed in between.
        phone.restart()
        phone.joiner().until(JoinStep.WAITING)
        phone.account.stopEntering()
        assertEquals(before, phone.id)
        assertEquals(listOf(before), keys())
        phone.account.look(phone.member)
        assertEquals(Standing.IN, phone.state.standing)
        agree(office, phone)
        assertEquals(2, installations())

        val joiner = refusedAndAgain()
        open(office, joiner)
        match(office, joiner)
        eventually("the phone to be in again") { phone.account.member != null && phone.account.stage !is Stage.Entering }
        assertNotEquals(before, phone.id)
        assertEquals(listOf(phone.id), keys())
        agree(office, phone)
        // The one it was is still in the list, until somebody takes it out.
        assertEquals(3, installations())
        office.member.remove(setOf(before))
        phone.account.look(phone.member)
        assertEquals(Standing.IN, phone.state.standing)
        agree(office, phone)
    }

    @Test
    fun step10aNewPassword() = world("10. A new password by email while another device waits") {
        val office = device("Office PC", "linux")
        signUp(office)
        val phone = device("Pixel 9")
        approve(office, phone)
        val laptop = device("Laptop", "windows")
        val joiner = signIn(laptop)
        open(office, joiner)

        val connect = office.account.connect
        val request = connect.sendPasswordCode(email, office.member.credential)
        val new = UUID.randomUUID().toString()
        assertFalse(connect.resetPassword(email, digits("password"), new, request))
        joiner.until(JoinStep.OVER)
        office.account.request(RequestStep.OVER)
        office.approver.close()
        atConnect().run {
            assertEquals(0, number("sessions"))
            assertEquals(emptyList(), all("requests"))
            assertEquals(2, all("devices").size)
        }
        // The devices never notice.
        agree(office, phone)
        assertEquals(listOf(Standing.IN, Standing.IN), listOf(office, phone).map { it.state.standing })

        laptop.account.entering().askAgain()
        assertEquals(Stage.SignedOut, laptop.account.stage)
        assertEquals("The email or the password is wrong.", assertFails { laptop.account.signIn(email, password) }.accountTrouble())
        password = new
        approve(office, laptop)
        assertEquals(3, installations())
    }

    @Test
    fun step10bDeletingTheAccount() = world("10b. The account is deleted, with the agents stopping and going on") {
        for (stop in listOf(true, false)) {
            email = "jo-${UUID.randomUUID()}@interop.test"
            val pc = server("Office PC $stop")
            pc.company("Acme")
            val office = device("Office PC", "linux", pc)
            signUp(office)
            office.account.addThisComputer()
            val laptop = server("Laptop $stop")
            val company = laptop.company("Side business")
            val command = signInCommand(laptop)
            match(office, command)
            command.ends()
            val phone = device("Pixel 9")
            approve(office, phone)

            // Only with a sign-in that was just made.
            val session = office.account.connect.signIn(email, password)
            office.account.deleteAccount(session, stopAgents = stop)
            assertEquals(Stage.SignedOut, office.account.stage)
            assertEquals("Your account is deleted. Everything on your computers is still there.", office.account.notice)
            assertFalse(atConnect().yes("exists"))
            assertEquals("none", pc.state())
            assertEquals(stop, pc.holds().isNotEmpty())
            val _ = runCatching { phone.account.look(phone.member) }
            assertEquals(Standing.CLOSED, phone.state.standing)
            later("the laptop to read the end") { laptop.state() == "closed" }
            assertEquals(if (stop) listOf("closed") else emptyList(), laptop.holds())
            val task = if (stop) laptop.isOnHold(company, "closed") else company.give("Ada", "Go on").also { works(company, it) }
            assertEquals(listOf("Side business"), laptop.computer.companies().map { it.name })

            // Another account, which somebody at the computer has to accept.
            email = "sam-${UUID.randomUUID()}@interop.test"
            val desk = device("Desk")
            signUp(desk)
            val next = signInCommand(laptop, "Trust this list?" to "y")
            match(desk, next)
            next.ends()
            agree(desk, laptop)
            assertEquals(emptyList(), laptop.holds())
            works(company, task)
        }
    }

    /** Lets something go wrong at the next request that [at] names, and nobody gets through after it. */
    private suspend fun World.outage(at: String, arrives: Boolean) {
        ask("fault", "at" to at, "arrives" to arrives, "down" to true)
    }

    private suspend fun World.isBack() {
        assertEquals("[]", ask("faults_over")["left"].toString(), "the outage never began")
        ask("service", "down" to false)
    }

    @Test
    fun step11anOutageAtTheFirstEntry() = world("11. An outage right after the first entry, and while the computer is added") {
        val pc = server("Office PC")
        val company = pc.company("Acme")
        val office = device("Office PC", "linux", pc)
        office.account.start()
        office.account.signUp(email, password)
        office.account.entering().sendEmailCode()
        val digits = digits("confirm")
        outage("POST /v1/trust/start", arrives = true)
        office.account.entering().confirmEmail(digits)
        assertIs<EnterStep.Failed>(office.account.entering().step.value)
        assertEquals(1, installations())
        // Closed and opened again while nobody answers.
        office.restart()
        assertIs<EnterStep.Failed>(office.account.entering().step.value)
        isBack()
        office.account.entering().begin()
        assertNotNull(office.account.member, "it stands at ${(office.account.stage as? Stage.Entering)?.entering?.step?.value}")
        assertEquals(1, installations())
        // Nobody saw its recovery code, so the app asks for a new one at once.
        assertNull(office.account.newCode)
        assertTrue(office.state.remindOfRecovery(System.currentTimeMillis()))
        secret(office.member.newRecoveryCode())

        for (arrives in listOf(true, false)) {
            val before = pc.state()
            outage("POST /v1/trust/entries", arrives)
            assertFails { office.account.addThisComputer() }
            isBack()
            assertEquals(before, pc.state())
            // What the app does by itself every minute.
            office.account.look(office.member)
            office.account.look(office.member)
            assertEquals("attached", pc.state(), "the entry arrived: $arrives")
            assertEquals(1, installations())
            agree(office, pc)
            office.member.remove(emptySet(), setOf(pc.computerId()), stopAgents = false)
            later("the computer to be out") { pc.state() == "removed" }
        }
        assertEquals(listOf("Office PC"), atConnect().all("devices").map { it.text("name") })
        assertEquals(emptyList(), atConnect().all("computers"), "a place that nobody uses is left")
        works(company, company.give("Ada", "Open the window"))
    }

    @Test
    fun step11bAnOutageDuringAnApproval() = world("11b. An outage during an approval, on both sides") {
        val office = device("Office PC", "linux")
        signUp(office)
        ask("plan", "email" to email, "plan" to "unlimited")
        for ((name, arrives) in listOf("Pixel 9" to true, "Tablet" to false)) {
            val phone = device(name)
            val joiner = signIn(phone)
            open(office, joiner)
            val number = joiner.state.value.number
            joiner.theyMatch()
            outage("POST /v1/approvals/[^/]+/approve", arrives)
            office.approver.theyMatch(Decision())
            eventually("the trouble to be said") { office.approver.state.value?.words != null }
            val dropped = ask("dropped").number("requests")!!
            later("both to ask for nothing") { ask("dropped").number("requests")!! > dropped + 4 }
            assertEquals(JoinStep.MATCHED, joiner.state.value.step)
            assertEquals(number, joiner.state.value.number)
            // The one that was let in is closed and opened again in between.
            phone.restart()
            isBack()
            phone.joiner()
            office.account.look(office.member)
            later("$name to be in", 30.seconds) { phone.account.member != null }
            later("the office to know it", 30.seconds) { office.approver.state.value?.waits != true }
            assertEquals(RequestStep.DONE, office.approver.state.value?.step, office.approver.state.value?.words)
            office.approver.close()
            agree(office, phone)
        }
        assertEquals(listOf("Office PC", "Pixel 9", "Tablet"), office.state.list.devices.map { it.record.name })

        // A no counts at once, also when nobody can be told: nothing is signed any more, whatever was pressed there.
        val stranger = device("Stranger", "windows")
        val asks = signIn(stranger)
        open(office, asks)
        asks.theyMatch()
        ask("service", "down" to true)
        office.approver.refuse()
        assertEquals(RequestStep.REFUSED, office.approver.state.value?.step)
        ask("service", "down" to false)
        asks.until(JoinStep.OVER)
        assertEquals("This computer was refused on Office PC.", asks.state.value.words)
        assertEquals(RequestStep.REFUSED, office.approver.state.value?.step)
        office.approver.close()
        agree(office)
        assertEquals(listOf("Office PC", "Pixel 9", "Tablet"), office.state.list.devices.map { it.record.name })
        assertEquals(emptyList(), atConnect().all("requests"))

        // The same outage for a computer that signs in with the commands.
        val laptop = server("Laptop")
        val command = signInCommand(laptop)
        command.hear("approve this computer.")
        ask("service", "down" to true)
        val dropped = ask("dropped").number("requests")!!
        later("the command to ask for nothing") { ask("dropped").number("requests")!! > dropped + 1 }
        ask("service", "down" to false)
        office.account.look(office.member)
        office.account.openRequest()
        office.account.request(RequestStep.COMPARE)
        command.hear("Is it ")
        assertEquals(office.approver.state.value?.number, command.hear("?").filter(Char::isDigit))
        command.say("y")
        office.approver.theyMatch(Decision())
        office.account.request(RequestStep.DONE)
        command.ends()
        agree(office, laptop)
    }

    @Test
    fun step11cAnOutageDuringARemovalAndA401() = world("11c. An outage during a removal, and a 401 that deletes nothing") {
        val pc = server("Office PC")
        val company = pc.company("Acme")
        val office = device("Office PC", "linux", pc)
        signUp(office)
        office.account.addThisComputer()
        ask("plan", "email" to email, "plan" to "unlimited")
        for (arrives in listOf(true, false)) {
            val phone = device("Pixel 9")
            approve(office, phone)
            phone.opens(pc)
            outage("POST /v1/trust/entries", arrives)
            assertFails { office.member.remove(setOf(phone.id)) }
            assertNotNull(office.state.saved.sent)
            // The app is closed in between, and finds what it had signed.
            office.restart()
            isBack()
            office.account.look(office.member)
            assertNull(office.state.saved.sent)
            assertEquals(listOf("Office PC"), office.state.list.devices.map { it.record.name })
            agree(office, pc)
            val connection = assertIs<Stage.Open>(phone.account.stage).api.rpc
            withTimeout(60.seconds) { connection.state.first { it is ConnectionState.Blocked } }
        }

        // The service does not know anybody for a moment: the app, and the computer when it comes back to the relay.
        val phone = device("Pixel 9")
        approve(office, phone)
        for (at in listOf("GET /v1/trust", "GET /v1/account/changes", "GET /v1/devices", "SOCKET /v1/relay/computer")) ask("fault", "at" to at, "status" to 401, "code" to "unauthenticated", "times" to 3)
        for (one in listOf(office, phone)) {
            val _ = runCatching { one.account.look(one.member) }
            assertEquals(Standing.SIGNED_OUT, one.state.standing)
            assertFalse(one.state.saidRemoved)
            assertNotNull(one.platform.secrets.get(MEMBERSHIP))
            assertNotNull(one.platform.signingKeys.load("test"))
        }
        ask("service", "down" to true)
        later("the computer to lose the relay") { pc.link().text("relay") != "online" }
        ask("service", "down" to false)
        later("the relay to refuse the computer") { "Connect does not know this computer right now" in pc.link().text("detail").orEmpty() }
        assertEquals("attached", pc.state())
        assertEquals(emptyList(), pc.holds())
        assertTrue(Files.exists(pc.file("connect-link.json")))
        works(company, company.give("Ada", "Feed the cat"))
        ask("faults_over")
        for (one in listOf(office, phone)) {
            one.account.look(one.member)
            one.member.sync()
            assertEquals(Standing.IN, one.state.standing)
        }
        // It tries again by itself, after a minute.
        assertEquals(listOf("Acme"), phone.opens(pc).companies().map { it.name })
        agree(office, phone, pc)
    }

    @Test
    fun step12savingAndRestoring() = world("12. Everything is saved on one computer and set up on the other") {
        val pc = server("Office PC")
        val company = pc.company("Acme")
        val done = company.give("Ada", "Before the move")
        works(company, done)
        val office = device("Office PC", "linux", pc)
        signUp(office)
        office.account.addThisComputer()
        val phone = device("Pixel 9")
        approve(office, phone, Decision(mayApprove = true))
        val new = server("New PC")
        val first = signInCommand(new)
        match(phone, first)
        first.ends()
        val place = new.computerId()
        assertEquals(3, installations())

        suspend fun LiveServer.copies(until: String) = later("$name: $until") {
            read("backup.status").let {
                assertNotEquals("failed", it.text("phase"), it.text("message"))
                it.text("phase") == until
            }
        }
        val file = pc.outside("everything.zerohead").toString()
        val locked = checkNotNull(pc.read("backup.suggest_password").text("password"))
        pc.change("backup.start", "path" to file, "password" to locked, "stop_runs" to true)
        pc.copies("done")
        assertEquals(emptyList(), pc.holds())

        val seen = new.read("restore.check", "path" to file, "password" to locked)
        assertEquals("Office PC", seen.text("computer"))
        assertTrue("Acme" in seen["companies"].toString())
        new.change("restore.start", "path" to file, "password" to locked, "replace" to true)
        new.copies("restart_needed")
        new.stop()
        new.start()

        // Everything is there, on hold, and the other one goes on.
        assertEquals(listOf("Acme"), new.computer.companies().map { it.name })
        val here = new.computer.company(company.id)
        assertTrue(here.tasks.list().any { it.id == done.id && it.status == "done" })
        val waits = new.isOnHold(here, "restored")
        new.account().let {
            assertEquals("attached", it.text("state"))
            assertTrue(it.yes("runs_elsewhere"))
            assertEquals(place, it.text("computer_id"))
        }
        assertFailsWith<ApiError> { new.change("restore.start_here", "confirmed" to true) }
        assertEquals(listOf("restored"), new.holds())
        works(company, company.give("Ada", "Still at the old one"))
        assertEquals(emptyList(), pc.holds())

        // The old one is off while the agents move. The new one was in the account already, so its old place goes.
        pc.stop()
        val command = signInCommand(new, "Move them to this computer?" to "y")
        match(phone, command, Decision(replaces = place)) {
            assertEquals("Office PC", it.moves)
            assertNull(it.joins)
        }
        command.ends()
        new.account().let {
            assertEquals("attached", it.text("state"))
            assertFalse(it.yes("runs_elsewhere"))
            assertEquals(2, it.number("epoch"))
        }
        assertEquals(listOf("New PC"), phone.state.list.hosts.map { it.record.name })
        assertEquals(3, installations())
        assertEquals(listOf("restored"), new.holds())
        assertEquals(emptyList(), here.runsOf(waits))
        // The new computer keeps the tool that is connected there, so nobody has to connect one.
        assertEquals("[]", new.read("restore.checklist")["ai_tools"].toString())
        new.change("restore.start_here", "confirmed" to true)
        works(here, waits)

        // The old one comes back, and starts nothing.
        pc.start()
        later("the old computer to stand back") { pc.holds() == listOf("elsewhere") }
        assertTrue(pc.account().yes("runs_elsewhere"))
        val waitsHere = pc.isOnHold(company, "elsewhere")
        works(here, here.give("Ada", "At the new one"))
        assertEquals(listOf("Acme"), phone.opens(new).companies().map { it.name })
        agree(office, phone, new)

        // "Run them here again" on the old one, as when the new one broke. Then the new one stands back.
        AccountData(office.account, pc).letIn(pc.computer)
        pc.account().let {
            assertEquals("attached", it.text("state"))
            assertFalse(it.yes("runs_elsewhere"))
            assertEquals(3, it.number("epoch"))
        }
        assertEquals(emptyList(), pc.holds())
        works(company, waitsHere)
        later("the new computer to stand back") { new.holds() == listOf("elsewhere") }
        new.isOnHold(here, "elsewhere")
        assertEquals(listOf("Office PC"), office.state.list.hosts.map { it.record.name })
        agree(office, phone, pc)
    }

    /**
     * A server that was killed leaves its access file, and then any program can take its address
     * (`plan/61-build-plan.md` §2). It is asked for the proof and told nothing else.
     */
    @Test
    fun step13somethingElseAtTheAddress() = world("13. Something else answers where zerohead was") {
        val pc = server("Office PC")
        pc.stop(killed = true)
        val access = Json.parseToJsonElement(Files.readString(pc.file("access.json"))).jsonObject
        for (says in listOf("wrong", "refused", "nothing")) {
            pc.tryNow()
            later("the app to find nobody there", 30.seconds) { pc.problem == Problem.NOT_RUNNING }
            ask("impostor", "server" to pc.name, "says" to says)
            // The app on the computer, which looks for its zerohead all the time.
            later("the app to say so", 30.seconds) { pc.problem == Problem.NOT_OURS }
            val said = pc.run("devices").ends(well = false)
            assertTrue("something else than your zerohead answers" in said, said)
            val heard = checkNotNull(ask("heard", "server" to pc.name)["heard"]).jsonArray.map { it.jsonPrimitive.content }
            val methods = heard.filter { it.startsWith("{") }.map { Json.parseToJsonElement(it).jsonObject.text("method") }
            assertEquals(setOf<String?>("auth.challenge"), methods.toSet(), says)
            for (secret in listOf("token", "proof_key")) assertFalse(heard.any { checkNotNull(access.text(secret)) in it }, "$says: $secret")
        }
        pc.start()
        assertEquals("none", pc.state())
    }

    /** Each has its app and its agents, and both are always at work. */
    @Test
    fun step14twoComputersWithAgents() = world("14. Two computers that both run agents open each other, and one is removed") {
        val pc = server("Office PC")
        val acme = pc.company("Acme")
        val laptop = server("Laptop")
        val side = laptop.company("Side business")
        val office = device("Office PC", "linux", pc)
        signUp(office)
        assertNull(office.account.addThisComputer())
        // The other one comes with its zerohead in one step.
        val app = device("Laptop", "windows", laptop)
        val joiner = signIn(app, withComputer = true)
        open(office, joiner)
        assertTrue(office.approver.state.value!!.run { newDevice && runsAgents && oneMore })
        match(office, joiner)
        eventually("the laptop to be in") { app.account.member != null && app.account.stage !is Stage.Entering }
        later("its zerohead to be in", 20.seconds) { laptop.state() == "attached" }
        assertEquals(2, installations())
        agree(office, app, pc, laptop)
        assertEquals(setOf("Office PC", "Laptop"), app.state.installations.filter { it.runsAgents }.map { it.name }.toSet())

        // Work that is going on both, and that has to be the same run at the end.
        suspend fun CompanyApi.goesOn(task: Task) = runsOf(task).map { it.id to it.status }
        val door = acme.give("Hal", "Watch the door")
        val gate = side.give("Hal", "Watch the gate")
        for ((company, task) in listOf(acme to door, side to gate)) later("“${task.title}” to begin") { company.runsOf(task).any { it.status == "running" } }
        val atTheDoor = acme.goesOn(door)
        val atTheGate = side.goesOn(gate)
        assertEquals(listOf("running", "running"), (atTheDoor + atTheGate).map { it.second })

        // Each sees and uses the other's companies, and nothing stops for it.
        suspend fun Device.uses(there: LiveServer, company: CompanyApi, called: String) {
            val computer = opens(there)
            assertEquals(listOf(called), computer.companies().map { it.name }, "$name at ${there.name}")
            val task = computer.company(company.id).give("Ada", "Asked by $name")
            works(computer.company(company.id), task)
            assertTrue(company.tasks.list().any { it.id == task.id }, there.name)
        }
        app.uses(pc, acme, "Acme")
        office.uses(laptop, side, "Side business")
        office.uses(pc, acme, "Acme")
        app.uses(laptop, side, "Side business")
        assertEquals(listOf(emptyList<String>(), emptyList()), listOf(pc.holds(), laptop.holds()))
        assertEquals(atTheDoor to atTheGate, acme.goesOn(door) to side.goesOn(gate))

        // One is removed while it has the other one open.
        app.opens(pc)
        val connection = assertIs<Stage.Open>(app.account.stage).api.rpc
        office.member.remove(setOf(app.id), setOf(laptop.computerId()), stopAgents = true)
        later("the laptop to hear of it") { laptop.state() == "removed" }
        later("the work there to end") { side.runsOf(gate).none { it.status == "running" } }
        laptop.isOnHold(side, "removed")
        withTimeout(60.seconds) { connection.state.first { it is ConnectionState.Blocked } }
        agree(office, pc)
        assertEquals(1, installations())
        assertEquals(listOf("Office PC"), office.state.installations.map { it.name })

        // The other never notices, and what is on the removed one is still there.
        assertEquals("attached", pc.state())
        assertEquals(emptyList(), pc.holds())
        assertEquals(atTheDoor, acme.goesOn(door))
        office.uses(pc, acme, "Acme")
        assertEquals(listOf("Side business"), laptop.computer.companies().map { it.name })
    }

    /** Whoever used a computer before there were lists goes on, until somebody at the computer says no. */
    @Test
    fun step15theOldWay() = world("15. A browser and a phone from before, and a no to each of them") {
        val pc = linkedBefore("Studio Mac")
        pc.company("Acme")
        val browser = paired("Old browser", pc)
        assertIs<ConnectionState.Connected>(opens(browser))
        val phone = signedInBefore(MemoryPlatform(service, deviceName = "Old phone"), pc)
        val (_, said) = beginsTheList(pc)
        pc.online()
        suspend fun fromBefore() = pc.account().all("devices_from_before").associate { it.text("name") to checkNotNull(it.text("connect_device_id")) }
        val ids = fromBefore()
        assertEquals(setOf<String?>("Old browser", "Old phone"), ids.keys)
        for ((name, id) in ids) for (words in listOf(said, pc.run("devices").ends())) assertTrue(name!! in words && "zerohead connect refuse $id" in words, words)
        for (old in listOf(browser, phone)) assertIs<ConnectionState.Connected>(opens(old))

        // They go on when the commands have given up their own place too.
        val tablet = device("Tablet")
        approveCommand(pc) { signIn(tablet) }
        eventually("the tablet to be in") { tablet.account.member != null && tablet.account.stage !is Stage.Entering }
        agree(tablet, pc)
        for (old in listOf(browser, phone)) assertIs<ConnectionState.Connected>(opens(old))
        assertEquals(ids, fromBefore())

        // No to the browser, in the words of the command, while it is open.
        val rpc = client(browser)
        val connection = rpc.start(scope)
        withTimeout(30.seconds) { rpc.state.first { it is ConnectionState.Connected } }
        pc.run("connect", "refuse", checkNotNull(ids["Old browser"])).ends()
        withTimeout(30.seconds) { rpc.state.first { it is ConnectionState.Blocked } }
        assertEquals(Problem.REFUSED, assertIs<ConnectionState.Blocked>(rpc.state.value).problem)
        connection.cancelAndJoin()
        for (restarted in listOf(false, true)) {
            if (restarted) {
                pc.stop()
                pc.start()
                pc.online()
            }
            assertEquals(Problem.REFUSED, turnedAway(browser, pc.computerId()), "restarted: $restarted")
            assertIs<ConnectionState.Connected>(opens(phone), "restarted: $restarted")
            assertEquals(setOf<String?>("Old phone"), fromBefore().keys)
        }

        // No to the phone too. Then the computer signs out and in, and has another key and place at Connect. The
        // phone may ask for that one as well, so only the computer keeps it out.
        pc.change("connect.refuse", "connect_device_id" to ids["Old phone"])
        assertEquals(Problem.REFUSED, turnedAway(phone, pc.computerId()))
        val place = pc.computerId()
        signsOutAndIn(pc, tablet)
        assertNotEquals(place, pc.computerId())
        assertEquals(emptyMap(), fromBefore())
        for (restarted in listOf(false, true)) {
            if (restarted) {
                pc.stop()
                pc.start()
                pc.online()
            }
            assertEquals(Problem.REFUSED, turnedAway(phone, pc.computerId()), "restarted: $restarted")
            assertIs<ConnectionState.Blocked>(opens(browser), "restarted: $restarted")
        }
        assertEquals(listOf("Acme"), tablet.opens(pc).companies().map { it.name })
    }

    private suspend fun World.signsOutAndIn(pc: LiveServer, approves: Device) {
        pc.run("sign-out", "--let-them-work").ends()
        assertEquals("none", pc.state())
        val command = signInCommand(pc)
        match(approves, command)
        command.ends()
        agree(approves, pc)
        pc.online()
    }

    /** Nobody would think of them when the computer signs in again, so signing out ends their place for good. */
    @Test
    fun step15bTheOldWayEndsWithSigningOut() = world("15b. A phone from before is out after the computer signed out, without a no") {
        val pc = linkedBefore("Studio Mac")
        val company = pc.company("Acme")
        val phone = signedInBefore(MemoryPlatform(service, deviceName = "Old phone"), pc)
        beginsTheList(pc)
        val tablet = device("Tablet")
        approveCommand(pc) { signIn(tablet) }
        eventually("the tablet to be in") { tablet.account.member != null && tablet.account.stage !is Stage.Entering }
        agree(tablet, pc)
        pc.online()
        assertIs<ConnectionState.Connected>(opens(phone))
        signsOutAndIn(pc, tablet)
        assertEquals(emptyList(), pc.account().all("devices_from_before"))
        assertFalse("Old phone" in pc.run("devices").ends())
        assertTrue(turnedAway(phone, pc.computerId()) in setOf(Problem.BEHIND, Problem.NOT_APPROVED, Problem.REFUSED))
        works(company, company.give("Ada", "Lock the drawer"))
    }

    /**
     * A phone from before has nothing but the session it signed in with, and Connect does not know which one is
     * its own. So removing another device signs it out (PROTOCOL.md §18.1). A browser that was paired with a
     * code has a credential of its own and stays.
     */
    @Test
    fun step15cRemovingAnotherDeviceSignsOutTheOldPhone() = world("15c. A phone from before signs in again after another device was removed") {
        val pc = linkedBefore("Studio Mac")
        pc.company("Acme")
        val browser = paired("Old browser", pc)
        assertIs<ConnectionState.Connected>(opens(browser))
        val phone = phoneFromBefore("Old phone", pc)
        assertIs<ConnectionState.Connected>(phone.account.settled())
        beginsTheList(pc)
        val tablet = device("Tablet")
        approveCommand(pc) { signIn(tablet) }
        eventually("the tablet to be in") { tablet.account.member != null && tablet.account.stage !is Stage.Entering }
        val laptop = device("Laptop", "windows")
        approve(tablet, laptop)
        agree(tablet, pc)
        pc.online()
        suspend fun fromBefore() = atConnect().all("devices").filter { it.number("from_before") == 1L }.map { it.text("name").orEmpty() }.toSet()
        assertEquals(setOf("Old browser", "Old phone"), fromBefore())
        phone.restart()
        assertIs<ConnectionState.Connected>(phone.account.settled(), "before anything was removed")
        val kept = phone.platform.run { listOf(secrets.get(Account.SIGN_IN), secrets.get(ConnectService.PIN_PREFIX + pc.computerId()), deviceKeys.loadOrCreate().publicKey.toBase64Url()) }
        assertFalse(null in kept)
        suspend fun hasEverything() = assertEquals(kept, phone.platform.run { listOf(secrets.get(Account.SIGN_IN), secrets.get(ConnectService.PIN_PREFIX + pc.computerId()), deviceKeys.loadOrCreate().publicKey.toBase64Url()) })

        tablet.member.remove(setOf(laptop.id))
        agree(tablet, pc)
        // What is open stays open, and the next time the phone says what to do.
        assertEquals(listOf("Acme"), assertIs<Stage.Open>(phone.account.stage).api.companies().map { it.name })
        for (time in 1..2) {
            phone.restart()
            assertEquals(Problem.SIGNED_OUT, assertIs<ConnectionState.Blocked>(phone.account.settled(), "time $time").problem)
            hasEverything()
        }
        assertIs<ConnectionState.Connected>(opens(browser), "the browser has a credential of its own")
        assertEquals(setOf("Old browser", "Old phone"), fromBefore())
        assertEquals(setOf<String?>("Old browser", "Old phone"), pc.account().all("devices_from_before").map { it.text("name") }.toSet())

        // Signing in again forgets nothing. Without an approval the phone goes back to what it had, and that works.
        phone.account.signInAgain()
        assertEquals(Stage.SignedOut, phone.account.stage)
        hasEverything()
        signIn(phone)
        phone.account.stopEntering()
        assertIs<ConnectionState.Connected>(phone.account.settled(), "signed in again")

        // With one it is in the list, and nothing is left from before.
        phone.account.joinTheList()
        val joiner = phone.joiner()
        joiner.until(JoinStep.WAITING)
        open(tablet, joiner)
        match(tablet, joiner)
        eventually("the phone to be in") { phone.account.member != null && phone.account.stage is Stage.Open }
        assertIs<ConnectionState.Connected>(phone.account.settled())
        agree(tablet, phone, pc)
        assertNull(phone.platform.secrets.get(Account.SIGN_IN))
        assertEquals(setOf("Old browser"), fromBefore())
        assertIs<ConnectionState.Connected>(opens(browser), "after the phone is in the list")
    }

    private companion object {
        /** For one step. Most take a few seconds. */
        val LIMIT = 4.minutes
        const val WRONG_DATE = "The date on this device is wrong. Set it right and try again."
    }
}
