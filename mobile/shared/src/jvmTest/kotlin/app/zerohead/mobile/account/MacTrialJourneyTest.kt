@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package app.zerohead.mobile.account

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.zerohead.mobile.desktop.*
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.removal.DesktopComputer
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.TestPhone
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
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
                            type("Email", "shop-${UUID.randomUUID()}@trial.test")
                            type("Password", UUID.randomUUID().toString())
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
                            next("Set up zerohead here")
                            confirm()
                        }
                        until("Today") { own.settings.get("trial.last") != null && gate.owner?.account?.member != null }
                        assertEquals(1, gate.owner?.account?.member?.state?.value?.list?.hosts?.size)
                        val ada = SemanticsMatcher("Ada") { node -> SemanticsActions.OnClick in node.config && node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("Ada, ") } }
                        until("the sample agent") { ui.onAllNodes(ada).fetchSemanticsNodes().isNotEmpty() }
                        ui.onAllNodes(ada).onFirst().performSemanticsAction(SemanticsActions.OnClick)
                        shows("The morning orders")
                        shows("Open in browser")
                        pressFirst("Settings")
                        shows("App memory:")
                        assertTrue(Files.exists(trial.bin.resolve("zerohead")))
                        if (!first) {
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
