package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeTest {
    @Test
    fun todayInPhotocopy() {
        for (look in TestLook.entries) openApp(look = look, chosen = mapOf("zerohead.design" to "photocopy")) {
            picture("today-photocopy-${look.file}")
            check("Today in Photocopy, ${look.file}")
        }
    }

    @Test
    fun whatNeedsTheOwner() = everyLook("home-needs") {
        see("Three things need you.")
        see("Ada keeps working in the meantime.")
        see("Bo asks: Send the order to the supplier.")
    }

    @Test
    fun aQuestionIsAnsweredHere() = openApp {
        scrollTo("Which colour should the housing be?")
        press("Answer")
        type("Your answer", "Blue")
        press("Send")
        val sent = sent("inbox.answer")
        assertEquals("i2", sent.word("item_id"))
        assertEquals("Blue", sent.word("body"))
    }

    @Test
    fun atWork() = everyLook("home-working", WORKING, height = 1000) {
        see("Two agents are at work.")
        see("Ada is working on Compare the prices of three suppliers")
        see("Searching")
    }

    @Test
    fun whatFinishedAndWhatIsSaidNowHaveNoMarkdown() = openApp(WORKING + mapOf(
        "runs.list" to WORKING.getValue("runs.list").replace("The letters are 18 px now,", "**The letters** are `18 px` now,"),
        "runs.log" to """{"entries":[{"seq":1,"at":$NOW,"event":{"type":"text","text":"**Two** suppliers left:\n\n- Nordic\n- Alpine"}}]}""",
    ), height = 1000) {
        see("The letters are 18 px now, with more room")
        see("Two suppliers left: Nordic Alpine")
        assertFalse(has("**"))
    }

    @Test
    fun quiet() = everyLook("home-quiet", QUIET) {
        see("All quiet.")
        see("Nothing has finished today.")
    }

    @Test
    fun approveShowsAllOfItAndIsSentOnce() = openApp {
        press("Approve")
        see("30 housings from Nordic Parts")
        see("Bo will be woken once and told your decision.")
        picture("approve-sheet")
        assertTrue(computer.params("approvals.decide").isEmpty())
        press("Confirm approval")
        assertEquals("approved", sent("approvals.decide").word("decision"))
        see("Approved. Bo will run again once.")
    }

    @Test
    fun backInTheSheetLeadsToRejectToo() = openApp {
        press("Approve")
        press("Back")
        press("Reject")
        type("Reason (optional)", "Too expensive")
        press("Confirm rejection")
        val sent = sent("approvals.decide")
        assertEquals("rejected", sent.word("decision"))
        assertEquals("Too expensive", sent.word("reason"))
    }

    @Test
    fun aTrackerWriteIsOnlyLookedAt() = openApp(
        ANSWERS + ("approvals.list" to """{"approvals":[{"id":"p1","kind":"tracker_write","title":"Close ENG-4","agent_id":"a2","status":"pending","created_at":$NOW}]}"""),
    ) {
        see("Bo asks: Close ENG-4.")
        assertTrue(enabled("Look first"))
        assertFalse(has("Approve"))
    }

    @Test
    fun aTaskIsGivenAwayFromTheTasksDock() = openApp {
        see("need you")
        assertFalse(has("Send task"))
        press("Tasks")
        press("Assign task to, Unassigned")
        press("Ada")
        type("New task", "Print the labels")
        press("Send task")
        val sent = sent("tasks.create")
        assertEquals("Print the labels", sent.word("title"))
        assertEquals("a1", sent.word("assignee_agent_id"))
        see("Task #9 given to Ada.")
    }

    @Test
    fun everythingStoppedBySpend() = openApp(
        ANSWERS + mapOf(
            "budgets.list" to """{"budgets":[],"fault":{"raised_at":$NOW,"detail":"disk full"}}""", "budgets.acknowledge_fault" to "{}",
        ),
    ) {
        see("Everything is stopped.")
        picture("home-stopped")
        press("Acknowledge")
        see("disk full")
        picture("acknowledge-sheet")
        press("Confirm acknowledge")
        sent("budgets.acknowledge_fault")
    }

    @Test
    fun aBudgetIsRaised() = openApp(
        ANSWERS + mapOf(
            "agents.list" to """{"agents":[${agentJson("a1", "Ada", "Writes", ""","holds":[{"type":"budget_reached","budget_id":"b1","scope":"company"}]""")}]}""",
            "budgets.set" to """{"budget":{"id":"b1","scope":"company","limit_e7":3000000000}}""",
        ),
    ) {
        see("Raise the monthly budget to start again.")
        press("Raise budget")
        picture("budget-sheet")
        type("Monthly limit (dollars)", "nothing")
        press("Save budget")
        see("Use only digits")
        assertTrue(computer.params("budgets.set").isEmpty())
        type("Monthly limit (dollars)", "300")
        press("Save budget")
        val sent = sent("budgets.set")
        assertEquals("3000000000", sent.word("limit_e7"))
        assertEquals("company", sent.word("scope"))
        assertEquals("80", sent.word("warn_percent"))
    }

    @Test
    fun anAnswerThatIsMissingIsSaid() = openApp(ANSWERS - "approvals.list") {
        see("Part of this could not be loaded")
        computer.answers["approvals.list"] = ANSWERS.getValue("approvals.list")
        press("Try again")
        see("Bo asks: Send the order to the supplier.")
        gone("Part of this could not be loaded")
    }
}
