@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.geometry.Offset
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.shell.Section
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A key as the keyboard sends it, to what has the focus. */
internal fun TestPhone.key(key: Key, control: Boolean = false, shift: Boolean = false, alt: Boolean = false) {
    fun held(on: Boolean, which: Key, scope: androidx.compose.ui.test.KeyInjectionScope, block: () -> Unit) = if (on) with(scope) { withKeyDown(which) { block() } } else block()
    ui.onAllNodes(isRoot()).onFirst().performKeyInput {
        held(control, Key.CtrlLeft, this) { held(shift, Key.ShiftLeft, this) { held(alt, Key.AltLeft, this) { pressKey(key) } } }
    }
    ui.waitForIdle()
}

class LayoutTest {
    @Test
    fun theSidebarHasThePlacesAndTheTeam() = openDesk {
        see("need you")
        for (name in listOf("Today, 3 things need you", "Tasks", "Library", "Teams and settings", "Settings", "More")) assertTrue(count(name) > 0, name)
        see("Ada, Writes and answers")
        // What the month cost stands at its foot.
        see("Spent this month")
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
        see("Task 1")
    }

    @Test
    fun aNarrowWindowShowsOneOfThem() = openDesk(width = 820) {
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
        press("Teams and settings")
        see("Team")
    }

    @Test
    fun theKeysOpenADialogOverWhatIsThere() = openDesk { at ->
        see("need you")
        press("Tasks")
        see("Order the parts")
        key(Key.K, control = true)
        see("Search workspace")
        picture("desk-search")
        // Under a dialog no other key of the app does anything.
        key(Key.N, control = true)
        assertFalse(has("Give it to"))
        key(Key.Escape)
        gone("Close")
        assertTrue(has("Order the parts"))
        key(Key.Slash, control = true)
        see("Find in this chat")
        picture("desk-keys")
        assertEquals(1, at.desk.keys.dialogs)
    }

    @Test
    fun theEdgeOfTheSidebarIsDraggedAndKept() = openDesk { at ->
        see("need you")
        ui.onRoot().performMouseInput {
            moveTo(Offset(257f, 400f)); press(); moveTo(Offset(300f, 400f)); moveTo(Offset(337f, 400f)); release()
        }
        ui.waitForIdle()
        assertTrue(at.platform.settings.get("zerohead.sidebar_width")?.toInt() in 320..340)
    }

    @Test
    fun anotherComputerIsOnePressAway() {
        val other = TableComputer(app.zerohead.mobile.screens.ANSWERS + ("companies.list" to """{"companies":[{"id":"c1","name":"Night shift"}]}"""))
        openDesk(more = listOf(Place("wsl/Ubuntu", "Ubuntu", "Linux on this computer") { other })) { at ->
            see("Which one do you want to open?")
            picture("desk-which")
            press("This computer")
            see("Acme Robotics")
            press("Switch computer, now This computer")
            press("Ubuntu")
            see("Night shift")
            assertEquals("wsl/Ubuntu", at.platform.settings.get("zerohead.computer"))
        }
    }

    private fun TestPhone.labels(): List<String> = ui.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.OnClick))
        .fetchSemanticsNodes().flatMap { it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() } }
}
