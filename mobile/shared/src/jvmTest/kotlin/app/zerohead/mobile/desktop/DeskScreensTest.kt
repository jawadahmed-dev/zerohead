@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performMouseInput
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.NOW
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.WORKING
import app.zerohead.mobile.screens.taskJson
import app.zerohead.mobile.screens.word
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.measureTime

/** A chat with [count] messages, of which the computer gives the newest [page]. */
private fun longChat(count: Int): String {
    val entries = (1..count).joinToString(",") { at ->
        val text = if (at % 2 == 1) "Question $at" else "**Answer $at** with a list.\\n\\n- one\\n- two\\n\\nAnd `code`."
        """{"seq":$at,"kind":"${if (at % 2 == 1) "owner" else "reply"}","at":${NOW - (count - at) * 1000L},"text":"$text"}"""
    }
    return """{"has_before":false,"chat":{"task_id":"ch1","agent_id":"a1","title":"Ada","is_main":true,"generation":4,"last_seq":$count,"last_read_seq":$count,"state":"idle","asks":[]},"entries":[$entries]}"""
}

/** From Team, where a chat has all the room. From Today it opens beside the path. */
internal fun TestPhone.openAda() {
    waitFor("Today") { has("need you") || has("needs you.") }
    press("Team")
    press(ui.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
        .flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }.first { it.startsWith("Ada, ") })
    see("Message Ada")
}

internal fun TestPhone.written(field: String): String =
    ui.onAllNodes(hasContentDescription(field) and androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).onFirst()
        .fetchSemanticsNode().config[SemanticsProperties.EditableText].text

internal fun TestPhone.insert(field: String, text: String) {
    val box = ui.onAllNodes(hasContentDescription(field) and androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.InsertTextAtCursor)).onFirst().fetchSemanticsNode()
    main { check(box.config[SemanticsActions.InsertTextAtCursor].action!!(androidx.compose.ui.text.AnnotatedString(text))) }
    ui.waitForIdle()
}

class DeskScreensTest {
    @Test
    fun enterSendsAndShiftEnterDoesNot() = openDesk { at ->
        openAda()
        type("Message Ada", "One")
        key(at, Key.Enter, shift = true)
        assertTrue(computer.params("bot_chats.send").isEmpty())
        assertTrue('\n' in written("Message Ada"), "a new line")
        type("Message Ada", "And the shipping?")
        key(at, Key.Enter)
        assertEquals("And the shipping?", sent("bot_chats.send").word("text") ?: sent("bot_chats.send").word("body"))
        waitFor("an empty box") { written("Message Ada").isEmpty() }
    }

    @Test
    fun aDraftIsThereAgain() = openDesk { at ->
        openAda()
        type("Message Ada", "Half a thought")
        waitFor("it to be kept") { at.platform.settings.get("zerohead.draft.c1/chat/ch1") == "Half a thought" }
        press("Tasks")
        see("Order the parts")
        openAdaAgain()
        assertEquals("Half a thought", written("Message Ada"))
    }

