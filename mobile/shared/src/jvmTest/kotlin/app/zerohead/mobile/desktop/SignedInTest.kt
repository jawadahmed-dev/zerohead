@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.account.Computers
import app.zerohead.mobile.account.Decision
import app.zerohead.mobile.account.MEMBERSHIP
import app.zerohead.mobile.account.RequestStep
import app.zerohead.mobile.account.SERVICE
import app.zerohead.mobile.account.StandInConnect
import app.zerohead.mobile.account.entering
import app.zerohead.mobile.account.of
import app.zerohead.mobile.account.request
import app.zerohead.mobile.connect.ChannelClosed
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.platform.ApprovalPassword
import app.zerohead.mobile.platform.Confirmation
import app.zerohead.mobile.platform.SigningRefused
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.SETTINGS_ANSWERS
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.Themed
import app.zerohead.mobile.screens.account.RequestScreen
import app.zerohead.mobile.screens.onPhone
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.HostRecord
import app.zerohead.mobile.trust.toHex
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing

private const val EMAIL = "jo@acme.example"
private const val PASSWORD = "correct horse"

/** The desktop app from its first start, with an account against a service and a zerohead that stand in. */
class SignedInTest {
    /** Finds what is there now. */
    private class Found(vararg places: Place) : Finder {
        val places = places.toMutableList()
        var looked = 0
        override fun remembered(id: String) = places.firstOrNull { it.id == id }
        override suspend fun look(found: (List<Place>) -> Unit) {
            looked++
            found(places.toList())
        }
    }

    private class Tray : DeskSystem by DeskSystem.None {
        val alerts = mutableListOf<Pair<String, () -> Unit>>()
        override fun alert(title: String, body: String, onPress: () -> Unit) {
            alerts += title to onPress
        }
    }

    /** How the window looks: light or dark, the look, and its size. */
    private class Drawn(val look: TestLook = TestLook.DARK, val design: String = "ashfall", val width: Int = 1100, val height: Int = 800) {
        override fun toString() = "-$design-${look.file}-$width"
    }

    private class World(val drawn: Drawn) {
        val scope = CoroutineScope(Dispatchers.Swing + Job())
        val service = StandInConnect()
        val computers = Computers(service)

        fun account(platform: app.zerohead.mobile.platform.Platform, opens: Boolean = true) = Account(platform, scope, computers, 5.milliseconds, { service.now() }, opens)

        /** The window that is open. Whatever it has begun goes on only while this thread draws it. */
        var window: TestPhone? = null

        fun does(work: suspend () -> Unit) {
            val done = kotlinx.coroutines.CompletableDeferred<Result<Unit>>()
            scope.launch { done.complete(runCatching { work() }) }
            window?.waitFor("it to be done") { done.isCompleted }
            runBlocking { done.await() }.getOrThrow()
        }

        /** A phone that is in the account and may approve. */
        fun phone(): Account = account(MemoryPlatform(SERVICE, service = service.engine, deviceName = "Pixel 9")).also {
            does {
                it.signUp(EMAIL, PASSWORD)
                it.entering().confirmEmail("123456")
                it.putCodeAway()
            }
        }

        /** Another computer of the account, which is on. */
        fun office(by: Account) = does { val _ = computers.add(by.member!!, "Office PC", ANSWERS + ("connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90"))) }

        fun desktop(settings: Map<String, String> = emptyMap()) = MemoryPlatform(SERVICE, settings + mapOf("zerohead.theme" to drawn.look.file, "zerohead.design" to drawn.design), service = service.engine, deviceName = "Laptop", system = "windows").also { it.signingKeys.with = Confirmation.WINDOWS_HELLO }

        /** Presses **They match** on the phone, for whoever asks. */
        fun yes(on: Account, decision: Decision = Decision()) = does {
            on.approver!!.theyMatch(decision)
            on.request(RequestStep.DONE)
            on.approver!!.close()
        }

