package app.zerohead.mobile.screens

import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import app.zerohead.mobile.shell.Section
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShellTest {
    @Test
    fun moreIsAPageWithWhatIsTrueNow() = everyLook("more", ANSWERS + mapOf(
        "connectors.list" to """{"connectors":[{"id":"k1","kind":"mcp","name":"Print shop","enabled":true},{"id":"k2","kind":"mcp","name":"Gmail","enabled":false}]}""",
    )) {
        see("need you")
        press("More")
        see("Graph")
        see("1 setup step left")
        see("$73.80 this month")
        see("1 waits for your yes or no")
        see("One at work now")
        see("Print shop")
        assertFalse(has("Gmail"))
        see("On. Your team works here.")
    }

    @Test
    fun moreInPhotocopy() {
        for (look in TestLook.entries) openApp(look = look, chosen = mapOf("zerohead.design" to "photocopy")) {
            see("need you")
            press("More")
            see("Spending")
            picture("more-photocopy-${look.file}")
        }
    }

    @Test
    fun backFromAPlaceInMoreLeadsToWhatWasThereBefore() = openApp {
        val swipe = DirectNavigationEventInput()
        main { backs!!.addInput(swipe) }
        fun back() = main { swipe.backStarted(NavigationEvent(progress = 0f)); swipe.backCompleted() }
        see("need you")
        press("More")
        see("The computer")
        back()
        gone("The computer")
        press("More")
        press("Runs")
        see("run is going")
        back()
        see("need you")
        gone("The computer")
        // Pressed on its own page it goes back too.
        press("More")
        see("The computer")
        press("More")
        gone("The computer")
    }

    @Test
    fun everySectionOpensAndSaysWhatItIs() = openApp {
        see("need you")
        for (section in Section.entries.filterNot { it.inBar }) {
            press("More")
            press(section.label)
            // These start with a sentence, as on the web.
            see(mapOf(Section.GRAPH to "Search the graph", Section.RUNS to "run is going", Section.ROUTINES to "No routines yet")[section] ?: section.label)
            check(section.label)
        }
    }

    private val onePage = ANSWERS + mapOf(
        "memory.list" to """{"pages":[{"path":"decisions/paper.md","title":"Paper for the notebook","changed_at":$NOW}]}""",
        "memory.read" to """{"page":{"path":"decisions/paper.md","title":"Paper for the notebook","content":"Use cream stock.","revision":"one"}}""",
    )

    @Test
    fun aSectionKeepsWhereItWasLeft() = openApp(onePage) {
        press("Library")
        press("Paper for the notebook")
        see("Use cream stock.")
        press("Team, 1 with something new")
        see("Supplier prices")
        press("Library")
        see("Use cream stock.")
        // Pressed again it goes back to its first screen.
        press("Library")
        gone("Use cream stock.")
        see("Paper for the notebook")
    }

    @Test
    fun theTeamIsAListOfChats() = openApp {
        press("Team, 1 with something new")
        see("Supplier prices")
        press("Supplier prices")
        // A conversation has all of the phone.
        gone("Library")
    }

    @Test
    fun aSwipeBackMovesTheWholeChatOverTheList() = openApp {
        val swipe = DirectNavigationEventInput()
        main { backs!!.addInput(swipe) }
        press("Team, 1 with something new")
        see("Supplier prices")
        press("Supplier prices")
        gone("Library")
        picture("swipe-0")
        val chat = left("Back")
        fun to(progress: Float) = NavigationEvent(NavigationEvent.EDGE_LEFT, progress)
        main { swipe.backStarted(to(0f)); swipe.backProgressed(to(0.5f)) }
        // The list is under it with its bars, and the first screen of a section has no way back.
        see("Library")
        picture("swipe-half")
        assertEquals(195f, left("Back") - chat, 2f)
        assertEquals(1, count("Back"))
        // Changed their mind.
        main { swipe.backCancelled() }
        gone("Library")
        assertEquals(chat, left("Back"), 1f)

        main { swipe.backStarted(to(0f)); swipe.backProgressed(to(0.5f)) }
        see("Library")
        main { swipe.backCompleted() }
        gone("Back")
        see("Supplier prices")
        picture("swipe-done")
        check("after a swipe back")
    }

    @Test
    fun aSwipeBackFromAPageMovesItsBarsToo() = openApp(onePage) {
        val swipe = DirectNavigationEventInput()
        main { backs!!.addInput(swipe) }
        press("Library")
        press("Paper for the notebook")
        see("Use cream stock.")
        val page = left("Use cream stock.")
        main { swipe.backStarted(NavigationEvent(NavigationEvent.EDGE_RIGHT, 0f)); swipe.backProgressed(NavigationEvent(NavigationEvent.EDGE_RIGHT, 0.5f)) }
        see("Paper for the notebook")
        picture("swipe-page")
        // From the right edge it goes to the left. The list has no way back of its own.
        assertEquals(-195f, left("Use cream stock.") - page, 2f)
        main { swipe.backCompleted() }
        gone("Use cream stock.")
        see("Paper for the notebook")
        check("after a swipe back from a page")
    }

    @Test
    fun withLessMotionASwipeBackMovesNothing() = openApp(still = true) {
        val swipe = DirectNavigationEventInput()
        main { backs!!.addInput(swipe) }
        press("Team, 1 with something new")
        press("Supplier prices")
        gone("Library")
        val chat = left("Back")
        main { swipe.backStarted(NavigationEvent(progress = 0f)); swipe.backProgressed(NavigationEvent(progress = 0.5f)) }
        see("Library")
        picture("swipe-still")
        assertEquals(chat, left("Back"))
        main { swipe.backCompleted() }
        gone("Back")
        see("Supplier prices")
    }

    @Test
    fun theFourPlaces() = everyLook("places") {
        see("need you")
        for (place in listOf("Tasks", "Library")) press(place)
        see("Everything")
    }

    @Test
    fun anotherCompanyShowsNothingOfTheFirst() = openApp(ANSWERS + ("companies.list" to """{"companies":[{"id":"c1","name":"Acme Robotics"},{"id":"c2","name":"Beta"}]}""")) {
        press("Tasks")
        see("Order the parts")
        computer.answers["tasks.list"] = """{"tasks":[${taskJson("x1", 1, "Bake the bread", "todo", null)}]}"""
        press("Switch company or computer, now Acme Robotics on Studio Mac")
        picture("companies")
        press("Beta")
        see("Bake the bread")
        assertFalse(has("Order the parts"))
        assertEquals("c2", computer.params("tasks.list").last().word("company_id"))
        assertTrue(computer.params("events.subscribe").any { it.word("company_id") == "c2" })
    }

    @Test
    fun theCompanyIsRenamed() = openApp {
        press("Switch company or computer, now Acme Robotics on Studio Mac")
        press("Rename company")
        type("Company name", "Acme")
        picture("rename-sheet")
        press("Save name")
        assertEquals("Acme", sent("companies.update").word("name"))
    }

    @Test
    fun theFirstStepsAreInMore() = openApp {
        see("need you")
        press("More")
        press("1 setup step left")
        see("Write a memory page")
        picture("setup-sheet")
        check("setup")
    }

    @Test
    fun aRunThatStartsIsSeenByItself() = openApp(QUIET) {
        see("All quiet.")
        computer.answers["runs.list"] = WORKING.getValue("runs.list")
        computer.event("run.started")
        see("Two agents are at work.")
    }
}
