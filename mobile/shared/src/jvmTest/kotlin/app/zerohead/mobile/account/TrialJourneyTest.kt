@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package app.zerohead.mobile.account

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import app.zerohead.mobile.desktop.DesktopApp
import app.zerohead.mobile.desktop.DesktopBackground
import app.zerohead.mobile.desktop.DesktopPlatform
import app.zerohead.mobile.desktop.DesktopState
import app.zerohead.mobile.desktop.LocalFinder
import app.zerohead.mobile.desktop.SignedIn
import app.zerohead.mobile.desktop.desktopDesk
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.TestPhone
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.Dispatchers
import org.junit.Assume.assumeTrue

/** scripts/trial/test.py hands the packed window's folder to the same screens with test input. */
class TrialJourneyTest {
    @Test
    fun aFirstDeviceAndItsComputer() {
        assumeTrue(System.getenv("ZEROHEAD_TRIAL_TEST") == "yes" && System.getenv("GITHUB_ACTIONS") == "true")
        val root = Path.of(System.getenv("ZEROHEAD_HOME")).parent
        val mail = Files.readString(root.resolve("mail.url"))
        check(Regex("http://127[.]0[.]0[.]1:[0-9]+/[a-f0-9]{64}").matches(mail))
        System.setProperty("compose.application.resources.dir", root.resolve("app/lib/app/resources").toString())
        DesktopPlatform(root.resolve("choices/zerohead-trial"), "0.0.0").use { own ->
            val platform = object : Platform by own {
                override val serviceUrl = "http://127.0.0.1:47932"
            }
            val desk = desktopDesk(own.settings)
            val state = DesktopState(LocalFinder(), own.settings)
            val gate = SignedIn(platform, state)
            runDesktopComposeUiTest(1100, 800) {
                val phone = TestPhone(this, TableComputer(emptyMap()), 1f, 1100, finger = 28)
                setContent {
                    DesktopBackground(desk, state, gate)
                    CompositionLocalProvider(LocalDensity provides Density(1f)) { DesktopApp(platform, desk, state, gate, Dispatchers.Unconfined) }
                }
                with(phone) {
                    fun shows(words: String) = ui.waitUntil(words, 60_000) { has(words) }
                    fun next(words: String) {
                        ui.waitUntil(words, 60_000) { presses(words) && enabled(words) }
                        press(words)
                    }
                    shows("Create your account")
                    ui.waitUntil("the trial computer", 60_000) { gate.owner?.platform?.beside != null }
                    type("Email", "trial-${UUID.randomUUID()}@interop.test")
                    type("Password", UUID.randomUUID().toString())
                    next("Create account")
                    shows("Type the 6 digits")
                    fun digits() = Regex("[0-9]{6}").find(URI(mail).toURL().readText())?.value
                    ui.waitUntil("local email", 20_000) { digits() != null }
                    type("The 6 digits", checkNotNull(digits()))
                    next("Go on")
                    shows("zerohead asks for it before it lets another device in.")
                    next("Go on")
                    shows("Once more")
                    val approval = UUID.randomUUID().toString()
                    type("Approval password", approval)
                    type("Once more", approval)
                    next("Use this one")
                    shows("Save your recovery code")
                    assertNotNull(gate.owner?.account?.newCode)
                    next("I have saved it")
                    ui.waitUntil("adding this computer", 60_000) { has("Add this computer to your account?") || has("Type the approval password of this computer.") }
                    if (has("Add this computer to your account?")) next("Add this computer")
                    shows("Type the approval password of this computer.")
                    type("Approval password", approval)
                    next("Confirm")
                    if (Files.exists(root.resolve("data/.restore-hold"))) {
                        next("What is left to do")
                        shows("Your companies are here. Your agents wait for you.")
                    } else shows("Start with one bot")
                    assertEquals(1, gate.owner?.account?.member?.state?.value?.list?.hosts?.size)
                }
            }
        }
    }
}
