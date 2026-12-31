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
    fun aQuestionOfAToolIsReadInFullAndSaysWhatAYesDoes() {
        val asks = """{"id":"p1","kind":"external_action","title":"Run a command","details":"Gemini CLI asks before it does this.","agent_id":"a2","run_id":"r0","task_id":"t1","status":"pending","created_at":$NOW,
            "external":{"connector_id":"__tool__","connector_name":"Gemini CLI","tool":"execute","arguments_summary":"Command: npm test"}}"""
        openApp(ANSWERS + mapOf(
            "approvals.get" to """{"approval":$asks}""",
            "approvals.payload" to """{"parts":[{"label":"Command","text":"npm test"},{"label":"Folder","text":"/home/studio/shop"}],"more":false,"hidden":false}""",
            "approvals.decide" to """{"approval":${asks.replace("\"status\":\"pending\"", "\"status\":\"approved\"")}}""",
        )) {
            press("More")
            press("Inbox")
            scrollTo("Send the order to the supplier")
            press("Send the order to the supplier")
            scrollTo("npm test")
            scrollTo("/home/studio/shop")
            picture("approval-tool-question")
            scrollTo("Approve")
            press("Approve")
            see("goes on with your answer")
            press("Confirm approval")
            see("Approved, for this one time.")
        }
    }

    @Test
    fun aRequestThatWasCutSaysSoAndOffersNoYes() {
        val asks = """{"id":"p1","kind":"external_action","title":"Use a tool: send","details":"","agent_id":"a2","run_id":"r0","task_id":"t1","status":"pending","created_at":$NOW,
            "external":{"connector_id":"__tool__","connector_name":"Gemini CLI","tool":"action","arguments_summary":"send"}}"""
        openApp(ANSWERS + mapOf(
            "approvals.get" to """{"approval":$asks}""",
            "approvals.payload" to """{"parts":[{"label":"In its own words","text":"send"}],"more":false,"hidden":false,"missing":"Gemini CLI did not say all of it, so you can only say no.","only_no":true}""",
        )) {
            press("More")
            press("Inbox")
            scrollTo("Send the order to the supplier")
            press("Send the order to the supplier")
            scrollTo("Gemini CLI did not say all of it, so you can only say no.")
            scrollTo("Reject")
            assertFalse(presses("Approve"))
        }
    }

    @Test
    fun approvalsList() = everyLook("approvals-list") {
        press("More")
        press("Approvals")
        see("Waiting for you")
    }
}
