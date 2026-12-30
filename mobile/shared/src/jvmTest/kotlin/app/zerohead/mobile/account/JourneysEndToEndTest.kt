@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.account

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.CompanyApi
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.data.agents
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.runs
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.desktop.CarriedServer
import app.zerohead.mobile.desktop.Commands
import app.zerohead.mobile.desktop.Desk
import app.zerohead.mobile.desktop.DesktopApp
import app.zerohead.mobile.desktop.DesktopBackground
import app.zerohead.mobile.desktop.DesktopPlatform
import app.zerohead.mobile.desktop.DesktopState
import app.zerohead.mobile.desktop.GivenFiles
import app.zerohead.mobile.desktop.Keys
import app.zerohead.mobile.desktop.LocalFinder
import app.zerohead.mobile.desktop.Os
import app.zerohead.mobile.desktop.Programs
import app.zerohead.mobile.desktop.SignedIn
import app.zerohead.mobile.desktop.privateFolder
import app.zerohead.mobile.desktop.scrollLast
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.removal.AppPlace
import app.zerohead.mobile.removal.AppRecord
import app.zerohead.mobile.removal.DesktopComputer
import app.zerohead.mobile.removal.Runner
import app.zerohead.mobile.removal.Said
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.data.ChosenFile
import app.zerohead.mobile.screens.data.ThisComputer
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.FixMethodOrder
import org.junit.runners.MethodSorters

private const val HELLO = "Hello from the fake agent."

