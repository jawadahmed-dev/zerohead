package app.zerohead.mobile.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.TestPhone
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A start as somebody has it every day: signed in from the files in the app's folder, and zerohead found by its
 * access file and opened through a real socket. `scripts/desktop-archive.sh` also learns here which classes a
 * start needs, so it goes on to the screens that people open first.
 */
@OptIn(ExperimentalTestApi::class)
class WholeStartTest {
    @Test
    fun aSignedInAppOpensToday() {
        val app = privateFolder(Files.createTempDirectory("start-app"))
        val data = Files.createTempDirectory("start-data")
        signedInFolder(app, NO_CONNECT, "s1")
        val computer = TableComputer(ANSWERS)
        StandIn("zha_one", behind = computer).use { server ->
            server.announce(data, "zha_one")
            DesktopPlatform(app, "0.1.0").use { real ->
                val platform = object : Platform by real { override val serviceUrl = NO_CONNECT }
                val desk = Desk(Keys(mac = false), GivenFiles(), platform.settings)
                val state = DesktopState(LocalFinder(data, Os.LINUX, Programs.Real), platform.settings)
                val gate = SignedIn(platform, state)
                runDesktopComposeUiTest(1280, 800) {
                    val window = TestPhone(this, computer, 1f, 1280, finger = 26)
                    setContent {
                        window.backs = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
                        DesktopBackground(desk, state, gate)
                        CompositionLocalProvider(LocalDensity provides Density(1f)) { DesktopApp(platform, desk, state, gate) }
                    }
                    window.see("need you")
                    window.press(window.labels().first { it.startsWith("Ada, ") })
                    window.see("And with shipping?")
                    // What people open first, so that its classes are in the archive too.
                    window.press("Search workspace")
                    window.see("Type to find a screen")
                    window.escape()
                    window.press("Tasks")
                    window.see("Order the parts")
                    window.press("Library")
                    window.press("Settings")
                    window.see("Search settings")
                    window.press("Today")
                    window.see("need you")
                }
            }
        }
        assertEquals(emptyList(), computer.refused.distinct(), "the computer refuses these")
        for (folder in listOf(app, data)) {
            val _ = folder.toFile().deleteRecursively()
        }
    }
}
