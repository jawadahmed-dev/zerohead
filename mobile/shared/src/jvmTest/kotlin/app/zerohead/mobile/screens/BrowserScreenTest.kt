package app.zerohead.mobile.screens

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class BrowserScreenTest {
    private fun session(state: String, active: Boolean = true, watchers: Int = 1) = """{"company_id":"c1","active":$active,"watcher_count":$watchers,"takeover_state":"$state",
        "url":"https://nordic.example/login","title":"Sign in","takeover_agent_id":"a2","takeover_task_id":"t1","takeover_inbox_item_id":"i9","takeover_reason":"The shop asks for a code from your phone",
        "tabs":[{"tab_id":"x","url":"https://nordic.example/login","title":"Nordic Parts, sign in","active":true},{"tab_id":"y","url":"https://alpine.example/","title":"Alpine Metal","active":false}]}"""

    private fun answers(state: String) = ANSWERS + mapOf(
        "browser.sessions" to """{"sessions":[${session(state)}]}""",
        "browser.watch" to """{"session":${session(state)},"profile":"remote","target_fps":2,"quality":55}""",
        "browser.unwatch" to """{"session":${session(state)}}""",
        "browser.takeover" to """{"session":${session("active")}}""",
        "browser.handback" to """{"session":${session("none")}}""",
        "browser.input" to """{"ok":true}""",
        "browser.stop" to """{"stopped_company_ids":["c1"]}""",
        "inbox.list" to """{"unread_count":1,"needs_count":1,"items":[{"id":"i9","kind":"action_needed","title":"Browser takeover needed","body":"Sign in","agent_id":"a2","task_id":"t1","created_at":$NOW}]}""",
    )

    private val page: String by lazy {
        val image = BufferedImage(960, 540, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            color = Color.WHITE; fillRect(0, 0, 960, 540)
            color = Color(0x20, 0x40, 0x80); fillRect(0, 0, 960, 70)
            color = Color.DARK_GRAY; font = Font("SansSerif", Font.PLAIN, 34); drawString("Sign in to Nordic Parts", 300, 180)
            drawRect(300, 220, 360, 56); drawRect(300, 300, 360, 56)
        }
        ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray().let(Base64.getEncoder()::encodeToString)
    }

    private fun TestPhone.frame() = computer.event("browser.frame",
        """{"company_id":"c1","tab_id":"x","mime_type":"image/jpeg","data_base64":"$page","width":1280,"height":720,"seq":1,"timestamp_ms":1}""")

    private fun TestPhone.open() {
        press("More")
        press("Inbox")
        press("Open browser takeover")
        waitFor("the picture is asked for") { computer.params("browser.watch").isNotEmpty() }
        frame()
        gone("next browser frame")
    }

    private fun TestPhone.inputs(): List<JsonObject> = computer.params("browser.input").map { it.getValue("event").jsonObject }

    private fun TestPhone.stage() = ui.onNodeWithContentDescription("Interactive managed browser viewport. Press or type to control.")

    @Test
    fun watching() = everyLook("browser-asked", answers("requested")) {
        open()
        see("Bo’s browser")
        see("On Studio Mac")
        see("Bo asks you to take over")
        see("The shop asks for a code from your phone")
        see("Take over")
    }

    @Test
    fun inControl() = everyLook("browser-mine", answers("active")) {
        open()
        see("You have control")
        see("Type into the page")
    }

    /** Ada has the browser for her task, and nobody asks for anything. */
    private val using = answers("none") + mapOf(
        "browser.sessions" to """{"sessions":[${session("none").replace(Regex("\"takeover_(agent|task|inbox_item)_id\":\"[^\"]*\",|\"takeover_reason\":\"[^\"]*\","), "")}]}""",
        "bot_chats.list" to ANSWERS.getValue("bot_chats.list").replace("\"step\":\"searching\"", "\"step\":\"browsing\",\"task\":{\"id\":\"t2\",\"title\":\"Compare the prices of three suppliers\",\"kind\":\"work\"}"),
        "runs.log" to """{"entries":[
            {"seq":1,"at":${NOW - 200_000},"event":{"type":"tool_call","name":"Read","summary":"prices.md"}},{"seq":2,"at":${NOW - 199_000},"event":{"type":"tool_result","name":"Read","ok":true}},
            {"seq":3,"at":${NOW - 150_000},"event":{"type":"tool_call","name":"WebSearch","summary":"housing suppliers"}},{"seq":4,"at":${NOW - 149_000},"event":{"type":"tool_result","name":"WebSearch","ok":true}},
            {"seq":5,"at":${NOW - 60_000},"event":{"type":"tool_call","name":"WebFetch","summary":"https://nordic.example/login"}}]}""",
        "runs.cancel" to "{}", "bot_chats.looking" to "{}", "bot_chats.live" to """{"seq":0,"text":"","more":false}""",
    )

    private fun TestPhone.fromTheChat() {
        press("Team, 1 with something new")
        pressFirst("Ada")
        see("Ada is using the browser")
        press("Watch Ada in the browser")
        waitFor("the picture is asked for") { computer.params("browser.watch").isNotEmpty() }
        frame()
        gone("next browser frame")
    }

    @Test
    fun whoUsesItAndForWhat() = everyLook("browser-using", using) {
        fromTheChat()
        see("Ada’s browser")
        see("Compare the prices of three suppliers")
        see("Working for 4 min")
        see("Reading the web page nordic.example.")
        see("Searched the web for housing suppliers.")
    }

    @Test
    fun inPhotocopy() {
        for (look in TestLook.entries) openApp(using, look, chosen = mapOf("zerohead.design" to "photocopy")) {
            press("Team, 1 with something new")
            pressFirst("Ada")
            see("Ada is using the browser")
            picture("chat-browsing-photocopy-${look.file}")
            press("Watch Ada in the browser")
            waitFor("the picture is asked for") { computer.params("browser.watch").isNotEmpty() }
            frame()
            gone("next browser frame")
            picture("browser-using-photocopy-${look.file}")
        }
    }

    @Test
    fun theChatHasTheWayToIt() = everyLook("chat-browsing", using) {
        press("Team, 1 with something new")
        pressFirst("Ada")
        see("Ada is using the browser")
    }

    @Test
    fun itsBotIsStoppedAfterAQuestionAndWrittenTo() = openApp(using) {
        fromTheChat()
        press("Stop Ada")
        see("Stop Ada’s run?")
        assertTrue(computer.params("runs.cancel").isEmpty())
        press("Stop the run")
        assertEquals("r1", sent("runs.cancel").word("run_id"))
        assertTrue(computer.params("browser.stop").isEmpty())
        gone("Stop Ada’s run?")
        press("Write to Ada")
        see("Message Ada")
        sent("browser.unwatch")
        // The chat is there once, and not under itself.
        press("Back")
        see("Add a teammate")
    }

    @Test
    fun onItsSideThePageHasTheRoom() = openApp(answers("active"), width = 860, height = 400) {
        press("More")
        press("Inbox")
        scrollTo("Open browser takeover")
        press("Open browser takeover")
        waitFor("the picture is asked for") { computer.params("browser.watch").isNotEmpty() }
        frame()
        gone("next browser frame")
        see("Reload")
        assertFalse(has("Two fingers zoom"))
        picture("browser-side")
        check("browser on its side")
    }

    @Test
    fun aTaskSaysThatItsBrowserWaits() = everyLook("browser-task", answers("requested") + ("tasks.get" to """{"task":${taskJson("t1", 1, "Order the parts", "blocked", "a2")}}""")) {
        press("Tasks")
        press("Order the parts")
        see("Takeover requested")
        see("Look first")
    }

    @Test
    fun aFingerIsTheMouseOnceItIsHis() = openApp(answers("requested")) {
        open()
        ui.onNodeWithContentDescription("Live managed browser viewport").performTouchInput { click(center) }
        assertTrue(inputs().isEmpty(), "watching sends nothing")
        press("Take over")
        see("You have control")
        stage().performTouchInput { click(center) }
        waitFor("the click") { inputs().size == 1 }
        assertEquals(listOf("click", "640", "360"), inputs().single().let { listOf(it.word("type"), it.word("x"), it.word("y")) })
        stage().performTouchInput { swipeUp(centerY, centerY - 60f) }
        waitFor("the scroll") { inputs().any { it.word("type") == "wheel" } }
        assertTrue(inputs().filter { it.word("type") == "wheel" }.all { it.word("delta_y")!!.toInt() > 0 })
        assertTrue(inputs().drop(1).none { it.word("type") == "click" })
        type("Type into the page", "4711")
        press("Type")
        press("Enter")
        waitFor("the words") { inputs().any { it.word("type") == "press" } }
        assertEquals("4711", inputs().single { it.word("type") == "char" }.word("text"))
        assertEquals("Enter", inputs().last().word("key"))
    }

    @Test
    fun handingBackTakesANoteAndTheBrowserCanBeStopped() = openApp(answers("active")) {
        open()
        press("Hand back")
        see("Hand back control?")
        picture("browser-handback")
        assertTrue(computer.params("browser.handback").isEmpty())
        type("Note for the agent (optional)", " Signed in ")
        press("Hand back control")
        assertEquals("Signed in", sent("browser.handback").word("note"))
        see("The browser is open")
        press("More for the browser")
        press("Stop browser")
        see("Open tabs will close.")
        assertTrue(computer.params("browser.stop").isEmpty())
        press("Stop browser")
        assertEquals("c1", sent("browser.stop").word("company_id"))
    }

    @Test
    fun leavingEndsThePictureAndNotTheTakeover() = openApp(answers("active")) {
        open()
        press("Back")
        sent("browser.unwatch")
        assertTrue(computer.params("browser.handback").isEmpty())
        see("Open browser takeover")
    }

    @Test
    fun aClosedBrowserIsOnNoTask() = openApp(answers("none") + ("browser.sessions" to """{"sessions":[${session("none", active = false, watchers = 0)}]}""")) {
        press("Tasks")
        press("Compare the prices of three suppliers")
        see("Nordic is cheapest")
        assertFalse(has("Managed browser active"))
    }
}
