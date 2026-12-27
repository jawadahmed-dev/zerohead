package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Inbox and one approval. */
class InboxTest {
    private fun TestPhone.inbox() {
        see("needs you")
        press("Inbox, 2 unread")
        see("From a newer computer")
    }

    @Test
    fun theInbox() = everyLook("inbox") { inbox() }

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
        press("Ship now or wait for the new label?")
        press("Wait")
        see("Answer “Wait”?")
        assertTrue(computer.params("inbox.answer").isEmpty())
        press("Answer")
        assertEquals("Wait", sent("inbox.answer").word("choice"))
        see("From a newer computer")
    }

    @Test
    fun everyWordIsThereBeforeApprove() = openApp {
        inbox()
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
        press("Send the order to the supplier")
        see("so you can’t approve it yet.")
        press("Approve")
        assertFalse(enabled("Confirm approval"))
        press("Back")
        press("Reject")
        assertTrue(enabled("Confirm rejection"))
    }

    @Test
    fun whatThisAppCannotShowHasNoApprove() = openApp(
        ANSWERS + ("approvals.get" to """{"approval":{"id":"p1","kind":"tracker_write","title":"Close ENG-4","details":"{}","agent_id":"a2","status":"pending","created_at":$NOW}}"""),
    ) {
        inbox()
        press("Send the order to the supplier")
        see("Answer this one in zerohead on your computer")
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
        press("Send the order to the supplier")
        see("Test the housing.")
        press("Allow once")
        assertEquals("once", sent("handoffs.decide").word("decision"))
    }
}
