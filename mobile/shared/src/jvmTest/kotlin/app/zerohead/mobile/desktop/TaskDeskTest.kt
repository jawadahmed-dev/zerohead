@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import app.zerohead.mobile.screens.AT_WORK
import app.zerohead.mobile.screens.FINISHED
import app.zerohead.mobile.screens.NOW
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.WAITS
import app.zerohead.mobile.screens.longTask
import app.zerohead.mobile.screens.word
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A task as a conversation in a window (`plan/63` §2). */
class TaskDeskTest {
    private fun TestPhone.openTask() {
        waitFor("the company") { has("Today") }
        press("Tasks")
        see("Order the parts")
        if (!has("Compare the prices of three suppliers")) press("Finished")
        press("Compare the prices of three suppliers")
        see("Write to this task")
    }

    @Test
    fun inEveryLook() {
        for ((name, answers, words) in listOf(
            Triple("working", AT_WORK, "Ada is working"), Triple("waits", WAITS, "Which colour should the housing be?"),
            Triple("finished", FINISHED, "What Ada did · 9 min · $0.32"), Triple("long", longTask(300), "Message 300"),
        )) for (look in TestLook.entries) openDesk(answers, look, 1500, 1000) {
            openTask()
            see(words)
            picture("desk-task-$name-${look.file}")
            check("a task, $name, ${look.file}")
            press("Hide the list")
            see("Who does it")
            picture("desk-task-$name-whole-${look.file}")
            check("a task with its details, $name, ${look.file}")
        }
    }

    @Test
    fun enterSendsAndTheMessageStaysOnItsWayWithoutTheTask() = openDesk(FINISHED + ("tasks.comment" to "{}") + ("tasks.update" to """{"task":{"id":"t2","number":2,"title":"x","status":"todo"}}""")) { at ->
        openTask()
        computer.stop()
        waitFor("the connection to be gone") { has("onnect") }
        type("Write to this task", "And in blue?")
        key(at, Key.Enter)
        see("Waiting for the connection")
        press("Library")
        gone("And in blue?")
        computer.start()
        assertEquals("And in blue?", sent("tasks.comment").word("body"))
        assertEquals("todo", sent("tasks.update").word("status"))
    }

    /** A task writes twice what comes twice. */
    @Test
    fun aLostAnswerIsLookedUpAfterARestartAndNotWrittenTwice() {
        var kept = emptyMap<String, String>()
        openDesk(FINISHED + ("tasks.comment" to "?")) { at ->
            openTask()
            type("Write to this task", "Only once")
            key(at, Key.Enter)
            see("Sending")
            sent("tasks.comment")
            kept = mapOf("zerohead.outbox.here" to checkNotNull(at.platform.settings.get("zerohead.outbox.here")))
        }
        // It did arrive, and only the answer was lost.
        openDesk(FINISHED + ("tasks.comments" to """{"comments":[{"id":"m1","author":"user","body":"Only once","created_at":$NOW}]}"""), chosen = kept) { at ->
            openTask()
            see("Only once")
            waitFor("nothing to wait") { at.platform.settings.get("zerohead.outbox.here") == null }
            assertTrue(computer.params("tasks.comment").isEmpty())
            assertEquals(1, count("Only once"))
        }
    }

    @Test
    fun aRefusedMessageComesBackIntoTheBox() = openDesk(FINISHED + ("tasks.comment" to "!Ada was archived.")) { at ->
        openTask()
        type("Write to this task", "Hello?")
        key(at, Key.Enter)
        see("Ada was archived.")
        gone("Sending")
        assertEquals(1, count("Hello?"))
        assertEquals(1, computer.params("tasks.comment").size)
    }

    @Test
    fun theDetailsStandBesideItAndCloseWithAKey() = openDesk(FINISHED, width = 1500) { at ->
        openTask()
        press("Hide the list")
        see("Who does it")
        key(at, Key.J, control = true)
        gone("Who does it")
        press("Details")
        see("Who does it")
        press("Close the panel")
        gone("Who does it")
    }

    @Test
    fun aTaskThatIsOpenedAgainStandsWhereNewThingsBegin() {
        val before = "zerohead.task_seen" to """{"t2":${NOW - 100 * 12_000L}}"""
        openDesk(longTask(300), chosen = mapOf(before)) { at ->
            openTask()
            see("New")
            see("Message 201")
            assertFalse(has("Message 300"))
            press("Back to latest")
            see("Message 300")
            waitFor("it to be read") { at.platform.settings.get("zerohead.task_seen") != before.second }
        }
    }

    @Test
    fun aQuestionIsWhereItOpensAlsoWithNewThingsAbove() = openDesk(WAITS, chosen = mapOf("zerohead.task_seen" to """{"t2":1}""")) {
        openTask()
        see("Which colour should the housing be?")
        assertFalse(has("Back to latest"))
    }
}
