package app.zerohead.mobile.account

import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.ConnectDevice
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.connect.ConnectService
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.CompanyApi
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.Problem
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.rpc.start
import app.zerohead.mobile.trust.Hex
import app.zerohead.mobile.trust.keyId
import java.nio.file.Path
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue

/** For one step. Most take a few seconds. */
private val STEP_LIMIT = 4.minutes

/** The app on one device, with what it keeps. It runs in [life], which ends when the app is closed. */
internal class LiveDevice(val name: String, val platform: MemoryPlatform, private val scope: CoroutineScope) {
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

internal class LiveWorld(val scope: CoroutineScope, private val backstage: Backstage, val service: String) {
    var email = "jo-${UUID.randomUUID()}@interop.test"
    var password: String = UUID.randomUUID().toString()
    private val servers = mutableListOf<LiveServer>()
    val devices = mutableListOf<LiveDevice>()

    suspend fun ask(what: String, vararg fields: Pair<String, Any?>) = backstage.ask(what, *fields)

    /** Shown in the log of the run, for whoever wonders how something went. */
    suspend fun say(words: String) {
        ask("said", "words" to words)
    }

    suspend fun server(name: String, linkedBefore: Boolean = false): LiveServer {
        val made = if (linkedBefore) ask("server", "server" to name, "email" to email, "password" to password)
        else ask("server", "server" to name)
        return LiveServer(name, backstage, Path.of(checkNotNull(made.text("home"))), checkNotNull(made.text("agent")), scope).also { servers += it }
    }

    /** The zerohead on a computer that has a service of its own (`interop-homes.ts`). It may come later, and go. */
    fun zeroheadAt(name: String, home: Path, agent: String) = LiveServer(name, backstage, home, agent, scope).also { servers += it }

    fun device(name: String, system: String = "android", beside: LiveServer? = null) =
        LiveDevice(name, MemoryPlatform(service, deviceName = name, system = system, beside = beside), scope).also { devices += it }

    suspend fun digits(what: String): String = checkNotNull(ask("digits", "email" to email, "what" to what).text("digits"))

    /** What the service has of the account. */
    suspend fun atConnect() = ask("account", "email" to email)
    suspend fun installations(): Long? = (atConnect()["head"] as? JsonObject)?.number("installations")

    suspend fun secret(code: String) {
        for (words in listOf(code, code.replace("-", ""))) ask("secret", "words" to words)
    }

    /** Makes the account on [on], and gives the recovery code that it shows. */
    suspend fun signUp(on: LiveDevice): String {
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

    fun LiveDevice.joiner(): Joiner = assertIs<EnterStep.Approve>(account.entering().step.value).joiner.also { life.launch { it.run() } }

    /** Signs in on [new], up to where it waits for somebody. [withComputer]: the zerohead beside it comes too. */
    suspend fun signIn(new: LiveDevice, withComputer: Boolean = false): Joiner {
        if (new.account.stage == Stage.Starting) new.account.start()
        new.account.bringsComputer = { withComputer }
        new.account.signIn(email, password)
        return new.joiner().also { it.until(JoinStep.WAITING) }
    }

    /** [on] looks at the request of [joiner], until both screens show the number. */
    suspend fun open(on: LiveDevice, joiner: Joiner) {
        on.account.look(on.member)
        on.account.openRequest()
        joiner.until(JoinStep.COMPARE)
        on.account.request(RequestStep.COMPARE)
        assertEquals(joiner.state.value.number, on.approver.state.value?.number)
    }

    suspend fun match(on: LiveDevice, joiner: Joiner, decision: Decision = Decision()) {
        joiner.theyMatch()
        on.approver.theyMatch(decision)
        on.account.request(RequestStep.DONE)
        on.approver.close()
    }

    suspend fun approve(on: LiveDevice, new: LiveDevice, decision: Decision = Decision()) {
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
    suspend fun match(on: LiveDevice, command: LiveCommand, decision: Decision = Decision(), look: (RequestState) -> Unit = { }) {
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
            is LiveDevice -> {
                one.member.sync()
                assertEquals(head, one.state.list.head, one.name)
            }
            is LiveServer -> later("${one.name} to hear of the newest entry") { one.account().text("head") == head }
            else -> error("nobody")
        }
    }

    /** Opens a computer through the relay, and gives it. */
    suspend fun LiveDevice.opens(server: LiveServer): Computer {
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
        val platform = MemoryPlatform(service, deviceName = name)
        return platform to oldSignIn(platform, with.name)
    }

    private suspend fun oldSignIn(platform: MemoryPlatform, computer: String): SignIn {
        val key = platform.deviceKeys.loadOrCreate().publicKey.toBase64Url()
        val record = ask("before", "name" to platform.deviceName, "email" to email, "key" to key)
        return SignIn(
            checkNotNull(record.text("token")),
            device = ConnectDevice(checkNotNull(record.text("id")), platform.deviceName, key),
            computer = ConnectComputer(checkNotNull(record.text("computer_id")), computer, online = true),
        )
    }

    suspend fun openPairedPhone(phone: LiveDevice, computer: String) {
        phone.platform.save(Account.SIGN_IN, oldSignIn(phone.platform, computer))
        phone.account.start()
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
    suspend fun phoneFromBefore(name: String, computer: LiveServer): LiveDevice = device(name).also { phone ->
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

/** One step, named [name] in the log. [stage] is null when nobody started a service and computers. */
internal fun live(stage: Backstage?, name: String, test: suspend LiveWorld.() -> Unit) {
    assumeTrue("nobody started a service and computers", stage != null)
    runBlocking {
        val service = checkNotNull(checkNotNull(stage).ask("begin", "name" to name).text("service"))
        val scope = CoroutineScope(coroutineContext + Job())
        val world = LiveWorld(scope, stage, service)
        val began = TimeSource.Monotonic.markNow()
        val error = try {
            withTimeout(STEP_LIMIT) { world.test() }
            null
        } catch (error: Throwable) {
            if (began.elapsedNow() < STEP_LIMIT) error else AssertionError("“$name” took longer than $STEP_LIMIT", error)
        }
        stage.ask("end", "error" to error?.stackTraceToString(), "devices" to world.devices.map { it.toString() })
        world.close()
        scope.coroutineContext[Job]!!.cancelAndJoin()
        if (error != null) throw error
    }
}
