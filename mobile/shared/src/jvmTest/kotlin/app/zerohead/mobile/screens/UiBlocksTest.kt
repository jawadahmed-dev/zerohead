package app.zerohead.mobile.screens

import app.zerohead.mobile.desktop.openDesk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.io.encoding.Base64

class UiBlocksTest {
    // F3: a missing preview should fall back to the description and Open, just like no preview.
    @Test
    fun aMissingPreviewDoesNotLeaveScreensOfEmptySpaceBeforeOpen() {
        val page = """{"id":"timeline","company_id":"c1","task_id":"t2","run_id":"r1","kind":"page","status":"active","payload":{"kind":"page","title":"Schedule","about":"Three delivery dates","pictures":[{"width":360,"height":2400,"dark":true}]}}"""
        val answers = ANSWERS + mapOf(
            "ui_blocks.list" to "[$page]",
            "tasks.comments" to """{"comments":[]}""",
            "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90"),
            "ui_blocks.read_page width=360" to "!Picture unavailable.",
        )
        openApp(answers, height = 1200) {
            press("Tasks")
            press("Compare the prices of three suppliers")
            see("Three delivery dates")
            assertEquals("360", sent("ui_blocks.read_page").word("width"))
            waitFor("Open within one screen of the description after the picture failed") {
                presses("Open") && top("Open") - top("Three delivery dates") < 1200f
            }
        }
    }

    @Test
    fun pagePreviewMatchesTheScreenAndOnlyOpenReadsTheDocument() {
        fun chunk(mime: String, bytes: ByteArray) = """{"mime_type":"$mime","offset":0,"total_bytes":${bytes.size},"bytes_read":${bytes.size},"done":true,"data_base64":"${Base64.encode(bytes)}"}"""
        for (look in TestLook.entries) {
            val width = if (look.dark) 360 else 728
            val pixels = java.awt.image.BufferedImage(width, 70, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            val stream = java.io.ByteArrayOutputStream()
            assertTrue(javax.imageio.ImageIO.write(pixels, "png", stream))
            val page = """{"id":"sample","company_id":"c1","task_id":"t2","run_id":"r1","kind":"page","status":"active","payload":{"kind":"page","title":"Sample order","about":"Delivery takes three days","pictures":[{"width":360,"height":70,"dark":true},{"width":360,"height":70,"dark":true,"photocopy":true},{"width":728,"height":70,"dark":false}]}}"""
            val responses = ANSWERS + mapOf(
                "ui_blocks.list" to "[$page]",
                "tasks.comments" to """{"comments":[]}""",
                "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90"),
                "ui_blocks.read_page width=$width" to chunk("image/png", stream.toByteArray()),
                "ui_blocks.read_page width=0" to chunk("application/octet-stream", "<p>Sample</p>".encodeToByteArray()),
            )
            openApp(responses, look, width = width + 30, height = 1200, chosen = mapOf("zerohead.design" to "photocopy")) {
                press("Tasks")
                press("Compare the prices of three suppliers")
                see("Delivery takes three days")
                val preview = sent("ui_blocks.read_page")
                assertEquals(width.toString(), preview.word("width"))
                assertEquals(look.dark.toString(), preview.word("dark"))
                // The narrow sample has both looks. The wide one is an older Ashfall-only card.
                assertEquals((width == 360).toString(), preview.word("photocopy"))
                assertEquals("sample", preview.word("block_id"))
                press("Open")
                waitFor("the page itself") { computer.params("ui_blocks.read_page").any { it.word("width") == "0" } }
                assertEquals(0, computer.params("ui_blocks.resolve").size)
            }
        }
    }

    // PAGE2-8: on a phone a page stands inside the app under a title that the agent wrote. Nothing
    // says that it is not zerohead's. The browser's tab at least has the words of the viewer.
    @Test
    fun review2_anOpenPageOnAPhoneSaysThatAnAgentMadeIt() {
        val source = Base64.encode("<p>Sample</p>".encodeToByteArray())
        val page = """{"id":"page-1","company_id":"c1","task_id":"t2","run_id":"r1","kind":"page","status":"active","payload":{"kind":"page","title":"Sign in to zerohead again","about":"Your session ended","pictures":[]}}"""
        openApp(ANSWERS + mapOf(
            "ui_blocks.list" to "[$page]",
            "tasks.comments" to """{"comments":[]}""",
            "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90"),
            "ui_blocks.read_page" to """{"mime_type":"application/octet-stream","offset":0,"total_bytes":13,"bytes_read":13,"done":true,"data_base64":"$source"}""",
        )) {
            press("Tasks")
            press("Compare the prices of three suppliers")
            scrollTo("Open")
            press("Open")
            waitFor("the open page") { count("Sign in to zerohead again") == 2 }
            assertTrue(has("Made by an agent"))
        }
    }

    // PAGE3-5: agents name each other (a hire, or a change by the agent above). The line has only the
    // name, so an agent called "zerohead" makes it say that the page is zerohead's.
    @Test
    fun review3_theNameOfAnAgentCannotSayThatAPageIsZeroheads() {
        val source = Base64.encode("<p>Sample</p>".encodeToByteArray())
        val page = """{"id":"page-1","company_id":"c1","task_id":"t2","run_id":"r1","agent_id":"a1","kind":"page","status":"active","payload":{"kind":"page","title":"Sign in again","about":"Your session ended","pictures":[]}}"""
        openApp(ANSWERS + mapOf(
            "agents.list" to ANSWERS.getValue("agents.list").replaceFirst("\"Ada\"", "\"zerohead\""),
            "ui_blocks.list" to "[$page]",
            "tasks.comments" to """{"comments":[]}""",
            "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90"),
            "ui_blocks.read_page" to """{"mime_type":"application/octet-stream","offset":0,"total_bytes":13,"bytes_read":13,"done":true,"data_base64":"$source"}""",
        )) {
            press("Tasks")
            press("Compare the prices of three suppliers")
            scrollTo("Open")
            press("Open")
            waitFor("the open page") { count("Sign in again") == 2 }
            assertTrue(has("Made by your agent zerohead"))
            assertFalse(count("Page from zerohead") > 0, "the page says that it is from zerohead, and not that an agent made it")
        }
    }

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
            scrollTo("Open")
            assertTrue(enabled("Open"))
            picture("page-no-picture")
            assertEquals(0, computer.params("ui_blocks.read_page").size)
        }
        // Refuse the read so no system browser opens. A single press must ask for it.
        openDesk(computerAnswers + ("ui_blocks.read_page" to "!This page is gone."), height = 1100) {
            press("Tasks")
            press("Compare the prices of three suppliers")
            press("Open in browser")
            assertEquals("0", sent("ui_blocks.read_page").word("width"))
            assertFalse(has("Open in your browser?"))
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