    private fun TestPhone.openAdaAgain() {
        press(ui.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }.first { it.startsWith("Ada, ") })
        see("Message Ada")
    }

    @Test
    fun aCopiedPictureIsAttached() = openDesk { at ->
        openAda()
        type("Message Ada", "Look")
        at.files.copied = listOf(PhoneFile("Pasted picture.png", "image/png", ByteArray(20)))
        key(at, Key.V, control = true)
        see("Pasted picture.png")
    }

    @Test
    fun aLongChatFindsAndScrolls() {
        val found = """{"hits":[{"task_id":"ch1","seq":1500,"text":"Answer 1500","agent_id":"a1","bot":"Ada","kind":"reply"},{"task_id":"ch1","seq":40,"text":"Answer 40","agent_id":"a1","bot":"Ada","kind":"reply"}]}"""
        openDesk(ANSWERS + mapOf("bot_chats.entries" to longChat(2000), "bot_chats.search" to found)) { at ->
            openAda()
            see("Answer 2000")
            // Each letter goes in as the system gives it, and the next one waits until it is drawn.
            val words = "Is it faster now"
            val typed = measureTime { for (letter in words) insert("Message Ada", letter.toString()) }
            assertEquals(words, written("Message Ada"), "every letter arrived")
            println("typing in a chat of 2,000 messages: ${typed.inWholeMilliseconds / words.length} ms a letter, with the test around it")
            key(at, Key.F, control = true)
            see("Find in this chat")
            val wide = findField()
            type("Find in this chat", "Answer")
            see("1 of 2")
            assertEquals(wide, findField(), "the field keeps its width while somebody types")
            see("Answer 1500")
            picture("desk-find")
            key(at, Key.Enter)
            see("2 of 2")
            picture("desk-find-back")
            see("Answer 40")
            see("Back to latest")
            press("Close")
            press("Back to latest")
            see("Answer 2000")
        }
    }

    @Test
    fun nothingFoundKeepsTheFieldAsWide() = openDesk(ANSWERS + ("bot_chats.search" to """{"hits":[]}""")) { at ->
        openAda()
        key(at, Key.F, control = true)
        see("Find in this chat")
        val wide = findField()
        type("Find in this chat", "zebra")
        see("Nothing found")
        assertEquals(wide, findField())
    }

    @Test
    fun theBoardMovesACardWithTheMouse() = openDesk(WORKING + ("tasks.update" to """{"task":{"id":"t2","number":2,"title":"Compare the prices of three suppliers","status":"todo","kind":"work"}}""")) {
        see("working")
        press("Tasks")
        press("Board")
        see("In review")
        picture("desk-board")
        check("the board")
        val card = place("Compare the prices of three suppliers")
        val column = place("To do, 0")
        ui.onAllNodes(isRoot()).onFirst().performMouseInput {
            moveTo(card); press(); moveTo(card + Offset(20f, 8f)); moveTo(Offset(column.x, card.y + 30f)); moveTo(Offset(column.x + 4f, card.y + 34f))
        }
        ui.waitForIdle()
        picture("desk-board-held")
        ui.onAllNodes(isRoot()).onFirst().performMouseInput { release() }
        val asked = sent("tasks.update")
        assertEquals("t2", asked.word("task_id"))
        assertEquals("todo", asked.word("status"))
    }

    private fun TestPhone.focused(): String? = ui.onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull()?.config?.getOrNull(SemanticsProperties.EditableText)?.text

    private fun TestPhone.findField() =
        ui.onAllNodes(hasContentDescription("Find in this chat") and androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).onFirst()
            .fetchSemanticsNode().boundsInRoot.let { it.left to it.right }

    private fun TestPhone.place(text: String): Offset = ui.onAllNodes(hasText(text)).fetchSemanticsNodes().last().boundsInRoot.center

    @Test
    fun searchTakesTheFirstWithEnter() = openDesk(ANSWERS + ("tasks.get" to """{"task":${taskJson("t1", 1, "Order the parts", "blocked", "a2")}}""")) { at ->
        see("need you")
        key(at, Key.K, control = true)
        see("Type to find a screen")
        type("Search workspace", "Order the")
        see("#1 Order the parts")
        assertEquals("Order the", focused(), "the box has the keys")
        key(at, Key.Enter)
        waitFor("the task to be asked for") { computer.params("tasks.get").isNotEmpty() }
        assertEquals("t1", computer.params("tasks.get").first().word("task_id"))
        gone("Ask / Plan")
        see("Order the parts")
    }

    @Test
    fun theFirstScreensInEveryLook() {
        for (look in TestLook.entries) for (design in listOf("ashfall", "photocopy")) {
            val name = "$design-${look.file}"
            openDesk(WORKING, look, chosen = mapOf("zerohead.design" to design)) {
                see("working")
                see("Earlier today")
                picture("today-$name")
                check("Today, $name")
                press("Tasks")
                see("Working, 2")
                picture("tasks-$name")
                check("Tasks, $name")
            }
            openDesk(ANSWERS, look, chosen = mapOf("zerohead.design" to design)) {
                openAda()
                picture("chat-$name")
                check("a chat, $name")
                assertFalse(has("Something went wrong") && !has("bot_chats.results"))
            }
        }
    }
}
