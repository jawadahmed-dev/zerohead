package app.zerohead.mobile.desktop

import app.zerohead.mobile.screens.NOW
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.word
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Inbox and Approvals in a window: the path of Today, and beside it what is opened. */
class AnswersDeskTest {
    private fun TestPhone.place(name: String) {
        see("Spent this month")
        press("More")
        press(name)
    }

    private fun everyLook(test: TestPhone.(name: String) -> Unit) {
        for (look in TestLook.entries) for (design in listOf("ashfall", "photocopy")) openDesk(OFFICE, look, 1440, 900, chosen = mapOf("zerohead.design" to design)) { test("$design-${look.file}") }
    }

    @Test
    fun theInboxIsAPath() = everyLook { name ->
        place("Inbox")
        see("Which colour should the housing be?")
        picture("desk-inbox-$name")
        check("the Inbox, $name")
        press("Send the order to the supplier")
        see("Please send 30 housings to our workshop.")
        assertTrue(presses("Ship now or wait for the new label?"), "the path is still there")
        assertEquals(1, count("Approve"))
        picture("desk-inbox-open-$name")
        check("the Inbox with a request, $name")
    }

    @Test
    fun approvalsAreAPath() = everyLook { name ->
        place("Approvals")
        see("Delete the old test data")
        // A yes is only given where all of it is.
        assertFalse(presses("Approve"))
        picture("desk-approvals-$name")
        check("Approvals, $name")
        press("Send the order to the supplier")
        see("Please send 30 housings to our workshop.")
        assertTrue(presses("Delete the old test data") || has("Delete the old test data"))
        picture("desk-approvals-open-$name")
        check("Approvals with a request, $name")
    }

    @Test
    fun bothFitANarrowWindow() {
        for (width in listOf(700, 1000, 2000)) openDesk(OFFICE, width = width, height = 800) {
            place("Inbox")
            see("Which colour should the housing be?")
            check("the Inbox at $width")
            picture("desk-inbox-$width")
            press("Inbox")
            press("Approvals")
            see("Delete the old test data")
            check("Approvals at $width")
            picture("desk-approvals-$width")
        }
    }

    @Test
    fun whatIsReadStaysUntilAnotherOneIsOpened() = openDesk(OFFICE, width = 1440, height = 900) {
        place("Inbox")
        press("The price comparison is ready")
        see("Alpine")
        assertEquals("i4", sent("inbox.mark_read").word("item_id"))
        press("Close")
        gone("Hide the list")
        press("Earlier · 1")
        see("Name the product")
    }

    private val waiting = KNOWLEDGE + mapOf(
        "memory.proposals" to """{"proposals":[
            {"id":"m1","path":"knowledge/suppliers.md","content":"# Paper suppliers\n\nThree of them.","author":{"id":"agent:a2","name":"Bo"},"created_at":${NOW - 60_000}},
            {"id":"m2","path":"decisions/prices.md","content":"# Prices for the notebook\n\n25 euros.","author":{"id":"agent:a1","name":"Ada"},"created_at":$NOW}]}""",
        "memory.read path=knowledge/suppliers.md" to "!!not_found",
        "memory.review_proposal" to "{}",
    )

    @Test
    fun whatWaitsInTheLibraryIsAnsweredBesideIt() = openDesk(waiting, width = 1440, height = 900) {
        see("need you")
        press("Library")
        see("Bo wrote it. It waits for your review.")
        press("Read it")
        see("Three of them.")
        picture("library-review-desk")
        check("what waits for review")
        assertEquals(1, count("Approve"))
        computer.answers["memory.proposals"] = """{"proposals":[{"id":"m2","path":"decisions/prices.md","content":"# Prices for the notebook\n\n25 euros.","author":{"id":"agent:a1","name":"Ada"},"created_at":$NOW}]}"""
        press("Approve")
        waitFor("the answer") { computer.params("memory.review_proposal").size == 1 || computer.params("memory.proposals").size > 1 }
        gone("Three of them.")
        // The next one is not open yet, so a second press answers nothing.
        assertFalse(presses("Approve"))
    }
}