/**
 * The whole way of a person, once through, with everything being the real one: the window of the desktop
 * app with what is packed with it, zerohead as a background service of this user, the zerohead that was
 * released before there were accounts, and the Connect service. Only the agent stands in, and the
 * system's dialogs are answered here. Skipped unless `pnpm --dir connect interop:accounts journey`
 * started everything.
 *
 * A person reads and presses, so a journey goes by the words on the screen. What only a computer or the
 * service knows is asked there.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class JourneysEndToEndTest {
    private val stage = System.getenv("ZEROHEAD_LIVE_STAGE")?.let(::Backstage)

    /** A computer, with the folder in which the app keeps its own things while it is closed. */
    private class Pc(val name: String, world: LiveWorld, made: JsonObject) {
        private fun JsonObject.path(name: String) = Path.of(checkNotNull(text(name)))
        val user = made.path("user")
        val home = made.path("home")
        val packed = made.path("packed")
        val agent = checkNotNull(made.text("agent"))

        /** The version of everything that is new. */
        val next = checkNotNull(made.text("next"))
        val folder = privateFolder(user.resolve(".config/zerohead-trial"))
        val approval = "the one for $name"

        /** The app's own file, for the service that looks whether the app is still there. */
        val image: Path = Files.createFile(user.resolve("zerohead.AppImage"))

        /** As the app reaches it, for what a test looks up. Only once there is one. */
        val server by lazy { world.zeroheadAt(name, home, agent) }
    }

    /** The app's own platform, for a service on this computer. */
    private class AtService(base: Platform, override val serviceUrl: String, override val deviceName: String) : Platform by base

    /** The system asks where to save and what to open. Everything else is the app's own. */
    private class Answers(private val real: DesktopComputer, private val file: Path?) : ThisComputer by real {
        override suspend fun target(place: String, name: String): ChosenFile? = file?.let { real.chosenFile(place, it) }
        override suspend fun source(place: String): ChosenFile? = file?.let { real.chosenFile(place, it) }
    }

    private class Window(val pc: Pc, val gate: SignedIn, val state: DesktopState) {
        /** Where the app runs. */
        lateinit var scope: CoroutineScope

        /** The app was told to end. */
        var quit = false
        val account: Account get() = checkNotNull(gate.owner).account

        /** What the app does every minute. */
        fun looks() {
            val account = account
            val member = checkNotNull(account.member)
            scope.launch { val _ = runCatching { account.look(member) } }
        }
    }

    private inner class Journey(val world: LiveWorld) {
        /** While no window is open. */
        fun <T> does(work: suspend LiveWorld.() -> T): T = runBlocking { world.scope.async { world.work() }.await() }

        fun pc(name: String) = does { Pc(name, this, ask("home", "server" to name)) }

        /** The desktop app on [pc] is opened, and closed after [test]. */
        fun opens(pc: Pc, file: Path? = null, test: TestPhone.(Window) -> Unit) {
            System.setProperty("compose.application.resources.dir", pc.packed.toString())
            suspend fun said(command: List<String>) = world.ask("zerohead", "server" to pc.name, "program" to command.first(), "args" to command.drop(1))
            DesktopPlatform(pc.folder, pc.next).use { own ->
                val platform = AtService(own, world.service, pc.name)
                lateinit var window: Window
                val removes = Runner { command, _ -> said(command).let { Said(checkNotNull(it.number("code")).toInt(), it.text("out").orEmpty()) } }
                val computer = DesktopComputer(own, removes, Os.LINUX) { window.quit = true }
                val desk = Desk(Keys(mac = false), GivenFiles(), platform.settings, computer = Answers(computer, file))
                val state = DesktopState(LocalFinder(pc.home, Os.LINUX, Programs.Real), platform.settings)
                val installs = Commands { command, _ -> said(command).let { Commands.Printed(checkNotNull(it.number("code")).toInt(), it.text("out").orEmpty()) } }
                // `AppRecord.find` knows an app only where an installer put it. This one is a file that stays.
                val gate = SignedIn(platform, state, CarriedServer(pc.packed.resolve("zerohead"), Os.LINUX, installs) { error("nobody opens $it") }, onSetUp = { AppRecord.write(pc.home, AppPlace(1, "appimage", pc.image.toString())) })
                window = Window(pc, gate, state)
                runDesktopComposeUiTest(1100, 800) {
                    val phone = TestPhone(this, TableComputer(emptyMap()), 1f, 1100, finger = 28)
                    setContent {
                        phone.backs = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
                        val here = rememberCoroutineScope()
                        SideEffect { window.scope = here }
                        DesktopBackground(desk, state, gate)
                        CompositionLocalProvider(LocalDensity provides Density(1f)) { DesktopApp(platform, desk, state, gate, Dispatchers.Unconfined) }
                    }
                    try {
                        phone.test(window)
                    } catch (problem: Throwable) {
                        // The end of the window may fail too, and would hide this one.
                        runBlocking { world.say("in the window of ${pc.name}: ${problem.message}") }
                        throw problem
                    }
                }
            }
        }

        // What a person reads and presses

        fun TestPhone.comes(what: String, within: Duration = 60.seconds, test: () -> Boolean) = try {
            ui.waitUntil(what, within.inWholeMilliseconds, test)
        } catch (_: ComposeTimeoutException) {
            // Says what is on the screen instead.
            waitFor("$what, for $within,", test)
        }

        fun TestPhone.shows(text: String, within: Duration = 60.seconds) = comes("“$text”", within) { has(text) }

        fun TestPhone.soon(name: String, within: Duration = 60.seconds) {
            comes("“$name” to press", within) { presses(name) && enabled(name) }
            press(name)
        }

        /** Something outside the window, which goes on meanwhile. */
        fun <T> TestPhone.meanwhile(what: String, work: suspend LiveWorld.() -> T): T {
            val asked = world.scope.async { world.work() }
            comes(what, 2.minutes) { asked.isCompleted }
            return runBlocking { asked.await() }
        }

        /** The approval password of this computer, before it signs anything. */
        fun TestPhone.confirms(at: Window) {
            shows("Type the approval password of this computer.")
            type("Approval password", at.pc.approval)
            soon("Confirm")
        }

        fun TestPhone.choosesApproval(at: Window) {
            shows("zerohead asks for it before it lets another device in.")
            soon("Go on")
            shows("Once more")
            type("Approval password", at.pc.approval)
            type("Once more", at.pc.approval)
            soon("Use this one")
        }

        fun TestPhone.typesDigits() {
            shows("Type the 6 digits")
            type("The 6 digits", meanwhile("the email") { digits("confirm") })
            soon("Go on")
        }

        fun TestPhone.savesCode(at: Window) {
            shows("Save your recovery code")
            val code = checkNotNull(at.account.newCode)
            meanwhile("the code to be noted") { secret(code) }
            soon("I have saved it")
        }

        fun TestPhone.signsUp(at: Window) {
            shows("Create your account")
            picture("journey-welcome")
            type("Email", world.email)
            type("Password", world.password)
            soon("Create account")
            typesDigits()
            choosesApproval(at)
            savesCode(at)
        }

        fun TestPhone.signsIn() {
            soon("I have one")
            type("Email", world.email)
            type("Password", world.password)
            soon("Sign in")
        }

        /** With the zerohead that the app carries. */
        fun TestPhone.setsUp(at: Window) {
            soon("Set up zerohead here")
            confirms(at)
            comes("this computer to be set up", 2.minutes) { at.gate.step == null }
            assertNull(at.gate.trouble)
        }

        /** The tool, the company and the bot, until it has said its first words. */
        fun TestPhone.startsWithABot() {
            shows("Start with one bot")
            soon("Open Agent tools")
            soon("Connect Claude Code")
            comes("Claude Code to be connected") { presses("Disconnect Claude Code") }
            soon("Back to your first bot")
            shows("Start with one bot")
            type("Bot’s name", "Ada")
            type("What should it help with?", "The shop")
            type("Company name", "Acme")
            soon("Start chatting")
            shows("Message Ada")
            shows(HELLO)
            picture("journey-first-answer")
        }

        fun TestPhone.writes(at: Window, words: String) {
            val before = meanwhile("the answers so far") { at.pc.server.answers() }
            type("Message Ada", words)
            soon("Send")
            meanwhile("an answer to “$words”") { later("an answer to “$words”", 60.seconds) { at.pc.server.answers() == before + 1 } }
        }

        /** The first one is in the sidebar. A chat has its own beside it. */
        fun TestPhone.opensSettings() {
            pressFirst("Settings")
            shows("Theme, run limits")
        }

        fun TestPhone.opensAda() {
            comes("Ada in the sidebar") { ui.onAllNodes(ada).fetchSemanticsNodes().isNotEmpty() }
            ui.onAllNodes(ada).onFirst().performSemanticsAction(SemanticsActions.OnClick)
            ui.waitForIdle()
            shows("Message Ada")
        }

        // By the beginning of her name: the rest changes while her chats are still being read.
        private val ada = SemanticsMatcher("Ada's row") { node ->
            SemanticsActions.OnClick in node.config && node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("Ada, ") }
        }

        /** [phone] signs in, and the person lets it in here. */
        fun TestPhone.letsIn(at: Window, phone: LiveDevice, mayApprove: Boolean = false, asks: suspend LiveWorld.() -> Joiner = { signIn(phone) }) {
            val joiner = meanwhile("${phone.name} to ask") { asks() }
            at.looks()
            soon("Look at it")
            shows("New sign-in: ${phone.name}")
            comes("the number on ${phone.name}") { joiner.state.value.step == JoinStep.COMPARE }
            assertEquals(joiner.state.value.number, at.account.approver?.state?.value?.number)
            if (mayApprove) press("This device may approve others")
            meanwhile("They match on ${phone.name}") { joiner.theyMatch() }
            soon("They match")
            confirms(at)
            shows("${phone.name} is in")
            soon("Done")
            meanwhile("${phone.name} to be in") { eventually("${phone.name} to be in") { phone.account.member != null && phone.account.stage !is Stage.Entering } }
        }

        /** The person has [phone] in the hand, and lets this computer in. */
        fun TestPhone.isLetInBy(phone: LiveDevice, at: Window, decision: Decision = Decision()) {
            val asks = { (at.account.stage as? Stage.Entering)?.entering?.step?.value as? EnterStep.Approve }
            comes("this computer to ask") { asks()?.joiner?.state?.value?.step == JoinStep.WAITING }
            shows("Approve this computer")
            says(phone, decision)
        }

        /** Yes on [phone] and here, to the number that both show. */
        fun TestPhone.says(phone: LiveDevice, decision: Decision = Decision()) {
            meanwhile("${phone.name} to show the number") {
                phone.account.look(phone.member)
                phone.account.openRequest()
                phone.account.request(RequestStep.COMPARE)
            }
            soon("They match")
            meanwhile("${phone.name} to say yes") {
                phone.approver.theyMatch(decision)
                phone.account.request(RequestStep.DONE)
                phone.approver.close()
            }
        }

        // What only a computer knows

        suspend fun LiveServer.acme(): CompanyApi = computer.company(computer.companies().single { it.name == "Acme" }.id)

        suspend fun LiveServer.answers(): Int = acme().run { chats.entries(chats.open(agents.list().single { it.name == "Ada" }.id).taskId) }.entries.count { it.kind == "reply" }

        /** The agents there do a task to its end. */
        suspend fun LiveWorld.work(at: LiveServer, title: String) = at.acme().let { works(it, it.give("Ada", title)) }

        suspend fun LiveWorld.installed(pc: Pc) = ask("installed", "server" to pc.name)

        suspend fun LiveWorld.version(pc: Pc) = ask("health", "server" to pc.name).text("version")

        fun JsonObject.names(of: String): List<String>? = (this[of] as? JsonArray)?.map { it.jsonPrimitive.content }

        // From before there were accounts with a list

        /** A call of the page that the old app showed. */
        suspend fun LiveWorld.old(pc: Pc, method: String, vararg params: Pair<String, Any?>): JsonObject =
            ask("old_call", "server" to pc.name, "method" to method, "params" to of(*params)).getValue("result").jsonObject

        /**
         * Somebody has used [version] for a while: linked the old way, with a company, an agent, a routine and
         * [phone], which was paired with a code. Everything is made by the released program itself.
         */
        suspend fun LiveWorld.usedSince(version: String, pc: Pc, phone: LiveDevice): Used {
            ask("install_released", "server" to pc.name, "version" to version)
            assertEquals(version, version(pc))
            val _ = old(pc, "connect.account", "mode" to "sign_up", "name" to "Owner", "email" to email, "password" to password)
            later("the old computer to reach the relay") { old(pc, "connect.status").getValue("status").jsonObject.text("relay") == "online" }
            fun made(what: JsonObject, name: String) = checkNotNull(what.getValue(name).jsonObject.text("id"))
            val company = made(old(pc, "companies.create", "name" to "Acme"), "company")
            val works = of("command" to pc.agent, "env" to of("ZEROHEAD_FAKE_SCENARIO" to "text_only"))
            val ada = made(old(pc, "agents.create", "company_id" to company, "name" to "Ada", "title" to "Works", "adapter" to "claude_code", "adapter_config" to works), "agent")
            val task = made(old(pc, "tasks.create", "company_id" to company, "title" to "Before the update", "assignee_agent_id" to ada), "task")
            later("the task to be done by $version") { old(pc, "runs.list", "company_id" to company, "task_id" to task).all("runs").any { it.text("status") == "succeeded" } }
            // Far enough away for the update and the sign-in, or it is due while they go on. Both are right.
            val due = Instant.now().plusSeconds(240).truncatedTo(ChronoUnit.MINUTES)
            val at = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneOffset.UTC).format(due)
            val routine = made(
                old(pc, "routines.create", "company_id" to company, "title" to "Daily prices", "instructions" to "Look at the prices.", "agent_id" to ada, "schedule" to of("kind" to "daily", "at" to at), "time_zone" to "UTC"),
                "routine",
            )
            phone.account.start()
            phone.account.pair(checkNotNull(old(pc, "connect.pair_start").text("code")))
            assertIs<ConnectionState.Connected>(phone.account.settled())
            return Used(company, task, routine, due)
        }

        /** The computer is switched off and on. */
        suspend fun LiveWorld.restarts(pc: Pc) {
            ask("stop", "server" to pc.name)
            ask("start", "server" to pc.name)
            pc.server.tryNow()
        }
    }

    /** What somebody had, by its ID. */
    private class Used(val company: String, val task: String, val routine: String, val due: Instant)

    @Test
    fun journey1aNewPerson() = journey("J1. A new person, with no zerohead and no account") {
        val pc = pc("Office PC")
        opens(pc) { at ->
            meanwhile("Connect to go") { ask("service", "down" to true) }
            soon("Skip sign-up")
            shows("Set up zerohead on this computer")
            soon("Set up zerohead here")
            comes("this computer to be set up", 2.minutes) { at.gate.step == null }
            startsWithABot()
            writes(at, "What can you do?")
            assertNull(at.gate.owner)
        }
        does {
            assertEquals("none", pc.server.state())
            restarts(pc)
        }
        opens(pc) { at ->
            opensAda()
            shows(HELLO)
            meanwhile("Connect to come back") { ask("service", "down" to false) }
            opensSettings()
            soon("Account and devices")
            soon("Sign in or create an account")
            signsUp(at)
            confirms(at)
            meanwhile("this computer to be in the account") { later("attached") { pc.server.state() == "attached" } }
        }
        does {
            val there = installed(pc)
            assertTrue(there.yes("active"))
            assertEquals(listOf("zerohead"), there.names("programs"))
            assertEquals(pc.next, version(pc))
            assertEquals("attached", pc.server.state())
            assertEquals(1, installations())
            // Nobody has a window open, and the agents go on.
            work(pc.server, "While nobody looks")
            restarts(pc)
            work(pc.server, "After the computer was off")
        }
        // The app is where it was, and the phone comes along.
        val phone = does { device("Pixel 9") }
        opens(pc) { at ->
            opensAda()
            shows(HELLO)
            letsIn(at, phone)
        }
        does {
            assertEquals(listOf("Acme"), phone.opens(pc.server).companies().map { it.name })
            agree(phone, pc.server)
            assertEquals(2, installations())
        }
    }

    /** Whoever has an account and no Connect right now still gets a zerohead that works. */
    @Test
    fun journey1bConnectIsGone() = journey("J1b. The same, and Connect is gone right after the account was made") {
        val pc = pc("Office PC")
        opens(pc) { at ->
            signsUp(at)
            shows("Set up zerohead on this computer")
            meanwhile("Connect to go") { ask("service", "down" to true) }
            soon("Set up zerohead here")
            // It is set up all the same. Only the account has to wait, and the page says why.
            shows("Add this computer to your account?", 3.minutes)
            assertFalse(at.gate.trouble.isNullOrBlank())
            picture("journey-connect-is-gone")
            soon("Not now")
            startsWithABot()
            writes(at, "What can you do?")
        }
        does {
            restarts(pc)
            work(pc.server, "Without Connect")
        }
        opens(pc) { at ->
            opensAda()
            shows(HELLO)
            writes(at, "Are you still there?")
            // It is back, and the person adds the computer.
            meanwhile("Connect to come back") { ask("service", "down" to false) }
            press("Switch computer, now This computer")
            soon("Account and devices")
            soon("Add it…")
            soon("Add this computer")
            confirms(at)
            meanwhile("the computer to be in the account") { later("the computer to be in the account") { pc.server.state() == "attached" } }
            opensAda()
            shows(HELLO)
        }
        val phone = does { device("Pixel 9") }
        opens(pc) { at -> letsIn(at, phone) }
        val before = does {
            assertEquals(listOf("Acme"), phone.opens(pc.server).companies().map { it.name })
            ask("service", "down" to true)
            restarts(pc)
            pc.server.account()
        }
        // Gone once more, for a computer that is in the account.
        opens(pc) { at ->
            opensAda()
            writes(at, "And now?")
        }
        does {
            ask("service", "down" to false)
            for (kept in listOf("state", "computer_id", "list_id", "head", "email")) assertEquals(before.text(kept), pc.server.account().text(kept), kept)
            pc.server.online()
            phone.restart()
            assertEquals(listOf("Acme"), phone.opens(pc.server).companies().map { it.name })
            // The introduction, and an answer to each of the three.
            assertEquals(4, pc.server.answers())
            agree(phone, pc.server)
        }
    }

    @Test
    fun journey1cTheCommandsAddTheComputer() = journey("J1c. The commands add this computer while the app is open locally") {
        val pc = pc("Office PC")
        val phone = does { device("Pixel 9").also { signUp(it) } }
        opens(pc) { at ->
            soon("Skip sign-up")
            soon("Set up zerohead here")
            startsWithABot()
            meanwhile("the commands to add this computer") {
                val command = signInCommand(pc.server)
                match(phone, command)
                assertTrue("This computer is signed in" in command.ends())
                assertEquals("attached", pc.server.state())
                assertEquals(listOf("Acme"), phone.opens(pc.server).companies().map { it.name })
            }
            assertNull(at.gate.owner)
            writes(at, "Are you still there?")
            opensSettings()
            soon("Account and devices")
            shows("Remote access")
            shows(world.email)
        }
    }

    /** [update] puts the new program in the place of the released one. */
    private fun Journey.changesOver(version: String, update: suspend LiveWorld.(Pc) -> Unit) {
        val pc = pc("Studio PC")
        val phone = does { device("Pixel 9") }
        val used = does { usedSince(version, pc, phone) }
        does {
            update(pc)
            later("the new version to answer") { version(pc) == pc.next }
            val there = installed(pc)
            assertTrue(there.yes("active"))
            assertTrue("zerohead" in there.names("programs").orEmpty())
            val acme = pc.server.acme()
            assertEquals(used.company, acme.id)
            assertEquals("done", acme.tasks.get(used.task).status)
            assertEquals("none", pc.server.state())
            // Nobody has signed in yet, and the phone goes on as before.
            pc.server.online()
            phone.restart()
            assertIs<ConnectionState.Connected>(phone.account.settled())
        }
        opens(pc) { at ->
            shows("Create your account")
            comes("the zerohead here to be found") { at.gate.owner?.platform?.beside != null }
            soon("Skip sign-up")
            shows("Ada")
        }
        does {
            restarts(pc)
            pc.server.online()
        }
        opens(pc) { at ->
            shows("Ada")
            meanwhile("the paired phone to open the computer again") {
                phone.restart()
                assertIs<ConnectionState.Connected>(phone.account.settled())
                assertEquals("none", pc.server.state())
            }
            soon("Switch computer, now This computer")
            soon("Use on other devices")
            signsIn()
            typesDigits()
            shows("Do you know these computers?")
            shows(pc.name)
            picture("journey-known-computers")
            soon("I know them all")
            choosesApproval(at)
            savesCode(at)
            shows("Add this computer to your account?")
            soon("Add this computer")
            confirms(at)
            meanwhile("the computer to be in the account") { later("the computer to be in the account") { pc.server.state() == "attached" } }
            comes("Ada") { has("Ada") }
            letsIn(at, phone, mayApprove = true) {
                phone.account.joinTheList()
                phone.account.signIn(email, password)
                phone.joiner().also { it.until(JoinStep.WAITING) }
            }
        }
        does {
            assertEquals(2, installations())
            assertEquals(listOf("Acme"), phone.opens(pc.server).companies().map { it.name })
            assertEquals(emptyList(), pc.server.holds())
            // Once, also when the computer is started again in the very minute.
            suspend fun made() = pc.server.read("tasks.list", "company_id" to used.company, "routine_id" to used.routine).all("tasks")
            later("the routine to be due at ${used.due}", 6.minutes) { made().isNotEmpty() }
            val acme = pc.server.acme()
            val task = checkNotNull(made().single().text("id"))
            later("its agent to be done") { acme.runs.list(task).any { it.status == "succeeded" } }
            restarts(pc)
            work(pc.server, "After the routine")
            assertEquals(listOf(task), made().map { it.text("id") })
            assertEquals(1, acme.runs.list(task).size)
            val routine = pc.server.read("routines.list", "company_id" to used.company).all("routines").single()
            assertEquals(used.due.plus(1, ChronoUnit.DAYS).toEpochMilli(), routine.number("next_due_at"))
        }
    }

    @Test
    fun journey2aTodaysUserChangesOver() = journey("J2. Somebody with 0.41.0 updates, signs in and gets the phone approved") {
        changesOver("0.41.0") { ask("update", "server" to it.name) }
    }

    @Test
    fun journey2bAnOlderOneChangesOver() = journey("J2b. The same from 0.37.0, updated with the install command") {
        changesOver("0.37.0") { ask("install_again", "server" to it.name) }
    }

    /** The new app was installed first, and the zerohead here is still the old one, which this app cannot talk to. */
    @Test
    fun journey2cTheNewAppBesideTheOldZerohead() = journey("J2c. The new app beside a 0.41.0 that still runs") {
        val pc = pc("Studio PC")
        val phone = does { device("Pixel 9") }
        does { val _ = usedSince("0.41.0", pc, phone) }
        opens(pc) {
            signsIn()
            // It must not send the person to another computer, or let them wait for nothing.
            shows("zerohead 0.41.0 on this computer has to be updated first")
            assertTrue(presses("Update"))
            assertFalse(has("Start on your computer") || has("Set up zerohead here"))
            picture("journey-old-zerohead")
            // The button has the released program ask zerohead.app, so here the update comes from somewhere else.
            meanwhile("the update") { ask("update", "server" to pc.name) }
            typesDigits()
            shows("Do you know these computers?")
            shows(pc.name)
        }
    }

    @Test
    fun journey3aNewComputer() = journey("J3. Everything moves to a new computer") {
        val disk = Files.createTempDirectory("disk").resolve("everything.zerohead")
        val secret = "a password for the file"
        val office = pc("Office PC")
        val phone = does { device("Pixel 9") }
        opens(office, disk) { at ->
            signsUp(at)
            setsUp(at)
            startsWithABot()
            letsIn(at, phone, mayApprove = true)
            opensSettings()
            scrollLast("Save everything to a file…")
            soon("Save everything to a file…")
            soon("Choose a place…")
            shows(disk.toString())
            type("Password", secret)
            type("Password again", secret)
            soon("Save")
            shows("Everything is saved", 2.minutes)
            picture("journey-saved")
            soon("Done")
        }
        assertTrue(Files.size(disk) > 0)

        val laptop = pc("Laptop")
        opens(laptop, disk) { at ->
            signsIn()
            choosesApproval(at)
            isLetInBy(phone, at, Decision(mayApprove = true))
            shows("Also run zerohead on this computer")
            setsUp(at)
            shows("Start with one bot")
            soon("Set up from a saved file")
            soon("Choose the file…")
            type("Its password", secret)
            soon("Open the file")
            shows("Is this the one?")
            shows("Office PC")
            if (has("Make room for the file")) press("Make room for the file")
            soon("Set up this computer")
            // zerohead starts itself again in between.
            shows("Your companies are here. Your agents wait for you.", 3.minutes)
            picture("journey-checklist")
            // What the list asks for. Without it the agents have nothing to work with.
            soon("Claude Code")
            soon("Connect Claude Code")
            comes("Claude Code to be connected") { presses("Disconnect Claude Code") }
            soon("Back")
            shows("Your companies are here. Your agents wait for you.")
            comes("the list to know of it") { has("Connected") }
            val waits = meanwhile("both to be asked") {
                assertEquals(listOf("restored"), laptop.server.holds())
                assertEquals(emptyList(), office.server.holds())
                work(office.server, "Still at the office")
                laptop.server.acme().give("Ada", "Waits for the start")
            }
            // As the person is told: it is off there.
            meanwhile("the office to be off") { ask("stop", "server" to office.name) }
            soon("Start my agents here…")
            shows("Is zerohead still running on Office PC?")
            // It was set up empty before, and has its place in the account.
            shows("The zerohead that was here before the file leaves your account, where it is called Laptop.")
            soon("It is off there. Start here")
            confirms(at)
            shows("Your agents work here.")
            meanwhile("the task that waited") { works(laptop.server.acme(), waits) }
        }

        // The office is switched on again. Only one of the two works, and each says so.
        does {
            ask("start", "server" to office.name)
            office.server.tryNow()
            later("the office to stand back") { office.server.holds() == listOf("elsewhere") }
            assertEquals(emptyList(), laptop.server.holds())
        }
        opens(office) {
            shows("because your companies now run on Laptop")
            picture("journey-elsewhere")
        }
        opens(laptop) {
            comes("Ada") { has("Ada") }
            assertFalse(has("on hold"))
        }
        does {
            val left = office.server.acme().give("Ada", "Nobody does this at the office")
            work(laptop.server, "At the new one")
            assertEquals(emptyList(), office.server.acme().runs.list(left.id))
            phone.member.sync()
            assertEquals(listOf("Laptop"), phone.state.list.hosts.map { it.record.name })
            assertEquals(listOf("Acme"), phone.opens(laptop.server).companies().map { it.name })
            assertEquals(3, installations())
        }
    }

    @Test
    fun journey4aRemovingZerohead() = journey("J4. zerohead is removed, comes back, and is removed with everything") {
        val pc = pc("Office PC")
        val phone = does { device("Pixel 9") }
        fun TestPhone.asksToRemove() {
            opensSettings()
            scrollLast("Remove zerohead from this computer…")
            soon("Remove zerohead from this computer…")
            shows("This computer is also taken off your account, ${world.email}.")
        }
        opens(pc) { at ->
            signsUp(at)
            setsUp(at)
            startsWithABot()
            letsIn(at, phone, mayApprove = true)
            asksToRemove()
            shows("Your companies stay on this computer, in ${pc.home}.")
            soon("Remove")
            confirms(at)
            shows("zerohead is removed", 2.minutes)
            shows("Your companies are still in ${pc.home}.")
            picture("journey-removed")
            soon("Quit")
            comes("the app to end") { at.quit }
        }
        does {
            val there = installed(pc)
            assertFalse(there.yes("active") || there.yes("unit"))
            assertEquals(emptyList(), there.names("programs"))
            assertTrue("instance.sqlite" in there.names("data").orEmpty())
            assertNull(version(pc))
            phone.member.sync()
            assertEquals(listOf("Pixel 9"), phone.state.list.devices.map { it.record.name })
            assertEquals(emptyList(), phone.state.list.hosts)
            assertEquals(1, installations())
        }

        // Installed again, everything is as it was.
        opens(pc) { at ->
            signsIn()
            choosesApproval(at)
            isLetInBy(phone, at, Decision(mayApprove = true))
            soon("Set up zerohead here")
            comes("the computer to be here", 2.minutes) { at.gate.step == null || has("Type the approval password") }
            if (has("Type the approval password")) confirms(at)
            comes("the computer to be here", 2.minutes) { at.gate.step == null }
            if (has("Add this computer to your account?")) {
                soon("Add this computer")
                confirms(at)
            }
            opensAda()
            shows(HELLO)
            writes(at, "Did you miss me?")
        }

        // Removed with a command, which tells neither the app nor the account.
        does {
            val done = ask("zerohead", "server" to pc.name, "program" to pc.packed.resolve("zerohead").toString(), "args" to listOf("service", "uninstall", "--from-app", "--json"))
            assertEquals(0, done.number("code")?.toInt(), done.text("out"))
        }
        opens(pc) { at ->
            shows("Set up zerohead on this computer")
            assertFalse(has("Start zerohead") || has("Use Office PC"))
            picture("journey-set-up-again")
            soon("Set up zerohead here")
            opensAda()
            shows(HELLO)

            asksToRemove()
            press("Also delete my companies from this computer")
            soon("Go on…")
            shows("Delete Acme for good?")
            soon("Delete and remove")
            confirms(at)
            shows("Your companies were deleted from this computer.", 2.minutes)
            soon("Quit")
        }
        does {
            val there = installed(pc)
            assertFalse(there.yes("active") || there.yes("unit"))
            assertEquals(emptyList(), there.names("programs"))
            assertEquals(emptyList(), there.names("data").orEmpty())
            phone.member.sync()
            assertEquals(listOf("Pixel 9"), phone.state.list.devices.map { it.record.name })
            assertEquals(emptyList(), phone.state.list.hosts)
        }
        // Nothing of the account is left in the app either.
        opens(pc) { shows("Create your account") }
    }

    private fun journey(name: String, test: Journey.() -> Unit) {
        assumeTrue("nobody started a service and computers", stage != null)
        val backstage = checkNotNull(stage)
        val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
        val world = runBlocking { LiveWorld(scope, backstage, checkNotNull(backstage.ask("begin", "name" to name).text("service"))) }
        val error = runCatching { Journey(world).test() }.exceptionOrNull()
        runBlocking { backstage.ask("end", "error" to error?.stackTraceToString(), "devices" to world.devices.map { it.toString() }) }
        world.close()
        scope.cancel()
        if (error != null) throw error
    }
}