        fun looks(on: Account) = does {
            on.look(on.member!!)
            on.openRequest()
            on.request(RequestStep.COMPARE)
        }
    }

    private class Window(val gate: SignedIn, val desk: Desk, val state: DesktopState)

    private fun World.opens(
        platform: MemoryPlatform,
        found: Finder,
        setUp: ServerSetUp? = null,
        tray: DeskSystem = DeskSystem.None,
        table: TableComputer = TableComputer(emptyMap()),
        onSetUp: () -> Unit = {},
        test: TestPhone.(Window) -> Unit,
    ) {
        val desk = Desk(Keys(mac = false), GivenFiles(), platform.settings, system = tray)
        val state = DesktopState(found, platform.settings)
        val gate = SignedIn(platform, state, setUp, onSetUp, patience = 10.seconds, make = { with, _ -> account(with, opens = false) })
        runDesktopComposeUiTest(drawn.width, drawn.height) {
            val window = TestPhone(this, table, 1f, drawn.width, finger = 26).also { it.look = drawn.toString() }
            setContent {
                window.backs = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
                DesktopBackground(desk, state, gate)
                CompositionLocalProvider(LocalDensity provides Density(1f)) { DesktopApp(platform, desk, state, gate, Dispatchers.Unconfined) }
            }
            this@opens.window = window
            try {
                window.test(Window(gate, desk, state))
            } finally {
                this@opens.window = null
            }
        }
        assertEquals(emptyList(), table.refused.distinct(), "the computer refuses these")
        assertEquals(emptyList(), service.unchecked)
    }

    /** The first device of a new account, up to the page about this computer. */
    private fun TestPhone.signUp() {
        type("Email", EMAIL)
        type("Password", PASSWORD)
        press("Create account")
        type("The 6 digits", "123456")
        press("Go on")
        see("Confirm with Windows Hello")
        press("Go on")
        press("I will do this later")
    }

    /** Both looks in light and dark, and the smallest window there can be. */
    private fun everyLook(test: World.() -> Unit) {
        val all = listOf("ashfall", "photocopy").flatMap { design -> TestLook.entries.map { Drawn(it, design) } } + Drawn(width = 640, height = 480)
        for (drawn in all) try {
            world(drawn, test)
        } catch (error: Throwable) {
            throw AssertionError("drawn as $drawn: ${error.message}", error)
        }
    }

    private fun world(drawn: Drawn = Drawn(), test: World.() -> Unit) = World(drawn).let { world ->
        try {
            world.test()
        } finally {
            world.scope.cancel()
        }
    }

    private fun TestPhone.signIn() {
        press("I have one")
        type("Email", EMAIL)
        type("Password", PASSWORD)
        press("Sign in")
    }

    /** The two sides of one sign-in, then the same laptop with both computers in its menu. */
    @Test
    fun sitePictures() {
        if (!java.lang.Boolean.getBoolean("zerohead.sitePictures")) return
        val folder = File(checkNotNull(System.getenv("ZEROHEAD_SCREENSHOTS"))).apply { mkdirs() }
        world(Drawn(TestLook.LIGHT, width = 960, height = 800)) {
            val pixel = MemoryPlatform(SERVICE, service = service.engine, deviceName = "Pixel 9")
            val phone = account(pixel)
            does {
                phone.signUp(EMAIL, PASSWORD)
                phone.entering().confirmEmail("123456")
                phone.member!!.recoverySaved()
                phone.putCodeAway()
            }
            office(phone)
            val pc = LocalZerohead(service, "server-b", "Laptop")
            val laptop = desktop()
            val desk = Desk(Keys(mac = false), GivenFiles(), laptop.settings)
            val state = DesktopState(Found(Place("here", "This computer") { pc.open() }), laptop.settings)
            val gate = SignedIn(laptop, state, null, {}, patience = 10.seconds, make = { with, _ -> account(with, opens = false) })
            val comparing = mutableStateOf(false)
            onPhone(drawn.look, drawn.width, drawn.height, computer = pc.table, content = {
                DesktopBackground(desk, state, gate)
                Row {
                    if (comparing.value) Box(Modifier.width(410.dp)) {
                        Themed(TestLook.LIGHT) { RequestScreen(phone, pixel, phone.member!!, phone.approver!!) }
                    }
                    Box(Modifier.weight(1f)) { DesktopApp(laptop, desk, state, gate, Dispatchers.Unconfined) }
                }
            }) {
                window = this
                fun save(name: String, width: Int = drawn.width, height: Int = drawn.height, left: Int = 0, top: Int = 0) {
                    ui.waitForIdle()
                    val image = ui.captureToImage().toAwtImage().getSubimage(left * 2, top * 2, width * 2, height * 2)
                    check(ImageIO.write(image, "png", folder.resolve("$name.png")))
                }
                see("Create your account")
                waitFor("the local computer") { pc.table.params("connect.status").isNotEmpty() }
                see("Skip sign-up")
                save("sign-in", width = 520, height = 692, left = 220, top = 54)
                signIn()
                press("Go on")
                see("Approve this computer on Pixel 9")
                looks(phone)
                see("Does Pixel 9 show the same number?")
                main { comparing.value = true }
                val digits = checkNotNull(phone.approver!!.state.value?.number).chunked(3).joinToString(" ")
                waitFor("both numbers") { count(digits) == 2 }
                press("This device may approve others")
                save("approve-device")
                main { comparing.value = false }
                ui.waitForIdle()
                press("They match")
                yes(phone, Decision(mayApprove = true))
                press("Add this computer")
                see("Order the parts")
                press("Switch company or computer, now Acme Robotics on This computer")
                see("Office PC")
                save("switch-computer", width = 256, height = 356)
                press("Account and devices")
                see("Devices, 3 of 3")
                val owner = gate.owner!!.account
                does {
                    owner.makeCode()
                    owner.member!!.recoverySaved()
                    owner.putCodeAway()
                }
                see("Saved on")
                save("account-and-devices", width = 760, left = 100)
            }
        }
    }

    @Test
    fun skipOnceAndAddTheComputerFromSettings() = everyLook {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val platform = desktop()
        val found = Found()
        val setUp = Old(null, onInstall = { found.places += Place("here", "This computer") { pc.open() } })
        service.down = true
        opens(platform, found, setUp, table = pc.table) { window ->
            see("Skip sign-up")
            picture("desk-skip")
            check("skip sign-up")
            stops("skip sign-up", window.desk)
            press("Skip sign-up")
            see("Set up zerohead here")
            check("local setup")
            stops("local setup", window.desk)
            press("My agents are on another computer")
            press("I have one")
            press("Skip sign-in")
            press("Set up zerohead here")
            see("Order the parts")
            assertNull(window.gate.owner)
            assertTrue(pc.changes.isEmpty())
        }
        opens(platform, found, setUp, table = pc.table) { window ->
            see("Order the parts")
            pressFirst("Settings")
            press("Account and devices")
            see("Sign in or create an account")
            picture("desk-local-settings")
            check("local settings")
            stops("local settings", window.desk)
            press("Sign in or create an account")
            press("Back")
            see("Sign in or create an account")
            service.down = false
            press("Sign in or create an account")
            signUp()
            waitFor("automatic addition") { pc.state == "attached" }
            assertEquals(1, service.list!!.hosts.size)
            val account = checkNotNull(window.gate.owner).account
            service.down = true
            does { account.signOut(stopAgents = false, anyway = true) }
            press("Skip sign-in")
            see("Order the parts")
            assertEquals(false, pc.stopped)
            assertFalse("agents.release_hold" in pc.changes)
        }
    }

    @Test
    fun deliveryOffersTheAccountOnlyWhereNeeded() = world {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        pc.table.answers.putAll(SETTINGS_ANSWERS)
        pc.table.answers["connect.status"] = """{"server":{"version":"0.41.0","api_level":90,"min_app_level":1},"status":{"linked":false,"relay":"not_linked"}}"""
        pc.table.answers["composio.status"] = """{"key":{"set":true},"triggers":{"on":false,"linked":false}}"""
        opens(desktop(), Found(Place("here", "This computer") { pc.open() }), table = pc.table) {
            press("Skip sign-up")
            pressFirst("Settings")
            press("Notifications")
            scrollLast("WhatsApp")
            assertFalse(has("To receive WhatsApp messages"))
            press("WhatsApp")
            see("To receive WhatsApp messages")
            assertFalse(has("access token"))
            press("Sign in or create an account")
            press("Back")
            see("To receive WhatsApp messages")
            press("Apps and tools")
            scrollLast("To receive events from Composio, add this computer to a free zerohead account.")
            assertFalse(has("Turn on triggers"))
            press("Sign in or create an account")
            press("Back")
            see("To receive events from Composio")
        }
    }

    @Test
    fun signedRemovalOfTheHostAloneLocksTheWindow() = everyLook {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val platform = desktop()
        val found = Found(Place("here", "This computer") { pc.open() })
        opens(platform, found, table = pc.table) { window ->
            signUp()
            see("Order the parts")
            pc.state = "removed"
            service.down = true
            pc.table.event("account.changed")
            see("This computer was removed from your account")
            check("removed here")
            stops("removed here", window.desk)
            press("Sign in again")
            see("I have one")
            assertFalse(has("Skip sign"))
        }
        opens(platform, found, table = pc.table) {
            see("This computer was removed from your account")
            assertFalse(has("Order the parts"))
        }
    }

    @Test
    fun aSignedCloseFromTheComputerIsReadEvenOffline() = world {
        val phone = phone()
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val platform = desktop()
        val found = Found(Place("here", "This computer") { pc.open() })
        opens(platform, found, table = pc.table) {
            signIn()
            press("Go on")
            see("Approve this computer on Pixel 9")
            looks(phone)
            press("They match")
            yes(phone, Decision(mayApprove = true))
            press("Add this computer")
            see("Order the parts")
        }
        does { phone.member!!.deleteAccount(phone.connect.signIn(EMAIL, PASSWORD), stopAgents = true) }
        service.down = true
        pc.state = "closed"
        pc.list = service.list
        pc.stopped = true
        pc.table.answers["trust.entries"] = of("entries" to service.entries.takeLast(1), "more" to false).toString()
        opens(platform, found, table = pc.table) {
            press("Skip sign-in")
            see("Let your agents work again?")
            press("Let them work")
            see("Order the parts")
            assertEquals(false, pc.stopped)
        }
    }

    @Test
    fun backFromTheComputerMenuKeepsTheMessage() = world {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val platform = desktop()
        opens(platform, Found(Place("here", "This computer") { pc.open() }), table = pc.table) {
            press("Skip sign-up")
            openAda()
            type("Message Ada", "Half a thought")
            for (key in listOf(false, true)) {
                press("Switch company or computer, now Acme Robotics on This computer")
                press(USE_ELSEWHERE)
                see("Back")
                if (key) escape() else press("Back")
                see("Message Ada")
                assertEquals("Half a thought", written("Message Ada"))
            }
            assertTrue(pc.table.params("bot_chats.send").isEmpty())
        }
    }

    @Test
    fun firstStartWhenTheComputerDoesNotAnswer() = everyLook {
        val place = Place("here", "This computer") { throw ChannelClosed(ChannelClosed.NOT_RUNNING) }
        service.down = true
        opens(desktop(), Found(place), Old(null)) { window ->
            press("Skip sign-up")
            see("zerohead is not running")
            see("Repair zerohead")
            check("not answering")
            stops("not answering", window.desk)
            assertFalse(has("Set up zerohead here") || has("Open a saved file"))
        }
    }

    @Test
    fun losingTheSavedSignInIsNotARemoval() = world {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val platform = desktop()
        val found = Found(Place("here", "This computer") { pc.open() })
        opens(platform, found, table = pc.table) { signUp(); see("Order the parts") }
        does { platform.secrets.clear() }
        service.down = true
        opens(platform, found, table = pc.table) {
            press("Skip sign-in")
            see("Order the parts")
            assertEquals("attached", pc.state)
        }
    }

    @Test
    fun anUnfinishedSignUpCanBeGivenUpHere() = world {
        val platform = desktop()
        opens(platform, Found(), Old(null)) { window ->
            val account = window.gate.owner!!.account
            does {
                account.signUp(EMAIL, PASSWORD)
                account.entering().confirmEmail("123456")
                service.lose = "POST /v1/trust/start"
                account.entering().protect()
                service.unknown = true
                service.sessions.clear()
                account.entering().begin()
            }
            press("Sign in again")
            see("Give it up")
            assertFalse(has("Skip sign"))
            press("Give it up")
            press("Skip sign-in")
            see("Set up zerohead here")
        }
    }

    @Test
    fun removalStillLocksTheAppOfflineAfterRestart() = world {
        val phone = phone()
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val found = Found(Place("here", "This computer") { pc.open() })
        val platform = desktop()
        opens(platform, found, table = pc.table) { window ->
            press("Skip sign-up")
            press("Switch company or computer, now Acme Robotics on This computer")
            press(USE_ELSEWHERE)
            signIn()
            press("Go on")
            see("Approve this computer on Pixel 9")
            looks(phone)
            press("They match")
            yes(phone)
            press("Not now")
            see("Order the parts")
            val member = window.gate.owner!!.account.member!!
            does {
                phone.member!!.remove(setOf(member.state.value.saved.keyId))
                member.take(phone.member!!.state.value.saved.entries)
            }
            see("This computer was removed from your account")
            service.down = true
            press("Sign in again")
            see("I have one")
            assertFalse(has("Skip sign"))
        }
        opens(platform, found, table = pc.table) {
            see("I have one")
            press("New account")
            assertFalse(has("Skip sign") || has("Order the parts"))
        }
    }

    @Test
    fun aSignedCloseOffersLocalUseOffline() = world {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val platform = desktop()
        val found = Found(Place("here", "This computer") { pc.open() })
        opens(platform, found, table = pc.table) { window ->
            signUp()
            see("Order the parts")
            val account = window.gate.owner!!.account
            does { account.deleteAccount(account.connect.signIn(EMAIL, PASSWORD), stopAgents = true) }
            service.down = true
            press("Skip sign-in")
            press("Keep them on hold")
            see("Order the parts")
            assertEquals(true, pc.stopped)
            assertFalse("agents.release_hold" in pc.changes)
        }
    }

    @Test
    fun theFirstComputer() = everyLook {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val platform = desktop()
        opens(platform, Found(Place("here", "This computer") { pc.open() }), table = pc.table) { window ->
            see("Create your account")
            assertFalse(has("pairing code"))
            picture("desk-welcome")
            check("welcome")
            stops("welcome", window.desk)
            type("Email", EMAIL)
            type("Password", PASSWORD)
            press("Create account")
            see("Type the 6 digits")
            type("The 6 digits", "123456")
            press("Go on")
            see("Confirm with Windows Hello")
            see("Windows Hello asks twice during setup")
            see("Say no whenever it asks and you did not just press something in zerohead.")
            check("protect")
            stops("protect", window.desk)
            press("Go on")
            see("Save your recovery code")
            picture("desk-code")
            check("code")
            press("I will do this later")
            see("Tasks")
            gone("Add this computer to your account?")
            assertEquals("attached", pc.state)
            val host = service.list!!.hosts.single().record
            assertEquals(service.list!!.devices.single().id, host.app)
            // It is this computer, so it does not stand in the switcher a second time.
            waitFor("one place") { window.gate.others.isEmpty() }

            press("Switch company or computer, now Acme Robotics on This computer")
            press("Account and devices")
            see("Devices, 1 of 3")
            see("It is in your account as Laptop.")
            see("It asks for Windows Hello.")
            picture("desk-account")
            check("account and devices")
            stops("account and devices", window.desk)
            scrollLast("Email me news about zerohead")
            bring("you can unsubscribe at any time")
            picture("desk-account-news")
            check("news by email")
            platform.settings.set("zerohead.draft.c1/chat/ch1", "Half a thought")
            stops("news by email", window.desk)
            press("Sign out this computer")
            see("Your agents are still working. What should they do?")
            press("Stop them and sign out")
            see("Skip sign-in")
            assertEquals(true, pc.stopped)
            waitFor("what was written to be forgotten") { platform.settings.get("zerohead.draft.c1/chat/ch1") == null }
            service.down = true
            press("Skip sign-in")
            see("Let your agents work again?")
            assertEquals(true, pc.stopped)
            check("resume")
            stops("resume", window.desk)
            press("Let them work")
            see("Order the parts")
            assertEquals(false, pc.stopped)
            assertEquals(1, pc.changes.count { it == "agents.release_hold" })
        }
    }

    /** The service lost this computer, or the password was changed. The same person signs in again, and "everything it had stays". */
    @Test
    fun signingInAgainLosesNoWords() = world {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val platform = desktop()
        opens(platform, Found(Place("here", "This computer") { pc.open() }), table = pc.table) { window ->
            signUp()
            see("Tasks")
            platform.settings.set("zerohead.draft.c1/chat/ch1", "Half a thought")
            service.unknown = true
            val account = window.gate.owner!!.account
            does { val _ = runCatching { account.look(account.member!!) } }
            see("zerohead Connect does not know this")
            press("Sign in again")
            see("Go back to what was here")
            assertFalse(has("Skip sign"))
            ui.waitForIdle()
            assertEquals("Half a thought", platform.settings.get("zerohead.draft.c1/chat/ch1"), "nobody signed out, and what was written is gone")
        }
    }

    /** Removed and opened again: nobody can start it, so the app must not wait for it. */
    @Test
    fun aRemovedComputerIsNotWaitedFor() {
        val settings = MemoryPlatform().settings
        val here = Place("here", "This computer") { error("nobody opens it") }
        fun app() = DesktopState(Found(here), settings)
        app().show(here)
        assertEquals("here", app().chosenId)
        DesktopState.forget(settings, "another")
        assertEquals("here", app().chosenId)
        DesktopState.forget(settings, "here")
        assertNull(app().chosenId)
        assertEquals(emptyList(), app().local)
    }

    /** `zerohead service uninstall --from-app` tells neither the app nor the account. */
    @Test
    fun removedWithACommandItIsSetUpAgain() = world {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val here = Place("here", "This computer") { pc.open() }
        var there = true
        var gone = false
        val found = object : Finder {
            override fun remembered(id: String) = here.takeIf { id == here.id }
            override suspend fun look(found: (List<Place>) -> Unit) = found(listOf(here).filter { there })
        }
        val setUp = object : ServerSetUp {
            override suspend fun install(): SetUp {
                there = true
                gone = false
                pc.table.start()
                return SetUp(hasGit = true)
            }
            override suspend fun isGone() = gone
            override val installGit: (suspend () -> String?)? = null
            override val gitWords = ""
            override suspend fun hasGit() = true
        }
        val platform = desktop(mapOf("zerohead.computer" to "here"))
        opens(platform, found, setUp, table = pc.table) {
            signUp()
            see("Tasks")
            waitFor("it to be in") { pc.state == "attached" }
        }
        there = false
        pc.table.stop()
        opens(platform, found, setUp, table = pc.table) {
            see("Start zerohead on this computer.")
            assertTrue(presses("Repair zerohead"))
        }
        gone = true
        opens(platform, found, setUp, table = pc.table) {
            see("Set up zerohead on this computer")
            see("Open a saved file")
            // The account still has this computer, and it is no other one.
            assertFalse(has("Use Laptop"))
            assertFalse(has("Start zerohead"))
            picture("desk-set-up-again")
            press("Set up zerohead here")
            see("Tasks")
        }
        assertEquals(1, service.list!!.hosts.size)
    }

    @Test
    fun aSecondComputerUsesTheFirst() = everyLook {
        val phone = phone()
        office(phone)
        val platform = desktop()
        val found = Found()
        opens(platform, found) {
            signIn()
            press("Go on")
            see("Approve this computer on Pixel 9")
            looks(phone)
            see("Does Pixel 9 show the same number?")
            picture("desk-number")
            press("They match")
            yes(phone)
            see("Where are your agents?")
            see("On Office PC")
            // The app came without the program, as from source.
            assertFalse(has("Set up zerohead here first"))
            picture("desk-where")
            check("where")
            press("Use Office PC")
            see("Tasks")
            see("Order the parts")
        }
        // It opens there again, and looks for nothing on this computer.
        val before = found.looked
        opens(platform, found) {
            see("Order the parts")
            assertFalse(has("Where are your agents?"))
        }
        assertEquals(before, found.looked)
    }

    @Test
    fun zeroheadIsSetUpHereWithGit() = everyLook {
        val phone = phone()
        office(phone)
        val pc = LocalZerohead(service, "server-b", "Laptop")
        val found = Found()
        var git = false
        var installed = 0
        val setUp = object : ServerSetUp {
            override suspend fun install(): SetUp {
                installed++
                if (installed == 1) throw SetUpFailed("The port is taken.")
                found.places += Place("here", "This computer") { pc.open() }
                return SetUp(hasGit = git)
            }
            override val installGit: suspend () -> String? = { "Apple’s installer is open." }
            override val gitWords = ""
            override suspend fun hasGit() = git
        }
        var noted = 0
        opens(desktop(), found, setUp, table = pc.table, onSetUp = { noted++ }) {
            signIn()
            press("Go on")
            see("Approve this computer on Pixel 9")
            looks(phone)
            press("They match")
            yes(phone)
            see("Also run zerohead on this computer")
            press("Set up zerohead here")
            see("The port is taken.")
            press("Set up zerohead here")
            see("Your agents also need Git")
            check("git")
            picture("desk-git")
            press("Install Git")
            see("Apple’s installer is open.")
            press("Go on without it")
            // This device may not approve, so the phone says yes once more, with a number.
            see("Say yes on Pixel 9")
            looks(phone)
            see("Does Pixel 9 show the same number?")
            picture("desk-adding")
            press("They match")
            yes(phone)
            see("Order the parts")
            waitFor("it to be in") { pc.state == "attached" }
            press("Switch company or computer, now Acme Robotics on This computer")
            see("Office PC")
            picture("desk-switch")
        }
        assertEquals(2, service.list!!.hosts.size)
        assertEquals(2, installed)
        // Only the one that worked.
        assertEquals(1, noted)
    }

    /** One press sets zerohead up and then asks for the file. */
    @Test
    fun aSavedFileIsOpenedOnANewComputer() = everyLook {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        pc.table.answers["companies.list"] = """{"companies":[]}"""
        pc.table.answers["backup.status"] = """{"id":"","kind":"none","phase":"idle","bytes":0,"total_bytes":0,"message":""}"""
        val found = Found()
        val setUp = Old(null, onInstall = { found.places += Place("here", "This computer") { pc.open() } })
        opens(desktop(), found, setUp, table = pc.table) {
            press("Skip sign-up")
            see("Set up zerohead here")
            picture("desk-new-computer")
            check("new computer")
            press("Open a saved file")
            see("your agents wait until you start them")
            see("Choose the file…")
            press("Cancel")
            // Only this once.
            see("Welcome to zerohead")
            assertFalse(has("Choose the file…"))
        }
        assertEquals(1, setUp.installed)
        assertEquals("none", pc.state)
    }

    /** What a zerohead that this app cannot open does when it is asked. */
    private class Old(var there: Already?, private val onUpdate: suspend ((UpdateStep) -> Unit) -> Unit = {}, private val onInstall: () -> Unit = {}) : ServerSetUp {
        var installed = 0
        val browsed = mutableListOf<String>()
        override suspend fun install(): SetUp {
            installed++
            onInstall()
            return SetUp(hasGit = true)
        }
        override val installGit: (suspend () -> String?)? = null
        override val gitWords = ""
        override suspend fun hasGit() = true
        override suspend fun look() = there
        override suspend fun update(older: Already.Older, said: (UpdateStep) -> Unit) = onUpdate(said)
        override fun browse(address: String) {
            browsed += address
        }
    }

    private val older = Already.Older("0.41.0", "/home/jo/.local/bin/zerohead", "/home/jo/.local/share/zerohead", "http://localhost:4747")

    /** It waits for the agents, a failure can be tried again, and then the usual question comes. */
    @Test
    fun anOlderZeroheadIsUpdatedFirst() = everyLook {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val found = Found()
        val quiet = kotlinx.coroutines.CompletableDeferred<Unit>()
        var tries = 0
        lateinit var old: Old
        old = Old(older, onUpdate = { said ->
            if (++tries == 1) throw SetUpFailed("It could not get the new version. Check your internet connection, then try again.")
            said(UpdateStep.WAITING)
            quiet.await()
            said(UpdateStep.STARTING)
            old.there = null
            found.places += Place("here", "This computer") { pc.open() }
        })
        var noted = 0
        opens(desktop(), found, old, table = pc.table, onSetUp = { noted++ }) {
            signUp()
            see("zerohead 0.41.0 on this computer has to be updated first")
            assertFalse(has("Set up zerohead here"))
            assertFalse(has("saved file"))
            picture("desk-old")
            check("old")
            press("Update")
            see("Check your internet connection, then try again.")
            press("Account and devices")
            see("It is version 0.41.0, and this app needs a newer one.")
            check("old in the account")
            press("Back")
            press("Update")
            see("It waits until your agents have finished their work")
            picture("desk-old-waits")
            check("waits")
            quiet.complete(Unit).let { assertTrue(it) }
            // It was here before, so it is not added without a word.
            see("Add this computer to your account?")
        }
        assertEquals(2, tries)
        assertEquals(0, old.installed)
        assertEquals(0, noted)
        assertTrue(service.list!!.hosts.isEmpty())
    }

    /** An account from before there were lists waits for the computer that the person sits at. */
    @Test
    fun anOlderZeroheadIsUpdatedWhileSigningIn() = everyLook {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        service.email = EMAIL
        service.password = PASSWORD
        val computer = service.register("Laptop", pc.key.toBase64Url())
        pc.linked = computer.id to computer.credential
        val found = Found()
        lateinit var old: Old
        old = Old(older, onUpdate = {
            old.there = null
            found.places += Place("here", "This computer") { pc.open() }
        })
        opens(desktop(), found, old, table = pc.table) {
            signIn()
            see("zerohead 0.41.0 on this computer has to be updated first")
            assertFalse(has("Start on your computer"))
            check("old")
            press("Go on without it")
            see("Start on your computer")
            press("Check again")
            see("Start on your computer")
        }
        opens(desktop(), found, old, table = pc.table) {
            signIn()
            press("Update")
            type("The 6 digits", "123456")
            press("Go on")
            see("Do you know these computers?")
        }
        // It was updated in the browser, and nobody presses anything here.
        found.places.clear()
        old.there = older
        opens(desktop(), found, old, table = pc.table) {
            signIn()
            press("Go on without it")
            see("Start on your computer")
            old.there = null
            found.places += Place("here", "This computer") { pc.open() }
            see("Do you know these computers?")
        }
        assertEquals(0, old.installed)
    }

    @Test
    fun aStoppedZeroheadIsStarted() = everyLook {
        val phone = phone()
        office(phone)
        val pc = LocalZerohead(service, "server-b", "Laptop")
        val found = Found()
        lateinit var old: Old
        old = Old(Already.Stopped(older = true), onInstall = {
            old.there = null
            found.places += Place("here", "This computer") { pc.open() }
        })
        opens(desktop(), found, old, table = pc.table) {
            signIn()
            press("Go on")
            see("Approve this computer on Pixel 9")
            looks(phone)
            press("They match")
            yes(phone)
            see("zerohead does not run at the moment")
            see("It is also brought up to date when it starts.")
            see("Use Office PC")
            assertFalse(has("Set up zerohead here"))
            picture("desk-stopped")
            check("stopped")
            press("Start it")
            see("Add this computer to your account?")
        }
        assertEquals(1, old.installed)
    }

    @Test
    fun whatThisAppCannotUpdateSaysWhatToDo() = everyLook {
        val old = Old(Already.InLinux("Ubuntu", "0.41.0", older = true, "http://localhost:4747"))
        opens(desktop(), Found(), old) {
            signUp()
            see("zerohead 0.41.0 in Ubuntu has to be updated first")
            picture("desk-old-linux")
            check("in Linux")
            press("Open it in my browser")
            waitFor("the browser") { old.browsed == listOf("http://localhost:4747") }
            // Both answer at one address, so another one can only be set up when that one is off.
            see("Or run zerohead in Windows itself")
            see("The one in Ubuntu runs at the moment, and only one of them can.")
            assertFalse(has("Set up zerohead here"))
            for ((there, words) in listOf(
                Already.InLinux("Ubuntu", "0.41.0", older = true, null) to "zerohead does not run in there at the moment",
                Already.InLinux("Ubuntu", "0.42.0", older = false, null) to "zerohead in Ubuntu does not run at the moment",
                Already.ByHand("0.41.0") to "Close it where it was started",
            )) {
                old.there = there
                see(words)
                check(words)
                assertEquals(there is Already.InLinux, has("Set up zerohead here"))
            }
            // Closed by hand, so it is as on any computer.
            old.there = null
            see("Set up zerohead here")
        }
        assertEquals(0, old.installed)
    }

    /** The one in Ubuntu is not used any more. So Windows gets its own, and the one in there stays as it is. */
    @Test
    fun windowsGetsItsOwnBesideTheOneInLinux() = everyLook {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val found = Found()
        lateinit var old: Old
        old = Old(Already.InLinux("Ubuntu", "0.41.0", older = true, null), onInstall = {
            found.places += Place("here", "This computer") { pc.open() }
        })
        opens(desktop(), found, old, table = pc.table) {
            signUp()
            see("Then it gets its own agents and companies, and what is in Ubuntu stays there.")
            picture("desk-linux-off")
            check("both")
            press("Set up zerohead here")
            waitFor("it to be in the list") { service.list!!.hosts.isNotEmpty() }
            waitFor("zerohead to have been told") { "account.attach" in pc.changes }
        }
        assertEquals(1, old.installed)
    }

    /** Each computer keeps what is open and half written, and the choice outlives the app. */
    @Test
    fun switchingBetweenComputers() = world {
        val phone = phone()
        office(phone)
        val pc = LocalZerohead(service, "server-b", "Laptop")
        val platform = desktop()
        val here = Found(Place("here", "This computer") { pc.open() })
        opens(platform, here, table = pc.table) { window ->
            waitFor("the zerohead to answer") { pc.table.params("connect.status").isNotEmpty() }
            signIn()
            press("Go on")
            see("Approve this computer on Pixel 9")
            looks(phone)
            press("They match")
            yes(phone)
            press("Not now")
            see("Order the parts")
            press("Tasks")
            press("Switch company or computer, now Acme Robotics on This computer")
            press("Acme Robotics on Office PC")
            see("Order the parts")
            assertEquals("Office PC", window.state.now(window.state.local + window.gate.others)?.name)
            // Only for the one that is here: another computer cannot be set up from this one.
            assertNull(window.gate.repair(window.gate.others.single()))
            press("Switch company or computer, now Acme Robotics on Office PC")
            press("Account and devices")
            see("Devices, 3 of 3")
            press("Back")
            press("Switch company or computer, now Acme Robotics on Office PC")
            press("Acme Robotics on This computer")
            see("Compare the prices of three suppliers")
            press("Switch company or computer, now Acme Robotics on This computer")
            press("Acme Robotics on Office PC")
        }
        opens(platform, here, table = pc.table) {
            see("Order the parts")
            assertTrue(presses("Switch company or computer, now Acme Robotics on Office PC"))
        }
    }

    /** It does not run, and the app sets it up again. */
    @Test
    fun zeroheadIsRepaired() = everyLook {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val platform = desktop()
        val first = account(platform, opens = false)
        does {
            first.signUp(EMAIL, PASSWORD)
            first.entering().confirmEmail("123456")
            first.entering().protect()
        }
        var runs = false
        var tries = 0
        var noted = 0
        val setUp = object : ServerSetUp {
            override suspend fun install(): SetUp {
                if (++tries == 1) throw SetUpFailed("zerohead could not be set up. Restart this computer and try again.")
                runs = true
                return SetUp(hasGit = true)
            }
            override val installGit: (suspend () -> String?)? = null
            override val gitWords = ""
            override suspend fun hasGit() = true
        }
        val place = Place("here", "This computer") { if (runs) pc.open() else throw ChannelClosed(ChannelClosed.NOT_RUNNING) }
        opens(platform, Found(place), setUp, table = pc.table, onSetUp = { noted++ }) {
            see("zerohead is not running")
            picture("desk-repair")
            check("not running")
            press("Repair zerohead")
            see("Restart this computer and try again.")
            assertEquals(0, noted)
            press("Repair zerohead")
            see("Add this computer to your account?")
            assertEquals(1, noted)
        }
    }

    /** Approval of the app does not give this computer's data to an existing account. */
    @Test
    fun theComputerComesWithTheApp() = world {
        val phone = phone()
        val pc = LocalZerohead(service, "server-b", "Laptop")
        opens(desktop(), Found(Place("here", "This computer") { pc.open() }), table = pc.table) { window ->
            see("Create your account")
            waitFor("the zerohead to answer") { pc.table.params("connect.status").isNotEmpty() || window.state.local.isNotEmpty() }
            ui.waitForIdle()
            signIn()
            press("Go on")
            see("Approve this computer on Pixel 9")
            looks(phone)
            assertTrue(phone.approver!!.state.value!!.newDevice)
            press("They match")
            yes(phone)
            see("Add this computer to your account?")
            assertEquals("none", pc.state)
            check("add this computer")
            stops("add this computer", window.desk)
            press("Add this computer")
            see("Say yes on Pixel 9")
            looks(phone)
            press("They match")
            yes(phone)
            see("Order the parts")
            assertEquals("attached", pc.state)
        }
        assertEquals(1, service.list!!.hosts.size)
    }

    @Test
    fun whatWasUsedWithAnotherAccountNeedsAYesHere() = everyLook {
        val pc = LocalZerohead(service, "server-a", "Laptop").apply {
            belongs = "somebody-else" to "ab".repeat(32)
            email = "old@acme.example"
        }
        opens(desktop(), Found(Place("here", "This computer") { pc.open() }), table = pc.table) {
            signUp()
            see("May this account use what is on this computer?")
            see("The companies here were used with another account, old@acme.example.")
            see("The devices of this account are Laptop.")
            picture("desk-trust")
            check("trust")
            press("Not now")
            see("Order the parts")
            assertNull(pc.accepted)
            assertEquals("none", pc.state)
            assertTrue(service.list!!.hosts.isEmpty())
            press("Switch company or computer, now Acme Robotics on This computer")
            press("Account and devices")
            see("It is not in your account, so only this app can open it.")
            press("Add it…")
            press("Yes, add this computer")
            see("Order the parts")
            waitFor("it to be in") { pc.state == "attached" }
            // The list of this app, which it made or verified itself.
            assertEquals(service.accountId to service.list!!.id, pc.accepted)
            assertEquals(listOf("account.trust_new_list", "account.attach"), pc.changes)
            assertEquals(0, pc.early)
        }
    }

    /** A yes to the account is no yes to a list. This computer hears of the list only after the number. */
    @Test
    fun noListIsTrustedBeforeTheNumber() = world {
        val phone = phone()
        val pc = LocalZerohead(service, "server-b", "Laptop").apply { belongs = "somebody-else" to "ab".repeat(32) }
        opens(desktop(), Found(Place("here", "This computer") { pc.open() }), table = pc.table) {
            signIn()
            press("Go on")
            see("Approve this computer on Pixel 9")
            looks(phone)
            press("They match")
            yes(phone)
            see("May this account use what is on this computer?")
            see("Nothing here is used before the numbers match.")
            press("Yes, add this computer")
            see("Say yes on Pixel 9")
            looks(phone)
            see("Does Pixel 9 show the same number?")
            assertEquals(emptyList(), pc.changes)
            press("They are different")
            see("The other device showed another number")
            assertNull(pc.accepted)
            assertEquals("none", pc.state)
            assertEquals(listOf("account.withdraw_offer"), pc.changes)

            does {
                phone.request(RequestStep.OVER)
                phone.approver!!.close()
            }
            press("Yes, add this computer")
            see("Say yes on Pixel 9")
            looks(phone)
            see("Does Pixel 9 show the same number?")
            press("They match")
            assertNull(pc.accepted)
            yes(phone)
            waitFor("it to be in") { pc.state == "attached" }
            assertEquals(listOf("account.withdraw_offer", "account.trust_new_list", "account.attach"), pc.changes)
            assertEquals(0, pc.early)
        }
    }

    /** What saving, setting up from a file and removing ask of the account. */
    @Test
    fun theAccountForTheDataScreens() = world {
        val pc = LocalZerohead(service, "server-a", "Laptop").apply { belongs = "somebody-else" to null }
        opens(desktop(), Found(Place("here", "This computer") { pc.open() }), table = pc.table) { window ->
            waitFor("the account") { window.gate.data != null }
            val data = window.gate.data!!
            assertNull(data.email)
            signUp()
            press("Not now")
            see("Tasks")
            assertSame(data, window.gate.data)
            assertEquals(EMAIL, data.email)
            // The page about another account has to be answered first.
            var said: String? = null
            does { said = runCatching { data.letIn(app.zerohead.mobile.data.Computer(app.zerohead.mobile.rpc.RpcClient { error("nobody asks it") })) }.exceptionOrNull()?.message }
            assertTrue("used with another account" in said.orEmpty(), said)
            assertTrue(service.list!!.hosts.isEmpty())

            // The commands put it into the account, so it is not this app's own. It goes with this computer all the same.
            does {
                val key = pc.key
                val made = service.register("Laptop", key.toBase64Url(), "server-a")
                val member = window.gate.owner!!.account.member!!
                member.change("Add") { list -> if (list.host(made.id) == null) listOf(Body.Host(HostRecord("server-a", key.toHex(), made.id, 1, "Laptop", "windows", null))) else emptyList() }
                pc.list = service.list
                pc.computerId = made.id
                pc.state = "attached"
            }
            pc.table.event("account.changed")
            press("Switch company or computer, now Acme Robotics on This computer")
            press("Account and devices")
            see("It counts as a device of its own")
            waitFor("this computer to go along") { window.gate.owner!!.account.member!!.state.value.mine.isNotEmpty() }
            does { data.leave() }
            assertTrue(service.list!!.hosts.isEmpty())
            assertEquals(true, pc.stopped)
            assertNull(data.email)
            assertSame(data, window.gate.data)
            see("Skip sign-in")
        }
    }

    /** What the computer itself says about who can open it. */
    @Test
    fun whoStillOpensThisComputer() = everyLook {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        opens(desktop(), Found(Place("here", "This computer") { pc.open() }), table = pc.table) {
            signUp()
            see("Tasks")
            pc.fromBefore = listOf("old-1" to "Old browser")
            pc.commandsMayApprove = true
            pc.table.event("account.changed")
            press("Switch company or computer, now Acme Robotics on This computer")
            press("Account and devices")
            see("Every program on this computer can let devices into your account")
            see("Old browser")
            picture("desk-this-computer")
            check("this computer")
            press("Turn away")
            gone("Old browser")
        }
    }

    @Test
    fun twoListsAtTheComputer() = everyLook {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val platform = desktop()
        opens(platform, Found(Place("here", "This computer") { pc.open() }), table = pc.table) {
            signUp()
            see("Order the parts")
            val list = service.list!!
            fun branch(head: String, vararg names: String) = of("head" to head, "count" to 3, "devices" to names.map { of("key_id" to "00", "name" to it, "platform" to "windows", "may_approve" to true) }, "computers" to listOf("Laptop"))
            pc.branches = listOf(branch(list.head, "Laptop"), branch("cd".repeat(32), "Laptop", "Stranger"))
            pc.state = "branch"
            pc.table.event("account.changed")
            see("two different lists of your devices")
            press("Look at both")
            see("The one this app knows")
            see("Devices: Laptop, Stranger")
            picture("desk-branch")
            check("two lists")
            press("This one is right")
            see("This app knows the other list.")
            press("Go back")
            press("Decide later")
            see("two different lists of your devices")
            press("Look at both")
            press("This one is right")
            press("Go by this list")
            waitFor("the choice") { pc.state == "attached" }
            gone("two different lists of your devices")

            // In the one it goes by, this computer was removed. The other one can still be chosen.
            pc.branches = listOf(branch(list.head, "Laptop"), branch("cd".repeat(32), "Laptop", "Pixel 9"))
            pc.state = "removed"
            pc.table.event("account.changed")
            see("it is not in your account any more")
            assertFalse(has("Add this computer to your account?"))
            press("Look at both")
            see("Devices: Laptop, Pixel 9")
        }
    }

    @Test
    fun aRequestIsSaidAlsoWhileTheWindowIsClosed() = world {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val platform = desktop()
        val first = account(platform, opens = false)
        does {
            first.signUp(EMAIL, PASSWORD)
            first.entering().confirmEmail("123456")
            first.entering().protect()
        }
        val other = account(MemoryPlatform(SERVICE, service = service.engine, deviceName = "Pixel 9"))
        does {
            other.signIn(EMAIL, PASSWORD)
        }
        val joiner = (other.entering().step.value as app.zerohead.mobile.account.EnterStep.Approve).joiner
        scope.launch { joiner.run() }
        val tray = Tray()
        opens(platform, Found(Place("here", "This computer") { pc.open() }), tray = tray, table = pc.table) {
            waitFor("the notice") { tray.alerts.isNotEmpty() }
            assertEquals("A new device wants to sign in", tray.alerts.single().first)
            main { tray.alerts.single().second() }
            see("Is this you?")
            see("This was not me")
        }
    }

    @Test
    fun theApprovalPasswordIsChanged() = everyLook {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val platform = desktop()
        platform.signingKeys.with = Confirmation.PASSWORD
        platform.signingKeys.password = ApprovalPassword()
        val first = account(platform, opens = false)
        does {
            first.signUp(EMAIL, PASSWORD)
            first.entering().confirmEmail("123456")
            first.entering().protect()
        }
        assertNotNull(first.member)
        opens(platform, Found(Place("here", "This computer") { pc.open() }), table = pc.table) {
            see("Add this computer to your account?")
            press("Not now")
            press("Switch company or computer, now Acme Robotics on This computer")
            press("Account and devices")
            see("It asks for your approval password.")
            press("Change it")
            see("nobody can reset it")
            check("password")
            picture("desk-approval-password")
            type("Approval password now", "the first one")
            type("New approval password", "the second one")
            type("Once more", "the third one")
            press("Change it")
            see("The two new ones are not the same.")
            type("Once more", "the second one")
            press("Change it")
            see("It is changed")
            see("can still use the old password")
            see("remove this computer from your account and add it again")
            assertEquals("the first one" to "the second one", platform.signingKeys.changed)
        }
    }

    // The fourth review

    /** The app was closed while Windows asked. Nothing was signed, so this computer is in no list. */
    @Test
    fun addingThisComputerBeginsAgainAfterTheAppWasClosedInBetween() = world {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val platform = desktop()
        val found = Found(Place("here", "This computer") { pc.open() })
        var then: String? = null
        opens(platform, Found()) { signUp(); see("Set up zerohead on this computer") }
        opens(platform, found, table = pc.table) {
            see("Add this computer to your account?")
            // What is kept at the moment of the question.
            service.lie = { path, answer -> answer.also { if (path == "POST /v1/trust/check") then = runBlocking { platform.secrets.get(MEMBERSHIP) } } }
            platform.signingKeys.refuse = SigningRefused.saidNo()
            press("Add this computer")
            waitFor("the question") { platform.signingKeys.asked.contains("Add this computer") }
        }
        service.lie = null
        platform.signingKeys.refuse = null
        assertNotNull(then)
        assertTrue(service.list!!.hosts.isEmpty())
        does { platform.secrets.set(MEMBERSHIP, then) }
        opens(platform, found, table = pc.table) {
            waitFor("a page") { has("Tasks") || has("Add this computer to your account?") }
            assertTrue(has("Add this computer to your account?"))
            // Its place from before was given back, and it gets another one.
            waitFor("the place to be free") { service.computers.isEmpty() }
            press("Add this computer")
            see("Order the parts")
            waitFor("it to be in") { pc.state == "attached" }
            assertEquals(1, service.list!!.hosts.size)
        }
    }

    /** Whoever used this computer before did not sign it out. It is in their account, and the person here says yes to this one. */
    @Test
    fun aComputerThatIsStillInAnotherAccountCanBeAddedAfterAYes() = world {
        val pc = LocalZerohead(service, "server-a", "Laptop")
        val before = World(drawn).also { it.service.accountId = "somebody-else" }
        try {
            val owner = before.phone()
            before.does {
                val key = pc.key
                val made = before.service.register("Laptop", key.toBase64Url(), "server-a")
                owner.member!!.change("Add") { list -> if (list.host(made.id) == null) listOf(Body.Host(HostRecord("server-a", key.toHex(), made.id, 1, "Laptop", "windows", null))) else emptyList() }
                pc.computerId = made.id
            }
            pc.list = before.service.list
        } finally {
            before.scope.cancel()
        }
        pc.state = "attached"
        pc.email = "old@acme.example"
        pc.belongs = "somebody-else" to pc.list!!.id
        opens(desktop(), Found(Place("here", "This computer") { pc.open() }), table = pc.table) {
            signUp()
            see("May this account use what is on this computer?")
            see("It leaves old@acme.example. Devices of that account can no longer open it.")
            picture("desk-still-in-another-account")
            see("Until then it stays in the other account")
            check("in another account")
            press("Yes, add this computer")
            waitFor("it to be in") { pc.list?.id == service.list!!.id }
            see("Order the parts")
            assertEquals(listOf("account.trust_new_list", "account.attach"), pc.changes)
            assertEquals(0, pc.early)
            assertEquals(1, service.list!!.hosts.size)
        }
    }

    // The fifth review

    /**
     * It is linked to another account since before there were lists, as every computer that used Connect until now.
     * After the yes it needs a place and a key of its own here: Connect takes no computer of another account
     * (`Change.attach` in `connect/src/trust/store.ts`), and the zerohead takes no key of the link for this account
     * (`check_attach` in `crates/server/src/account/mod.rs`).
     */
    @Test
    fun aComputerThatWasLinkedBeforeToAnotherAccountCanBeAddedAfterAYes() = world {
        val pc = LocalZerohead(service, "server-a", "Laptop").apply {
            linked = "computer-theirs" to "zhc_theirs"
            belongs = "somebody-else" to null
            email = "old@acme.example"
        }
        val theirs = pc.key.toHex()
        opens(desktop(), Found(Place("here", "This computer") { pc.open() }), table = pc.table) {
            signUp()
            see("The companies here were used with another account, old@acme.example.")
            // Its credential names that computer, whoever asks with it.
            service.computers += StandInConnect.Host("computer-theirs", "Laptop", pc.key.toBase64Url(), "zhc_theirs", null)
            press("Yes, add this computer")
            waitFor("it to be in the list") { service.list!!.hosts.isNotEmpty() }
            val host = service.list!!.hosts.single().record
            assertTrue(host.computerId != "computer-theirs" && host.hostKey != theirs, "this account's list got ${host.computerId}, the computer of the other account, with its key: ${host.hostKey == theirs}")
        }
    }

    /** The same where the phone has to say yes. It does, and then the zerohead here has to take what the phone signed. */
    @Test
    fun aComputerThatWasLinkedBeforeToAnotherAccountIsInAfterThePhoneSaidYes() = world {
        val phone = phone()
        val pc = LocalZerohead(service, "server-b", "Laptop").apply {
            linked = "computer-theirs" to "zhc_theirs"
            belongs = "somebody-else" to null
            email = "old@acme.example"
        }
        opens(desktop(), Found(Place("here", "This computer") { pc.open() }), table = pc.table) {
            signIn()
            press("Go on")
            see("Approve this computer on Pixel 9")
            looks(phone)
            press("They match")
            yes(phone)
            see("May this account use what is on this computer?")
            press("Yes, add this computer")
            see("Say yes on Pixel 9")
            looks(phone)
            press("They match")
            yes(phone)
            waitFor("the list to have it") { service.list!!.hosts.isNotEmpty() }
            waitFor("zerohead to have been told") { "account.attach" in pc.changes }
            see("Order the parts")
            press("Switch company or computer, now Acme Robotics on This computer")
            press("Account and devices")
            see("Devices, 2 of 3")
            assertEquals("attached", pc.state, "the list has it, the zerohead took it as: ${pc.changes}, and the page says that it is told later: ${has("Your account has it, and it is told as soon as it answers.")}")
        }
    }
}
