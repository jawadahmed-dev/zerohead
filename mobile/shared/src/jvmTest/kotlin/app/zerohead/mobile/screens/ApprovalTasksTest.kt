package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ApprovalTasksTest {
    private val tracker = """{"id":"p1","kind":"tracker_write","title":"Comment on ENG-4","details":"{\"integration_id\":\"tracker\",\"integration_name\":\"Engineering\",\"kind\":\"linear\",\"task_id\":\"t1\",\"task_number\":1,\"external_id\":\"issue\",\"external_key\":\"ENG-4\",\"external_url\":\"https://linear.example/issue/ENG-4\",\"actor\":\"user\",\"action\":{\"type\":\"post_comment\",\"body\":\"Updated instructions are ready for review.\",\"comment_id\":\"note\"}}","agent_id":"","status":"pending","created_at":$NOW}"""
    private val answers = ANSWERS + mapOf(
        "approvals.get" to """{"approval":$tracker}""",
        "approvals.decide" to """{"approval":${tracker.replace("\"status\":\"pending\"", "\"status\":\"approved\"")}}""",
    )

    @Test
    fun trackerApprovalQuotesTheWholeCommentAndDoesNotWakeAnAgent() = openApp(answers) {
        press("More")
        press("Inbox")
        scrollTo("Send the order to the supplier")
        press("Send the order to the supplier")
        scrollTo("Updated instructions are ready for review.")
        scrollTo("Approve")
        press("Approve")
        assertFalse(computer.params("approvals.decide").isNotEmpty())
        see("Confirm approval")
        press("Confirm approval")
        assertEquals("p1", sent("approvals.decide").word("approval_id"))
        see("Check the task for delivery status.")
    }

    @Test
    fun approvalsList() = everyLook("approvals-list") {
        press("More")
        press("Approvals")
        see("Waiting for you")
    }
}
