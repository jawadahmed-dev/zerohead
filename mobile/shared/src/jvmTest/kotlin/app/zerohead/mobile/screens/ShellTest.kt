package app.zerohead.mobile.screens

import app.zerohead.mobile.shell.Section
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShellTest {
    @Test
    fun theMoreMenu() = everyLook("more") {
        see("need you")
        press("More")
        see("Graph")
        see("1 setup step left")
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

    @Test
    fun aSectionKeepsWhereItWasLeft() = openApp {
        press("Tasks")
        press("Compare the prices of three suppliers")
        scrollTo("And with shipping?")
        press("Team, 1 with something new")
        see("Supplier prices")
        press("Tasks")
        scrollTo("And with shipping?")
        // Pressed again it goes back to its first screen.
        press("Tasks")
        gone("And with shipping?")
        see("Order the parts")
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
        press("Switch company, now Acme Robotics")
        picture("companies")
        press("Beta")
        see("Bake the bread")
        assertFalse(has("Order the parts"))
        assertEquals("c2", computer.params("tasks.list").last().word("company_id"))
        assertTrue(computer.params("events.subscribe").any { it.word("company_id") == "c2" })
    }

    @Test
    fun theCompanyIsRenamed() = openApp {
        press("Switch company, now Acme Robotics")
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
