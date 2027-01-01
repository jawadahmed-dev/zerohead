@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.TestLook
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The bar at the foot of the window, and the lead at the right while nothing else is open. */
class DockDeskTest {
    @Test
    fun theLeadIsThereUntilTheOwnerClosesHim() = openDesk(width = 1440, height = 900, lead = true) { at ->
        see("Message Ada")
        press("Tasks")
        see("Message Ada")
        press("Order the parts")
        gone("Message Ada")
        press("Close")
        see("Message Ada")
        press("Close")
        gone("Message Ada")
        assertEquals("off", at.platform.settings.get("zerohead.lead_open"))
        press(labels().first { it.startsWith("Ada, ") })
        see("Message Ada")
        press("Close")
        see("Message Ada")
        assertTrue(at.platform.settings.get("zerohead.lead_open") != "off")
    }

    /** It is the same chat in each section, so it does not move, load or forget anything. */
    @Test
    fun aChatStandsStillWhileTheSectionsChange() {
        for (lead in listOf(true, false)) openDesk(width = 1440, height = 900, lead = lead) {
            see("need you")
            if (!lead) press(labels().first { it.startsWith("Ada, ") })
            see("And with shipping?")
            ui.waitForIdle()
            val at = left("Message Ada")
            val asked = computer.params("bot_chats.entries").size
            ui.mainClock.autoAdvance = false
            for (section in listOf("Tasks", "Library", "Today")) {
                press(section)
                repeat(12) {
                    ui.mainClock.advanceTimeByFrame()
                    assertEquals(at, left("Message Ada"), "in $section, frame $it")
                }
            }
            ui.mainClock.autoAdvance = true
            ui.waitForIdle()
            assertEquals(asked, computer.params("bot_chats.entries").size, "it is not loaded again")
            press("Close")
            // Who opened the lead has him back at the right first.
            if (!lead) press("Close")
            gone("Message Ada")
        }
    }

    /** A task belongs to its section. The chat is there again beside the others. */
    @Test
    fun aTaskStaysInItsSection() = openDesk(width = 1440, height = 900, lead = true) {
        see("Message Ada")
        press("Tasks")
        press("Order the parts")
        gone("Message Ada")
        press("Library")
        see("Message Ada")
        press("Tasks")
        gone("Message Ada")
        see("Hide the list")
    }

    /** In a very wide window its settings stand beside the chat once they are asked for, and stay shut otherwise. */
    @Test
    fun thePanelOfAChatOpensBesideIt() = openDesk(width = 2560, height = 1500, lead = true) {
        see("Message Ada")
        assertFalse(has("What Ada is on"))
        press("Open Ada’s panel")
        see("What Ada is on")
        picture("dock-panel")
        check("the lead with the panel")
        press("Close Ada’s panel")
        gone("What Ada is on")
    }

    @Test
    fun aSmallWindowKeepsItsRoomForTheList() = openDesk(width = 1000, lead = true) {
        see("need you")
        assertFalse(has("Message Ada"))
    }

    @Test
    fun everybodyOpensSomebodyAndCloses() = openDesk(width = 1440, height = 900) {
        see("need you")
        press(labels().first { it.startsWith("Everybody,") })
        see("Add a teammate")
        picture("dock-everybody")
        check("everybody")
        pressLast("Ada, ")
        see("Message Ada")
        gone("Add a teammate")
    }

    private fun app.zerohead.mobile.screens.TestPhone.pressLast(start: String) = press(labels().last { it.startsWith(start) })

    @Test
    fun todayInEveryLookAndWidth() {
        for (look in TestLook.entries) for (design in listOf("ashfall", "photocopy")) for ((width, height) in listOf(2560 to 1500, 1440 to 900, 1000 to 560)) {
            openDesk(ANSWERS, look, width, height, chosen = mapOf("zerohead.design" to design), lead = true) {
                see("need you")
                if (width > 1040) see("Message Ada")
                picture("dock-$width-$design-${look.file}")
                check("Today at $width")
            }
        }
    }
}
