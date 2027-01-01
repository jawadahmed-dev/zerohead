package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Inbox and one approval. */
class InboxTest {
    @kotlin.test.Test fun missingProjectFolderNamesTheProject() {
        kotlin.test.assertEquals("Choose the folder of House in Projects.", app.zerohead.mobile.lib.holdOf(app.zerohead.mobile.model.BotWait("project_folder", "House"), "Ada", 0).words)
    }

    private fun TestPhone.inbox() {
        see("need you")
        press("More")
        press("Inbox")
        scrollTo("From a newer computer")
    }

    @Test
    fun theInbox() = everyLook("inbox") {
        press("More")
        press("Inbox")
        see("Search and filter")
        assertFalse(has("Search inbox items"))
    }

    @Test
    fun oneRequestInEveryLook() = everyLook("approval") {
        press("More")
        press("Inbox")
        press("Send the order to the supplier")
        see("Please send 30 housings to our workshop.")
        scrollTo("Reject")
    }

    @Test
    fun aQuestionInEveryLook() = everyLook("inbox-question") {
        press("More")
        press("Inbox")
        scrollTo("Which colour should the housing be?")
        press("Which colour should the housing be?")
        see("Your answer")
    }

    /** What is only to read has one thing in sight, and the rest in its menu. */
    @Test
    fun whatIsToReadKeepsItsButtonsInAMenu() = openApp {
        inbox()
        press("More for From a newer computer")
        picture("inbox-menu")
        press("Mark read")
        assertEquals("i4", sent("inbox.mark_read").word("item_id"))
    }

    @Test
    fun searchAndMarkAll() = openApp(ANSWERS + ("inbox.mark_all_read" to "{}")) {
        press("More")
        press("Inbox")
        press("Search and filter")
        type("Search inbox items", "supplier")
        see("Showing 1 of 5 items.")
        assertFalse(has("From a newer computer"))
        see("Search and filter (on)")
        press("Reset filters")
        press("Mark all read")
        assertEquals("c1", sent("inbox.mark_all_read").word("company_id"))
    }

    @Test
    fun anItemTheAppDoesNotKnowIsOnlyToRead() = openApp {
        inbox()
        press("From a newer computer")
        assertEquals("i4", sent("inbox.mark_read").word("item_id"))
    }

    @Test
    fun aNewApprovalReachesTheInboxByItself() = openApp {
        inbox()
        val before = computer.params("inbox.list").size
        // The computer sends no `inbox.updated` for it.
        computer.event("approval.requested")
        waitFor("the Inbox to be read again") { computer.params("inbox.list").size > before }
    }

    @Test
    fun aDecisionIsConfirmedAndSentOnce() = openApp {
        inbox()
        scrollTo("Ship now or wait for the new label?")
        press("Ship now or wait for the new label?")
        press("Wait")
        see("Answer “Wait”?")
        assertTrue(computer.params("inbox.answer").isEmpty())
        press("Answer")
        assertEquals("Wait", sent("inbox.answer").word("choice"))
        scrollTo("From a newer computer")
    }

    @Test
    fun everyWordIsThereBeforeApprove() = openApp {
        inbox()
        scrollTo("Send the order to the supplier")
        press("Send the order to the supplier")
        see("Please send 30 housings to our workshop.")
        picture("approval")
        check("approval")
        press("Approve")
        press("Confirm approval")
        assertEquals("approved", sent("approvals.decide").word("decision"))
    }

    @Test
    fun withoutTheExactWordsThereIsNoApproval() = openApp(ANSWERS - "approvals.payload") {
        inbox()
        scrollTo("Send the order to the supplier")
        press("Send the order to the supplier")
        see("so you can’t approve it yet.")
        assertFalse(has("Approve"))
        press("Reject")
        assertTrue(enabled("Confirm rejection"))
    }

    @Test
    fun whatThisAppCannotShowHasNoApprove() = openApp(
        ANSWERS + ("approvals.get" to """{"approval":{"id":"p1","kind":"tracker_write","title":"Close ENG-4","details":"{}","agent_id":"a2","status":"pending","created_at":$NOW}}"""),
    ) {
        inbox()
        scrollTo("Send the order to the supplier")
        press("Send the order to the supplier")
        see("Update zerohead to answer this")
        assertFalse(has("Approve"))
    }

    @Test
    fun whetherOneBotMayAskAnother() = openApp(
        ANSWERS + mapOf(
            "approvals.get" to """{"approval":{"id":"p1","kind":"ask_bot","title":"Ask Kit","agent_id":"a2","status":"pending","created_at":$NOW,"ask":{"bot_name":"Kit","brief":"Test the housing.","can_always":true}}}""",
            "handoffs.decide" to "{}",
        ),
    ) {
        inbox()
        scrollTo("Send the order to the supplier")
        press("Send the order to the supplier")
        see("Test the housing.")
        press("Allow once")
        assertEquals("once", sent("handoffs.decide").word("decision"))
    }

    @Test
    fun aFailedRunHasTheNameOfItsTask() = openApp(ANSWERS + ("inbox.list" to
        """{"unread_count":1,"needs_count":0,"items":[{"id":"f1","kind":"failed_run","title":"Run failed","body":"exited","task_id":"t1","agent_id":"a2","created_at":$NOW}]}""")) {
        press("Tasks")
        press("More")
        press("Inbox")
        see("Order the parts")
        press("Search and filter")
        type("Search inbox items", "parts")
        see("Showing 1 of 1 items.")
    }

    @Test
    fun workThatRanOutOfTimeGoesOn() = openApp(ANSWERS + mapOf(
        "inbox.list" to """{"unread_count":1,"needs_count":1,"items":[{"id":"l1","kind":"time_limit","title":"Compare the suppliers","body":"It went on by itself once and reached the time limit of 30 minutes again.","task_id":"t1","run_id":"r9","agent_id":"a2","created_at":$NOW}]}""",
        "runs.continue" to """{"started":true}""",
    )) {
        see("need")
        press("More")
        press("Inbox")
        scrollTo("Compare the suppliers")
        press("Compare the suppliers")
        press("Continue")
        val request = sent("runs.continue")
        assertEquals("r9", request.word("run_id"))
        assertEquals("continue:r9", request.word("request_id"))
    }
}
