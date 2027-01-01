@file:OptIn(ExperimentalTestApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package app.zerohead.mobile.desktop

import app.zerohead.mobile.MemoryPlatform
import kotlin.test.assertNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.awaitCancellation
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.isFocused
import app.zerohead.mobile.screens.word
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.geometry.Offset
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.shell.Section
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A key as the window gets it: what has the focus is asked first, and the window itself when nothing has
 * it or wants it. On the main thread, which `performKeyInput` is not on: a screen that Enter opened there
 * was only half open.
 */
internal fun TestPhone.key(at: TestDesk, key: Key, control: Boolean = false, shift: Boolean = false, alt: Boolean = false) {
    fun event(type: KeyEventType) = KeyEvent(key, type, isCtrlPressed = control, isShiftPressed = shift, isAltPressed = alt)
    val focused = ui.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty()
    val root = if (focused) ui.onAllNodes(isRoot()).fetchSemanticsNodes().last().root else null
    main {
        val taken = root?.sendKeyEvent(event(KeyEventType.KeyDown)) == true
        if (!taken) at.desk.keys.after(event(KeyEventType.KeyDown))
        root?.sendKeyEvent(event(KeyEventType.KeyUp))
    }
    ui.waitForIdle()
}

class LayoutTest {
    @Test
    fun theBarHasThePlacesAndTheTeam() = openDesk {
        see("need you")
        for (name in listOf("Today, 3 things need you", "Tasks", "Library", "Team", "Settings", "More")) assertTrue(count(name) > 0, name)
        see("Ada, Writes and answers")
        // The role is read once, also when the line of a teammate at rest begins with it.
        for (row in labels().filter { it.startsWith("Ada, ") || it.startsWith("Bo, ") }) assertEquals(row.split(", ").distinct().joinToString(), row)
        // What the month cost stands at the top, and with its budget under More.
        see("this month")
        press("More")
        see("Spent this month")
        escape()
        gone("Spent this month")
        picture("desk-today")
        check("the first screen")
    }

    @Test
    fun aListStaysBesideWhatIsOpenedFromIt() = openDesk {
        see("need you")
        press("Tasks")
        press("Compare the prices of three suppliers")
        see("And with shipping?")
        assertTrue(has("Order the parts"), "the list is still there")
        picture("desk-task")
        // Another one takes its place, and Back has nothing of the first one.
        press("Order the parts")
        waitFor("the other task to be asked for") { computer.params("tasks.get").last().word("id") == "t1" || computer.params("tasks.get").last().word("task_id") == "t1" }
        assertEquals(1, count("Hide the list"))
        press("Hide the list")
        gone("More filters")
        press("Show the list")
        press("Close")
        gone("Hide the list")
        see("More filters")
        see("Order the parts")
    }

    @Test
    fun aNarrowWindowShowsOneOfThem() = openDesk(width = 700) {
        see("need you")
        press("Tasks")
        press("Compare the prices of three suppliers")
        see("And with shipping?")
        gone("Order the parts")
        press("Back")
        see("Order the parts")
    }

    @Test
    fun everySectionFitsTheWindow() {
        for (width in listOf(700, 1280)) openDesk(width = width) {
            see("need you")
            // The button carries the name of the place that is open.
            var more = "More"
            for (section in Section.entries.filterNot { it.inBar || it == Section.SETTINGS }) {
                press(more)
                press(section.label)
                more = section.label
                check("${section.label} at $width")
            }
            press("Settings")
            see("Search settings")
            check("Settings at $width")
        }
    }

    @Test
    fun aTeammateOpensItsChatAndNothingUnderIt() = openDesk {
        see("need you")
        press(labels().first { it.startsWith("Ada, ") })
        see("And with shipping?")
        picture("desk-chat")
        press(labels().first { it.startsWith("Kit, ") })
        see("Kit")
        press("Team")
        see("Team")
    }

    @Test
    fun fromTodayAChatOpensBesideThePath() {
        for (look in TestLook.entries) for (design in listOf("ashfall", "photocopy")) openDesk(look = look, width = 1440, height = 900, chosen = mapOf("zerohead.design" to design)) {
            see("need you")
            picture("desk-path-$design-${look.file}")
            check("Today")
            press(labels().first { it.startsWith("Ada, ") })
            see("Message Ada")
            assertTrue(has("need you"), "the path is still there")
            picture("desk-path-chat-$design-${look.file}")
            check("Today with a chat")
            // The first one closes the chat, and the lead is back. The second one puts him away.
            press("Close")
            press("Close")
            gone("Message Ada")
            // What is open on the right has its buttons there.
            pressFirst("Look first")
            see("Open on the right")
            picture("desk-path-task-$design-${look.file}")
            check("Today with a task")
            press("Close")
            gone("Open on the right")
        }
    }

    @Test
    fun theKeysOpenADialogOverWhatIsThere() = openDesk { at ->
        see("need you")
        press("Tasks")
        see("Order the parts")
        key(at, Key.K, control = true)
        see("Type to find a screen")
        picture("desk-search")
        // Under a dialog no other key of the app does anything.
        key(at, Key.N, control = true)
        assertFalse(has("Create task"))
        escape()
        gone("Type to find a screen")
        assertTrue(has("Order the parts"))
        key(at, Key.Slash, control = true)
        see("Find in this chat")
        picture("desk-keys")
        assertEquals(1, at.desk.keys.dialogs)
    }

    @Test
    fun theEdgeOfWhatIsOpenIsDraggedAndKept() = openDesk { at ->
        press("Tasks")
        press("Compare the prices of three suppliers")
        see("And with shipping?")
        ui.onRoot().performMouseInput {
            moveTo(Offset(720f, 400f)); press(); moveTo(Offset(680f, 400f)); moveTo(Offset(640f, 400f)); release()
        }
        ui.waitForIdle()
        assertTrue(at.platform.settings.get("zerohead.open_width")?.toInt() in 625..655)
    }

    @Test
    fun anotherComputerIsOnePressAway() {
        val other = TableComputer(app.zerohead.mobile.screens.ANSWERS + ("companies.list" to """{"companies":[{"id":"c1","name":"Night shift"}]}"""))
        openDesk(more = listOf(Place("wsl/Ubuntu", "Ubuntu", "Linux on this computer") { other.again() })) { at ->
            see("Which one do you want to open?")
            picture("desk-which")
            press("This computer")
            see("Acme Robotics")
            press("Tasks")
            press("Compare the prices of three suppliers")
            see("And with shipping?")
            press("Switch company or computer, now Acme Robotics on This computer")
            see("Linux on this computer")
            picture("desk-switcher")
            check("the switcher")
            press("Night shift on Ubuntu")
            see("Switch company or computer, now Night shift on Ubuntu")
            assertEquals("wsl/Ubuntu", at.platform.settings.get("zerohead.computer"))
            assertFalse(has("And with shipping?"))
            // Each is as it was left.
            press("Switch company or computer, now Night shift on Ubuntu")
            press("Acme Robotics on This computer")
            see("And with shipping?")
        }
    }

    /** One press changes both, and each company says which computer it is on. */
    @Test
    fun aCompanyOnAnotherComputerIsOnePressAway() {
        val other = TableComputer(app.zerohead.mobile.screens.ANSWERS + ("companies.list" to """{"companies":[{"id":"c1","name":"Night shift"},{"id":"c2","name":"Bakery"}]}"""))
        openDesk(more = listOf(Place("wsl/Ubuntu", "Ubuntu") { other.again() }), chosen = mapOf("zerohead.computer" to "here")) {
            see("need you")
            press("Switch company or computer, now Acme Robotics on This computer")
            press("Bakery on Ubuntu")
            see("Switch company or computer, now Bakery on Ubuntu")
            // It was wanted once. The next choice there stays.
            press("Switch company or computer, now Bakery on Ubuntu")
            press("Night shift")
            see("Switch company or computer, now Night shift on Ubuntu")
        }
    }

    @Test
    fun aComputerThatIsOffKeepsItsCompaniesInTheList() {
        fun off(id: String, name: String) = Place(id, name, "Linux") { throw app.zerohead.mobile.connect.ChannelClosed(4002) }
        val known = """{"attic":[{"id":"c9","name":"Attic Books"}],"gone":[{"id":"c8","name":"Old Shop"}]}"""
        openDesk(more = listOf(off("attic", "Attic PC"), off("cellar", "Cellar PC")), chosen = mapOf("zerohead.computer" to "here", "zerohead.known_companies" to known)) { at ->
            see("need you")
            press("Switch company or computer, now Acme Robotics on This computer")
            waitFor("both to be off") { count("Offline") == 2 || labels().count { "Offline" in it } == 2 }
            assertTrue(presses("Attic Books on Attic PC"))
            assertTrue(presses("Open Cellar PC"), "one that was never seen can still be opened")
            picture("desk-switcher-off")
            val kept = at.platform.settings.get("zerohead.known_companies").orEmpty()
            assertTrue("Acme Robotics" in kept && "Attic Books" in kept, kept)
            assertFalse("Old Shop" in kept, kept)
        }
    }

    @Test
    fun theOnlyOneOpensBeforeLinuxHasAnswered() = runBlocking {
        val here = Place("this", "This computer") { error("not opened") }
        val slow = object : Finder {
            override fun remembered(id: String) = null
            override suspend fun look(found: (List<Place>) -> Unit) {
                found(listOf(here))
                awaitCancellation()
            }
        }
        val settings = MemoryPlatform().settings
        suspend fun started() = DesktopState(slow, settings).also { assertNull(withTimeoutOrNull(50) { it.look() }) }
        val first = started()
        assertNull(first.now(first.local), "there may be another one, which the owner has to choose from")
        first.opened(here)
        val second = started()
        assertEquals(here, second.now(second.local))
        // It is not a choice: when it is gone, it is not held on to.
        assertNull(second.chosenId)
        val ubuntu = Place("wsl/Ubuntu", "Ubuntu") { error("not opened") }
        assertEquals(here, second.now(listOf(ubuntu, here)), "one that is found later stands in the switcher")
        assertNull(second.now(listOf(ubuntu)))
        second.forget(here)
        assertNull(second.now(listOf(ubuntu, here)), "a removed one is not remembered")
        val third = started()
        assertNull(third.now(third.local))
    }
}

internal fun TestPhone.labels(): List<String> = ui.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.OnClick))
    .fetchSemanticsNodes().flatMap { it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() } }
