package app.zerohead.mobile.screens

import app.zerohead.mobile.shell.Section
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShellTest {
    @Test
    fun theMoreMenu() = everyLook("more") {
        see("needs you")
        press("More")
        see("Graph")
        see("1 setup step left")
    }

    @Test
    fun everySectionOpensAndSaysWhatItIs() = openApp {
        see("needs you")
        for (section in Section.entries.filter { it.inMore }) {
            press("More")
            press(section.label)
            see(section.label)
            check(section.label)
        }
    }

    @Test
    fun aSectionKeepsWhereItWasLeft() = openApp {
        press("Tasks")
        press("Compare the prices of three suppliers")
        scrollTo("And with shipping?")
        press("Team")
        see("This page is not in the phone app yet.")
        press("Tasks")
        scrollTo("And with shipping?")
        // Pressed again it goes back to its first screen.
        press("Tasks")
        gone("And with shipping?")
        see("Name the product")
    }

    @Test
    fun chatsIsTheOtherView() = openApp {
        press("Tasks")
        see("Name the product")
        press("Chats, 1 with something new")
        see("Supplier prices")
        assertFalse(has("New task"))
        press("Workspace")
        see("Name the product")
    }

    @Test
    fun itOpensWithTheChosenView() = openApp(chosen = mapOf("zerohead.view" to "chats")) { see("Supplier prices") }

    @Test
    fun anotherCompanyShowsNothingOfTheFirst() = openApp(ANSWERS + ("companies.list" to """{"companies":[{"id":"c1","name":"Acme Robotics"},{"id":"c2","name":"Beta"}]}""")) {
        press("Tasks")
        see("Name the product")
        computer.answers["tasks.list"] = """{"tasks":[${taskJson("x1", 1, "Bake the bread", "todo", null)}]}"""
        press("Switch company, now Acme Robotics")
        picture("companies")
        press("Beta")
        see("Bake the bread")
        assertFalse(has("Name the product"))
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
        see("needs you")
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
