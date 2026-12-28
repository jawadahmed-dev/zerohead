package app.zerohead.mobile.lib

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import app.zerohead.mobile.model.BrowserSession
import app.zerohead.mobile.model.InboxItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BrowserPageTest {
    private val view = PageView().with(stage = Size(640f, 1000f), page = Size(1280f, 720f))

    @Test
    fun aPressLandsWhereItIsOnThePage() {
        assertEquals(0.5f, view.scale)
        assertEquals(Offset(640f, 360f), view.onPage(Offset(320f, 500f)))
        assertEquals(Offset(0f, 0f), view.onPage(Offset(0f, 320f)))
        assertNull(view.onPage(Offset(320f, 100f)), "beside the page")
        assertEquals(Offset(640f, 0f), view.nearest(Offset(320f, 100f)))
    }

    @Test
    fun zoomingKeepsWhatIsUnderTheFingers() {
        val finger = Offset(160f, 500f)
        val before = view.onPage(finger)!!
        val after = view.moved(finger, Offset.Zero, 2f)
        assertEquals(before, after.onPage(finger))
        val far = after.moved(finger, Offset(9_000f, 9_000f), 1f)
        assertEquals(0f, far.topLeft.x, "no gap at the side")
        assertEquals(140f, far.topLeft.y, "still in the middle where it is not taller than the stage")
        assertEquals(view, far.moved(finger, Offset.Zero, 0.01f))
    }

    @Test
    fun whatWaitsAddsUpAndKeepsItsOrder() {
        val inputs = PageInputs()
        val at = Offset(1f, 1f)
        listOf(PageInput.Scroll(at, Offset(0f, 10f)), PageInput.Scroll(at, Offset(0f, 5f)), PageInput.Down(at), PageInput.Move(at), PageInput.Move(Offset(2f, 2f)),
            PageInput.Up(at), PageInput.Type("a"), PageInput.Type("b")).forEach(inputs::add)
        assertEquals(listOf(PageInput.Scroll(at, Offset(0f, 15f)), PageInput.Down(at), PageInput.Move(Offset(2f, 2f)), PageInput.Up(at), PageInput.Type("a"), PageInput.Type("b")),
            generateSequence(inputs::next).toList())
    }

    @Test
    fun theWordsTheComputerTakes() {
        assertEquals("""{"type":"click","x":12,"y":7,"button":"left","click_count":1}""", PageInput.Click(Offset(12.4f, 6.6f)).json().toString())
        assertEquals("""{"type":"wheel","x":0,"y":0,"delta_x":0,"delta_y":-30}""", PageInput.Scroll(Offset.Zero, Offset(0f, -30f)).json().toString())
        assertEquals("""{"type":"reload"}""", PageInput.Turn("reload").json().toString())
        assertEquals("https://nordic.example", pageAddress(" nordic.example "))
        assertEquals("http://nordic.example", pageAddress("http://nordic.example"))
        assertNull(pageAddress("  "))
    }

    @Test
    fun onlyItsOwnRequestLeadsToTheBrowser() {
        val asked = BrowserSession("c", active = true, takeover = "requested", taskId = "t", inboxItemId = "i")
        fun item(id: String, kind: String = "action_needed", task: String? = null) = InboxItem(id, kind, "Sign in", taskId = task, createdAt = 1)
        assertTrue(asksForBrowser(item("i"), asked))
        assertTrue(asksForBrowser(item("x", task = "t"), asked))
        assertFalse(asksForBrowser(item("x", "question", "t"), asked))
        assertFalse(asksForBrowser(item("i"), asked.copy(takeover = "none")))
        assertFalse(asksForBrowser(item("i"), null))
    }
}
