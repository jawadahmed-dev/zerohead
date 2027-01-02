@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package app.zerohead.mobile.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.screens.chats.ChatBubble
import app.zerohead.mobile.screens.chats.TalkList
import app.zerohead.mobile.theme.LookChoice
import app.zerohead.mobile.theme.ZeroheadTheme
import app.zerohead.mobile.theme.Zh
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatTableTest {
    private val horizontal = SemanticsProperties.HorizontalScrollAxisRange
    private fun TestPhone.table() = ui.onNode(SemanticsMatcher.keyIsDefined(horizontal), true)
    private fun TestPhone.range() = table().fetchSemanticsNode().config[horizontal]
    private fun TestPhone.cell(text: String) = ui.onNode(hasText(text, substring = true), true).fetchSemanticsNode()

    private fun render(
        width: Int, desk: Boolean, text: String, look: LookChoice = LookChoice.ASHFALL,
        dark: Boolean = false, history: Boolean = false, test: TestPhone.() -> Unit,
    ) =
        onPhone(width = width, height = 360, density = 1f, content = {
            ZeroheadTheme(dark, look, still = true, desk = desk) {
                Column(Modifier.fillMaxSize().background(Zh.colors.page)) {
                    TalkList(rememberLazyListState(), 16.dp, false, false, false, {}) {
                        item { ChatBubble(false) { MarkdownText(text, chat = true) } }
                        if (history) item { Spacer(Modifier.height(720.dp)) }
                    }
                }
            }
        }) {
            see("Feature")
            ui.waitForIdle()
            val box = table().fetchSemanticsNode()
            assertEquals(20f, box.positionInRoot.x)
            assertEquals(width - 40, box.size.width)
            test()
        }

    private fun TestPhone.whole(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        assertTrue(cell(text).config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts))
        val result = layouts.single()
        assertEquals(text, result.layoutInput.text.text.trim())
        assertFalse(result.hasVisualOverflow)
        assertFalse((0 until result.lineCount).any(result::isLineEllipsized))
        assertEquals(result.layoutInput.text.length, result.getLineEnd(result.lineCount - 1))
        return result
    }

    @Test
    fun twoColumns() {
        val description = "Join the weekly meeting, take notes and assign follow-up tasks."
        val text = "| Feature | What it would do |\n| --- | --- |\n| **Cross-computer delegation** | $description |"
        for (width in listOf(360, 560, 400)) for (look in LookChoice.entries) for (dark in listOf(false, true)) {
            val desk = width != 360
            val name = "jvm-${if (desk) "pc" else "phone"}-${width}x360-$look-${if (dark) "dark" else "light"}"
            render(width, desk, text, look, dark) {
                picture(name)
                assertEquals(0f, range().maxValue())
                whole("Feature")
                whole("What it would do")
                assertTrue(whole(description).lineCount > 1)
                assertTrue(whole("Cross-computer delegation").layoutInput.text.spanStyles.any { (it.item.fontWeight?.weight ?: 0) >= 600 })
            }
        }
    }

    @Test
    fun threeColumnsWrapAndShortFourFit() {
        render(320, false, "| Feature | What it would do | Date |\n| --- | --- | --- |\n| Notes | Write a list of next steps | [Today](https://example.org) |") {
            assertEquals(0f, range().maxValue())
            assertTrue(whole("What it would do").lineCount > 1)
            assertTrue(whole("Write a list of next steps").lineCount > 1)
            assertTrue(whole("Today").layoutInput.text.getLinkAnnotations(0, 5).isNotEmpty())
        }
        render(320, false, "| Feature | A | B | C |\n| --- | --- | --- | --- |\n| Notes | 1 | 2 | 3 |") {
            assertEquals(0f, range().maxValue())
        }
    }

    private val wide = "| Feature | Who needs it | What it would do | When to send it |\n| --- | --- | --- | --- |\n" +
        "| Daily meeting notes | Everyone at the meeting | Write a list of next steps | Send it tomorrow morning |"

    @Test
    fun fourColumnsScrollTogether() {
        render(680, true, wide) {
            assertEquals(0f, range().maxValue())
            whole("Send it tomorrow morning")
        }
        for (desk in listOf(false, true)) render(360, desk, wide, history = true) {
            val last = "Send it tomorrow morning"
            val heading = "When to send it"
            val start = cell(last).positionInRoot.x
            val platform = if (desk) "pc" else "phone"
            picture("jvm-$platform-360x360-wide-start")
            assertTrue(start > 340f)
            assertEquals(start, cell(heading).positionInRoot.x)
            if (desk) {
                table().requestFocus()
                val root = checkNotNull(table().fetchSemanticsNode().root)
                main {
                    assertTrue(root.sendKeyEvent(KeyEvent(Key.DirectionRight, KeyEventType.KeyDown)))
                    val _ = root.sendKeyEvent(KeyEvent(Key.DirectionRight, KeyEventType.KeyUp))
                }
                ui.waitForIdle()
                assertTrue(range().value() > 0f)
                table().performMouseInput { moveTo(center); scroll(Offset(-20f, 0f)) }
                ui.waitForIdle()
                assertEquals(0f, range().value())
                val bar = table().fetchSemanticsNode().boundsInRoot
                ui.onNode(isRoot()).performMouseInput {
                    moveTo(Offset(bar.left + 25f, bar.bottom + 6f))
                    press()
                    moveBy(Offset(30f, 0f))
                    moveBy(Offset(210f, 0f))
                    release()
                }
            } else table().performTouchInput { swipeLeft() }
            ui.waitForIdle()
            assertEquals(range().maxValue(), range().value())
            assertEquals(start - range().value(), cell(heading).positionInRoot.x)
            assertEquals(cell(heading).positionInRoot.x, cell(last).positionInRoot.x)
            assertTrue(cell(last).positionInRoot.x + cell(last).size.width <= 340)
            whole(last)
            picture("jvm-$platform-360x360-wide-end")
            if (desk) table().performMouseInput { moveTo(center); scroll(-10f) }
            else table().performTouchInput { swipeDown() }
            ui.waitForIdle()
            val vertical = SemanticsProperties.VerticalScrollAxisRange
            val offset = ui.onNode(SemanticsMatcher.keyIsDefined(vertical)).fetchSemanticsNode().config[vertical].value()
            assertTrue(offset > 0f)
        }
    }

    @Test
    fun unbrokenTextCanWidenASmallTable() {
        for (length in listOf(80, 5000)) {
            val word = "W".repeat(length)
            render(320, false, "| Feature | Code |\n| --- | --- |\n| Notes | $word |") {
                assertTrue(range().maxValue() > 0f)
                whole(word)
            }
        }
    }
}
