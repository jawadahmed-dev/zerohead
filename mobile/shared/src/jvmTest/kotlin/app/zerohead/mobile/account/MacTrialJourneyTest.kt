@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package app.zerohead.mobile.account

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.zerohead.mobile.desktop.*
import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.data.ChatMediaApi
import app.zerohead.mobile.data.agents
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.lib.text
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.shared.offlinePage
import app.zerohead.mobile.removal.DesktopComputer
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.TestPhone
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.Dispatchers
import org.junit.Assume.assumeTrue

/** Real desktop screens, their packed helpers and a real LaunchAgent, on a disposable runner only. */
class MacTrialJourneyTest {
    @Test
    fun installAndRemoveBesideTheOldApp() {
        assumeTrue(System.getenv("ZEROHEAD_MAC_JOURNEY") != null && System.getenv("GITHUB_ACTIONS") == "true")
        check(DesktopProduct.macTrial && CONNECT == "http://127.0.0.1:47936")
        val trial = checkNotNull(MacTrial.here)
        System.setProperty("compose.application.resources.dir", checkNotNull(System.getenv("ZEROHEAD_PACKED_HELPERS")))
        val password = checkNotNull(System.getenv("ZEROHEAD_TRIAL_APPROVAL"))
        fun open(first: Boolean) {
            DesktopPlatform(DesktopProduct.folder(), "0.0.0").use { own ->
                var quit = false
                val system = object : DeskSystem by DeskSystem.None { override val portableTrial = true }
                val desk = desktopDesk(own.settings, system = system, computer = DesktopComputer(own) { quit = true })
                val state = DesktopState(LocalFinder(), own.settings)
                val gate = SignedIn(own, state, checkNotNull(CarriedServer.find()))
                runDesktopComposeUiTest(1100, 800) {
                    val phone = TestPhone(this, TableComputer(emptyMap()), 1f, 1100, finger = 28)
                    setContent {
                        phone.backs = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
                        DesktopBackground(desk, state, gate)
                        CompositionLocalProvider(LocalDensity provides Density(1f)) { DesktopApp(own, desk, state, gate, Dispatchers.Unconfined) }
                    }
                    with(phone) {
                        fun until(words: String, test: () -> Boolean) {
                            println("Trial: waiting for $words")
                            try {
                                ui.waitUntil(words, 60_000, test)
                            } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
                                val stage = gate.owner?.account?.stage
                                val step = (stage as? Stage.Entering)?.entering?.step?.value
                                println("Trial step: ${gate.step?.let { it::class.simpleName }}; trouble: ${gate.trouble}; account: ${stage?.let { it::class.simpleName }}; sign-in: ${step?.let { it::class.simpleName }}; ${(step as? EnterStep.Failed)?.words}; approval: ${has("Approval password")}; Today: ${has("Today")}; last: ${own.settings.get("trial.last")}")
                                throw failure
                            }
                        }
                        fun shows(words: String) = until(words) { has(words) }
                        fun next(words: String) {
                            until(words) { presses(words) && enabled(words) }
                            press(words)
                        }
                        fun confirm() {
                            shows("Type the approval password of this computer.")
                            type("Approval password", password)
                            next("Confirm")
                        }
                        if (first) {
                            shows("Create your account")
                            next("Skip sign-up")
                            next("Set up zerohead here")
                        }
                        until("Today") { own.settings.get("trial.last") != null && (first || gate.owner?.account?.member != null) }
                        if (first) assertNull(gate.owner)
                        val ada = SemanticsMatcher("Ada") { node -> SemanticsActions.OnClick in node.config && node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("Ada, ") } }
                        until("the sample agent") { ui.onAllNodes(ada).fetchSemanticsNodes().isNotEmpty() }
                        ui.onAllNodes(ada).onFirst().performSemanticsAction(SemanticsActions.OnClick)
                        shows("The morning orders")
                        // The newest card is the lowest one, below the calculator and the page that hangs.
                        val opens = hasText("Open in browser") and hasClickAction()
                        fun orders() = ui.onAllNodes(opens).let { all -> all[all.fetchSemanticsNodes().withIndex().maxBy { it.value.boundsInRoot.top }.index] }
                        until("its button") { ui.onAllNodes(opens).fetchSemanticsNodes().isNotEmpty() }
                        orders().performSemanticsAction(SemanticsActions.OnClick)
                        until("page opened") { SemanticsProperties.Disabled !in orders().fetchSemanticsNode().config }
                        pressFirst("Settings")
                        shows("App memory:")
                        assertTrue(Files.exists(trial.bin.resolve("zerohead")))
                        if (first) {
                            next("Account and devices")
                            next("Sign in or create an account")
                            shows("Create your account")
                            val email = "shop-${UUID.randomUUID()}@trial.test"
                            val word = UUID.randomUUID().toString()
                            type("Email", email)
                            type("Password", word)
                            next("Create account")
                            shows("before it lets another device in.")
                            next("Go on")
                            shows("Once more")
                            type("Approval password", password)
                            type("Once more", password)
                            next("Use this one")
                            shows("Save your recovery code")
                            assertNotNull(gate.owner?.account?.newCode)
                            next("I have saved it")
                            confirm()
                            until("the Mac on the list") { gate.owner?.account?.member?.state?.value?.list?.hosts?.size == 1 }
                            val account = checkNotNull(gate.owner).account
                            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
                            val android = LiveDevice("Trial phone", MemoryPlatform(CONNECT, deviceName = "Trial phone"), scope)
                            fun <T> meanwhile(what: String, work: suspend () -> T): T {
                                val job = scope.async { work() }
                                until(what) { job.isCompleted }
                                return runBlocking { job.await() }
                            }
                            try {
                                val joining = meanwhile("phone to ask") {
                                    android.account.start()
                                    android.account.signIn(email, word)
                                    val joiner = assertIs<EnterStep.Approve>(android.account.entering().step.value).joiner
                                    android.life.launch { joiner.run() }
                                    joiner.until(JoinStep.WAITING)
                                    account.look(checkNotNull(account.member))
                                    joiner
                                }
                                next("Look at it")
                                shows("New sign-in: Trial phone")
                                until("the same six digits") { joining.state.value.step == JoinStep.COMPARE }
                                val number = checkNotNull(joining.state.value.number)
                                assertEquals(6, number.count { it.isDigit() })
                                assertEquals(number, account.approver?.state?.value?.number)
                                meanwhile("confirm on phone") { joining.theyMatch() }
                                next("They match")
                                confirm()
                                shows("Trial phone is in")
                                next("Done")
                                until("phone on the list") { android.account.member != null && android.account.stage !is Stage.Entering }
                                meanwhile("read Ada’s page through the relay") {
                                    android.account.openComputer(android.state.list.hosts.single().record.computerId)
                                    assertIs<ConnectionState.Connected>(android.account.settled())
                                    val api = assertIs<Stage.Open>(android.account.stage).api
                                    val shop = api.company(api.companies().single { it.name == "The sample shop" }.id)
                                    val bot = shop.agents.list().single { it.name == "Ada" }
                                    assertEquals("paused", bot.status)
                                    val chat = shop.chats.open(bot.id)
                                    val card = shop.chats.entries(chat.taskId).entries.mapNotNull { it.card }.single { it.payload.text("title") == "The morning orders" }
                                    val bytes = ChatMediaApi(shop).page(card.id, 0, false, false)
                                    assertTrue("24 loaves sold before noon" in bytes.decodeToString())
                                    assertTrue(offlinePage(bytes, false, false).isNotEmpty())
                                }
                            } finally { scope.cancel() }
                        } else {
                            assertEquals(1, gate.owner?.account?.member?.state?.value?.list?.hosts?.size)
                            scrollLast("Remove zerohead from this computer…")
                            next("Remove zerohead from this computer…")
                            next("Also delete my companies from this computer")
                            next("Go on…")
                            shows("Delete The sample shop for good?")
                            next("Delete and remove")
                            confirm()
                            shows("Your companies were deleted from this computer.")
                            next("Quit")
                            ui.waitUntil("quit", 15_000) { quit }
                        }
                    }
                }
            }
        }
        val first = System.getenv("ZEROHEAD_TRIAL_STEP") == "start"
        if (first) open(true)
        val plist = trial.user.resolve("Library/LaunchAgents/app.zerohead.zerohead-trial-devices.plist")
        val service = Files.readString(plist)
        check(CONNECT in service && "47937" in service && "ZEROHEAD_SERVICE_FROM_APP" !in service)
        check(!Files.exists(trial.data.resolve("app.json")))
        if (first) return
        open(false)
        check(!Files.exists(plist) && !Files.exists(trial.bin.resolve("zerohead")) && !Files.exists(trial.data.resolve("instance.sqlite")))
    }
}
