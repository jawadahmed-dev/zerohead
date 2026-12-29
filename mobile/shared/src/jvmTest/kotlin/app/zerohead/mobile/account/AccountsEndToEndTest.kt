package app.zerohead.mobile.account

import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.connect.ConnectService
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.connect.SignIn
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
import app.zerohead.mobile.rpc.start
import app.zerohead.mobile.trust.Hex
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
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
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

    /** The app on one device, with what it keeps. */
    private class Device(val name: String, val platform: MemoryPlatform, var account: Account) {
        val member: Member get() = assertNotNull(account.member, "$name is not in the list: ${account.stage}")
        val state: MemberState get() = member.state.value
        val id: Hex get() = state.saved.keyId
        val approver: Approver get() = assertNotNull(account.approver)
    }

    private inner class World(val scope: CoroutineScope, private val backstage: Backstage, private val service: String) {
        var email = "jo-${UUID.randomUUID()}@interop.test"
        var password: String = UUID.randomUUID().toString()
        private val servers = mutableListOf<LiveServer>()

        suspend fun ask(what: String, vararg fields: Pair<String, Any?>) = backstage.ask(what, *fields)

        /** Shown in the log of the run, for whoever wonders how something went. */
        suspend fun say(words: String) {
            ask("said", "words" to words)
        }

        suspend fun server(name: String): LiveServer {
            val made = ask("server", "server" to name)
            return LiveServer(name, backstage, Path.of(checkNotNull(made.text("home"))), checkNotNull(made.text("agent")), scope).also { servers += it }
        }

        fun device(name: String, system: String = "android", beside: LiveServer? = null): Device {
            val platform = MemoryPlatform(service, deviceName = name, system = system, beside = beside)
            return Device(name, platform, app(platform))
        }

        // More often than the app itself asks, and under the service's limit of 240 a minute.
        private fun app(platform: MemoryPlatform) = Account(platform, scope, pace = 400.milliseconds)

        /** The app is closed and started again, with what it keeps. */
        suspend fun Device.restart() {
            account = app(platform)
            account.start()
        }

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

        fun Device.joiner(): Joiner = assertIs<EnterStep.Approve>(account.entering().step.value).joiner.also { scope.launch { it.run() } }

        /** Signs in on [new], up to where it waits for somebody. [withComputer]: the zerohead beside it comes too. */
        suspend fun signIn(new: Device, withComputer: Boolean = false): Joiner {
            new.account.start()
            new.account.signIn(email, password)
            if (withComputer) new.account.entering().run {
                this.withComputer = true
                askAgain()
            }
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
        suspend fun match(on: Device, command: LiveCommand, decision: Decision = Decision(), look: (RequestState) -> Unit = {}) {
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

        /** What such a one gets when it opens its computer. */
        suspend fun opens(old: Pair<MemoryPlatform, SignIn>): ConnectionState {
            val rpc = RpcClient { ConnectService(old.first).openChannel(old.second, checkNotNull(old.second.computer).id) }
            val connection = rpc.start(scope)
            return withTimeout(30.seconds) { rpc.state.first { it is ConnectionState.Connected || it is ConnectionState.Blocked } }.also { connection.cancelAndJoin() }
        }

        fun close() = servers.forEach { it.close() }
    }

    private fun world(name: String, test: suspend World.() -> Unit) {
        assumeTrue("nobody started a service and computers", stage != null)
        runBlocking {
            val service = checkNotNull(checkNotNull(stage).ask("begin", "name" to name).text("service"))
            val scope = CoroutineScope(coroutineContext + Job())
            val world = World(scope, stage, service)
            val error = try {
                withTimeout(6.minutes) { world.test() }
                null
            } catch (error: Throwable) {
                error
            }
            world.close()
            stage.ask("end", "error" to error?.stackTraceToString())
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

        // A phone with only the password goes on as before, and begins no list.
        val phone = device("Pixel 9")
        phone.account.start()
        phone.account.signIn(email, password)
        assertNull(phone.account.member)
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

        // The same computer, now in the list. The old browser goes on, and is shown.
        val status = pc.account()
        assertEquals("attached", status.text("state"))
        for (same in listOf("account_id", "computer_id", "server_id", "host_key")) assertEquals(before.text(same), status.text(same), same)
        assertEquals(listOf("Old browser"), status.all("devices_from_before").map { it.text("name") })
        assertFalse(status.yes("commands_may_approve"))
        assertEquals(1, installations())
        agree(app, pc)
        pc.online()
        assertIs<ConnectionState.Connected>(opens(browser))
        works(company, company.give("Ada", "Sort the letters"))

        // The ways from before are over: no code, and no device with nothing but the password.
        assertFailsWith<ApiError> { pc.change("connect.pair_start") }
        val old = ConnectService(MemoryPlatform(app.account.connect.address))
        assertEquals("approval_needed", assertFailsWith<ServiceError> { old.registerDevice(old.signIn(email, password).token) }.code)

        // Turned away at the computer, the browser is out for good.
        pc.change("connect.refuse", "connect_device_id" to status.all("devices_from_before").single().text("connect_device_id"))
        assertEquals(Problem.REFUSED, assertIs<ConnectionState.Blocked>(opens(browser)).problem)
        assertEquals(emptyList(), pc.account().all("devices_from_before"))
    }

    /** What the owner does with the computer and the phone he has (`plan/61` §10, stage A7). */
    @Test
    fun step04bTheOwnersComputerAndPhone() = world("4b. The same with the commands, and the phone that was paired with a code") {
        val pc = linkedBefore("Studio Mac")
        pc.company("Acme")
        val browser = paired("Old browser", pc)
        val phone = device("Pixel 9")
        phone.account.start()
        phone.account.pair(checkNotNull(pc.change("connect.pair_start").jsonObject.text("code")))
        assertIs<ConnectionState.Connected>(phone.account.settled())
        assertTrue("There is only one version" in pc.run("devices", "choose").ends())

        val command = signInCommand(pc)
        command.hear("The digits: ")
        command.say(digits("confirm"))
        assertTrue("Studio Mac" in command.hear("Are they all yours?"))
        command.say("y")
        command.hear("nobody can send it to you.")
        val code = command.hear("Type its last five characters:").trim()
        assertTrue(code.matches(Regex("([0-9A-Z]{5}-){5}[0-9A-Z]{5}")), code)
        secret(code)
        command.say(code.takeLast(5))
        val said = command.ends()
        assertTrue("This computer is signed in to $email." in said, said)
        assertTrue("Old browser" in said, said)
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
        val approve = pc.run("devices", "approve", "--may-approve")
        approve.hear("Sign in on it now.")
        phone.account.joinTheList()
        assertEquals(Stage.SignedOut, phone.account.stage)
        phone.account.signIn(email, password)
        val joiner = phone.joiner()
        joiner.until(JoinStep.WAITING)
        approve.hear("Did you just start that?")
        approve.say("y")
        assertTrue("It is Pixel 9 (android)." in approve.hear("Is it "))
        val number = approve.hear("?").filter(Char::isDigit)
        joiner.until(JoinStep.COMPARE)
        assertEquals(number, joiner.state.value.number)
        approve.say("y")
        joiner.theyMatch()
        val end = approve.ends()
        assertTrue("It is in." in end && "cannot approve devices any more" in end, end)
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
