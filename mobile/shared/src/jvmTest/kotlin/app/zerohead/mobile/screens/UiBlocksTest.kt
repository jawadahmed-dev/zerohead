package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UiBlocksTest {
    @Test
    fun aPageWithoutAPictureHasItsDescriptionAndReadsNothingUntilOpen() {
        val page = """{"id":"page-1","company_id":"c1","task_id":"t2","run_id":"r1","kind":"page","status":"active","payload":{"kind":"page","title":"Schedule","about":"Three days from start to finish","pictures":[]}}"""
        // Leave the run with the page in the current round, before any follow-up message.
        val computerAnswers = ANSWERS + mapOf(
            "ui_blocks.list" to "[$page]",
            "tasks.comments" to """{"comments":[]}""",
            "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90"),
        )
        openApp(computerAnswers) {
            press("Tasks")
            press("Compare the prices of three suppliers")
            see("Three days from start to finish")
            assertTrue(enabled("Open"))
            picture("page-no-picture")
            assertEquals(0, computer.params("ui_blocks.read_page").size)
        }
    }

    private val decision = """{"id":"block-1","company_id":"c1","task_id":"t2","inbox_item_id":"i2","kind":"decision_card","status":"active","payload":{"kind":"decision_card","title":"Choose a finish","fields":[{"input":"single_choice","key":"finish","label":"Finish","options":[{"value":" matte ","label":"Matte"}],"required":true},{"input":"toggle","key":"proof","label":"Send a proof","default_value":true}],"submit_label":"Use this"}}"""
    private val answers = ANSWERS + mapOf(
        "ui_blocks.list" to "[$decision]",
        "ui_blocks.resolve" to """{"block":${decision.replace("\"status\":\"active\"", "\"status\":\"resolved\"")}}""",
    )

    @Test
    fun aDecisionCardUsesItsOwnMethodAndKeepsTheExactOptionValue() = openApp(answers) {
        press("More")
        press("Inbox")
        scrollTo("Choose a finish")
        assertFalse(has("Your answer"))
        scrollTo("Matte")
        press("Matte")
        picture("inbox-ui-block")
        press("Use this")
        val result = sent("ui_blocks.resolve")
        assertEquals("block-1", result.word("block_id"))
        assertEquals("submit", result.word("action"))
        assertEquals("""{"finish":" matte ","proof":true}""", result["answers"].toString())
        assertFalse(computer.params("inbox.answer").isNotEmpty())
    }
}
