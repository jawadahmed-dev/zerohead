@file:OptIn(ExperimentalTestApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performMouseInput
import app.zerohead.mobile.lib.PageInput
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.word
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BrowserDeskTest {
    private fun session(state: String) = """{"company_id":"c1","active":true,"watcher_count":1,"takeover_state":"$state","url":"https://nordic.example/login","title":"Sign in",
        "takeover_agent_id":"a2","takeover_task_id":"t1","takeover_inbox_item_id":"i9","takeover_reason":"The shop asks for a code from your phone",
        "tabs":[{"tab_id":"x","url":"https://nordic.example/login","title":"Nordic Parts, sign in","active":true},{"tab_id":"y","url":"https://alpine.example/","title":"Alpine Metal","active":false}]}"""

    private fun answers(state: String) = ANSWERS + mapOf(
        "browser.sessions" to """{"sessions":[${session(state)}]}""",
        "browser.watch" to """{"session":${session(state)},"profile":"local","target_fps":12,"quality":70}""",
        "browser.unwatch" to """{"session":${session(state)}}""",
        "browser.takeover" to """{"session":${session("active")}}""",
        "browser.handback" to """{"session":${session("none")}}""",
        "browser.input" to """{"ok":true}""",
        "inbox.list" to """{"unread_count":1,"needs_count":1,"items":[{"id":"i9","kind":"action_needed","title":"Browser takeover needed","body":"Sign in","agent_id":"a2","task_id":"t1","created_at":${System.currentTimeMillis()}}]}""",
    )

    private val page: String by lazy {
        val image = BufferedImage(1280, 720, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            color = Color.WHITE; fillRect(0, 0, 1280, 720)
            color = Color(0x20, 0x40, 0x80); fillRect(0, 0, 1280, 90)
            color = Color.DARK_GRAY; font = Font("SansSerif", Font.PLAIN, 40); drawString("Sign in to Nordic Parts", 420, 230)
            drawRect(420, 290, 440, 70); drawRect(420, 390, 440, 70)
        }
        ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray().let(Base64.getEncoder()::encodeToString)
    }

    private fun TestPhone.open() {
        see("need you")
        press("More")
        press("Inbox")
        press("Open browser takeover")
        waitFor("the picture is asked for") { computer.params("browser.watch").isNotEmpty() }
        computer.event("browser.frame", """{"company_id":"c1","tab_id":"x","mime_type":"image/jpeg","data_base64":"$page","width":1280,"height":720,"seq":1,"timestamp_ms":1}""")
        gone("next browser frame")
    }

    private fun TestPhone.inputs(): List<JsonObject> = computer.params("browser.input").map { it.getValue("event").jsonObject }
    private fun TestPhone.stage() = ui.onNodeWithContentDescription("Interactive managed browser viewport. Press or type to control.")

    @Test
    fun watchingAndInControl() {
        everyWindow("browser-asked", answers("requested")) { open() }
        everyWindow("browser-mine", answers("active")) { open() }
    }

    @Test
    fun theMouseIsThePages() = openDesk(answers("active")) {
        open()
        stage().performMouseInput { click(center, PointerButton.Secondary) }
        waitFor("the click") { inputs().any { it.word("type") == "mouse_up" } }
        val down = inputs().first { it.word("type") == "mouse_down" }
        assertEquals("right", down.word("button"))
        assertTrue(down.word("x")!!.toInt() in 600..680 && down.word("y")!!.toInt() in 320..400, "$down")
        stage().performMouseInput { doubleClick(center) }
        waitFor("the second click") { inputs().any { it.word("click_count") == "2" } }
        stage().performMouseInput { scroll(1f) }
        waitFor("the wheel") { inputs().any { it.word("type") == "wheel" } }
        assertEquals("100", inputs().first { it.word("type") == "wheel" }.word("delta_y"))
    }

    @Test
    fun theKeyboardIsThePagesUntilEsc() = openDesk(answers("active")) { at ->
        open()
        assertFalse(at.desk.keys.lent)
        stage().performMouseInput { click(center) }
        see("Your keyboard is in the page.")
        assertTrue(at.desk.keys.lent)
        picture("browser-typing")
        key(at, Key.Enter)
        waitFor("Enter") { inputs().any { it.word("type") == "key_down" && it.word("key") == "Enter" } }
        // The app's own keys are the page's too.
        key(at, Key.K, control = true)
        waitFor("Ctrl+K") { inputs().any { it.word("key") == "k" && it.word("modifiers") == "2" } }
        assertFalse(has("Type to find a screen"))
        key(at, Key.Escape)
        gone("Your keyboard is in the page.")
        assertFalse(at.desk.keys.lent)
        assertFalse(inputs().any { it.word("key") == "Escape" })
    }

    private fun event(key: Key, letter: Char? = null, control: Boolean = false, alt: Boolean = false, type: KeyEventType = KeyEventType.KeyDown) =
        KeyEvent(key, type, codePoint = letter?.code ?: 0xFFFF, isCtrlPressed = control, isAltPressed = alt)

    @Test
    fun keysSayWhatTheyWrite() {
        val keys = PageKeys(mac = false) { "from here" }
        assertEquals(PageInput.KeyDown("ö", "ö", 0), keys.take(event(Key.Semicolon, 'ö')))
        assertEquals(PageInput.KeyUp("ö", 0), keys.take(event(Key.Semicolon, 'ö', type = KeyEventType.KeyUp)))
        // AltGr+Q on a German keyboard.
        assertEquals(PageInput.Type("@"), keys.take(event(Key.Q, '@', control = true, alt = true)))
        assertEquals(PageInput.KeyDown("a", null, 2), keys.take(event(Key.A, '\u0001', control = true)))
        assertEquals(PageInput.Type("from here"), keys.take(event(Key.V, control = true)))
        // An accent waits for its letter, which comes by itself.
        assertNull(keys.take(event(Key.Equals)))
        assertEquals(PageInput.Type("é"), keys.take(event(Key.Unknown, 'é', type = KeyEventType.Unknown)))
        assertNull(keys.take(event(Key.Unknown, 'é', type = KeyEventType.Unknown)))
    }
}
