@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.data.ThisComputer
import kotlinx.coroutines.Dispatchers
import kotlin.test.assertEquals

/** Another program's files, as a test gives them. */
internal class GivenFiles : DeskFiles {
    var copied: List<PhoneFile> = emptyList()
    override fun canPaste() = copied.isNotEmpty()
    override suspend fun paste() = copied.map { Result.success(it) }
    override fun canDrop(event: DragAndDropEvent) = false
    override fun drop(event: DragAndDropEvent): suspend () -> List<Result<PhoneFile>> = { emptyList() }

    private class One(val file: PhoneFile) : Kept

    /** What was put on the clipboard. */
    val given = mutableListOf<PhoneFile>()
    override suspend fun keep(file: PhoneFile): Kept = One(file)
    override fun copy(file: Kept) = given.plusAssign((file as One).file)

    /** What the system's dialogs answer. Without one the app has none to ask. */
    var folder: String? = null
    var path: String? = null
    override val asks get() = folder != null || path != null
    override suspend fun folder(title: String, from: String?) = folder
    override suspend fun file(title: String, endings: List<String>) = path
    override suspend fun target(title: String, name: String) = path
}

/** Finds what a test puts here. */
internal class GivenPlaces(private vararg val places: Place) : Finder {
    override fun remembered(id: String) = places.firstOrNull { it.id == id }
    override suspend fun look(found: (List<Place>) -> Unit) = found(places.toList())
}

/** What a test of the desktop app works with, beside its window. */
internal class TestDesk(val desk: Desk, val platform: MemoryPlatform, val files: GivenFiles, val state: DesktopState)

/**
 * The whole desktop app in a window of [width] by [height] that nobody sees, with a computer that
 * answers from [answers]. Things to press are smaller than on a phone, and [TestPhone.check] knows it.
 */
internal fun openDesk(
    answers: Map<String, String> = ANSWERS,
    look: TestLook = TestLook.DARK,
    width: Int = 1280,
    height: Int = 800,
    chosen: Map<String, String> = emptyMap(),
    more: List<Place> = emptyList(),
    gate: AccountGate = NoAccountYet,
    system: DeskSystem = DeskSystem.None,
    local: ThisComputer = ThisComputer.None,
    /** The files of messages that were not sent. They stay with the app's folder when it ends. */
    waiting: WaitingFiles = InMemory(),
    /** Whether the lead's chat stands at the right by itself. Without it a test sees only what it opened. */
    lead: Boolean = false,
    painter: app.zerohead.mobile.shared.PagePainter? = null,
    test: TestPhone.(TestDesk) -> Unit,
) {
    val computer = TableComputer(answers)
    val platform = MemoryPlatform(chosen = mapOf("zerohead.lead_open" to if (lead) "on" else "off") + chosen + mapOf("zerohead.theme" to look.file))
    val files = GivenFiles()
    // A test opens nobody's browser.
    val links = object : UriHandler {
        override fun openUri(uri: String) = Unit
    }
    val desk = Desk(Keys(mac = false), files, platform.settings, system = system, computer = local, waiting = waiting)
    val state = DesktopState(GivenPlaces(Place("here", "This computer") { computer.again() }, *more.toTypedArray()), platform.settings)
    runDesktopComposeUiTest(width, height) {
        val window = TestPhone(this, computer, 1f, width, finger = 26)
        setContent {
            window.backs = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DesktopBackground(desk, state, gate)
            CompositionLocalProvider(LocalDensity provides Density(1f), LocalUriHandler provides links, app.zerohead.mobile.shared.LocalPagePainter provides painter) { DesktopApp(platform, desk, state, gate, Dispatchers.Unconfined) }
        }
        try {
            window.test(TestDesk(desk, platform, files, state))
        } catch (problem: Throwable) {
            // The end of the window may fail too, and would hide this one.
            problem.printStackTrace()
            throw problem
        }
    }
    assertEquals(emptyList(), computer.refused.distinct(), "the computer refuses these")
}

/** What the window makes of Esc when nothing under the focus wanted it. A test's window does not do it by itself. */
internal fun TestPhone.escape() {
    main {
        val input = DirectNavigationEventInput()
        checkNotNull(backs).addInput(input)
        input.backCompleted()
        checkNotNull(backs).removeInput(input)
    }
    ui.waitForIdle()
}
