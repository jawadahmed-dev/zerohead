package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Creating a task in the chat of the agent that does it (`plan/63` §3a). */
class CreateTaskTest {
    private val now = ANSWERS + mapOf(
        "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90"),
        "agents.hold_status" to """{"held":false}""",
        "slash.catalog" to """{"entries":[{"kind":"skill","label":"Compare prices","name":"prices","qualified_name":"company:prices"},{"kind":"skill","label":"Another","name":"task","qualified_name":"company:task"}]}""",
        "bot_chats.entries" to ANSWERS.getValue("bot_chats.entries").replace(""""state":"working","asks":[],"reply":{"id":"r9","status":"running"}""", """"state":"done","asks":[]"""),
    )

    private fun TestPhone.openAda() {
        press("Team, 1 with something new")
        pressFirst("Ada")
        see("Message Ada")
    }

    private fun TestPhone.create() {
        press("Add files or a task")
        press("Create task")
        see("New task for Ada")
    }

    @Test
    fun theDialogInEveryLook() = everyLook("create-task", now) {
        openAda()
        create()
        see("What to do")
    }

    @Test
    fun theMenuOfThePlus() = openApp(now) {
        openAda()
        press("Add files or a task")
        see("Create task")
        picture("chat-plus")
        check("the plus of a chat")
    }

    @Test
    fun theWordsInTheBoxGoAlongAndLeaveItOnlyWhenTheTaskWasMade() = openApp(now) {
        openAda()
        type("Message Ada", "Print the labels\nForty of them, matt.")
        create()
        see("Forty of them, matt.")
        press("Cancel")
        gone("New task for Ada")
        see("Forty of them, matt.")
        assertTrue(computer.params("tasks.create").isEmpty())
        create()
        press("More options")
        see("Priority")
        picture("create-task-options")
        check("the dialog with all options")
        press("Create task")
        val made = sent("tasks.create")
        assertEquals("Print the labels", made.word("title"))
        assertEquals("Forty of them, matt.", made.word("description"))
        assertEquals("a1", made.word("assignee_agent_id"))
        assertEquals("ch1", made.word("chat_task_id"))
        assertFalse(made.word("key").isNullOrBlank())
        gone("New task for Ada")
        gone("Forty of them, matt.")
        see("Message Ada")
    }

    @Test
    fun aSlashDoesTheSameAndNeverGoesToTheComputer() = openApp(now) {
        openAda()
        type("Message Ada", "/ta")
        see("Create a task for Ada")
        assertFalse(has("Another"), "the app's own command stands for this word")
        type("Message Ada", "/task Print the labels")
        press("Send")
        see("New task for Ada")
        press("Create task")
        assertEquals("Print the labels", sent("tasks.create").word("title"))
        assertTrue(computer.params("bot_chats.send").isEmpty())
        gone("/task Print the labels")
    }

    /** Nobody knows whether it was made, so the same request goes again, also after the dialog was closed. */
    @Test
    fun aLostAnswerMakesNoSecondTask() = openApp(now + ("tasks.create" to "!!internal")) {
        openAda()
        type("Message Ada", "Print the labels")
        create()
        press("Create task")
        see("Try again")
        press("Cancel")
        create()
        see("that makes no second task")
        picture("create-task-lost")
        computer.answers["tasks.create"] = ANSWERS.getValue("tasks.create")
        // Not even leaving the chat forgets it.
        press("Cancel")
        press("Back")
        openAda()
        create()
        press("Try again")
        gone("New task for Ada")
        val both = computer.params("tasks.create")
        assertEquals(2, both.size)
        assertEquals(both[0], both[1])
    }

    @Test
    fun aNoLeavesTheWordsAndTheNextTryIsANewOne() = openApp(now + ("tasks.create" to "!This project has no folder.")) {
        openAda()
        type("Message Ada", "Print the labels")
        create()
        press("Create task")
        see("This project has no folder.")
        type("Title", "Print the small labels")
        computer.answers["tasks.create"] = ANSWERS.getValue("tasks.create")
        press("Create task")
        gone("New task for Ada")
        val both = computer.params("tasks.create")
        assertEquals("Print the small labels", both[1].word("title"))
        assertTrue(both[0].word("key") != both[1].word("key"))
    }

    @Test
    fun aPausedOneSaysWhenItStarts() = openApp(now + ("agents.list" to now.getValue("agents.list").replaceFirst("\"active\"", "\"paused\""))) {
        openAda()
        create()
        see("Ada is paused and starts once you resume it.")
    }

    @Test
    fun anOlderComputerIsNotAskedForWhatItDoesNotKnow() = openApp(now + ("connect.status" to ANSWERS.getValue("connect.status"))) {
        openAda()
        create()
        type("Title", "Print the labels")
        press("Create task")
        assertFalse("key" in sent("tasks.create") || "chat_task_id" in sent("tasks.create"))
        see("Task #9 given to Ada. It is in Tasks.")
    }

    @Test
    fun theFirstStepOpensTheChatOfTheLeadWithTheDialog() = openApp(now + ("tasks.list" to """{"tasks":[]}""")) {
        see("need you")
        press("More")
        press("2 setup steps left")
        pressFirst("Go")
        see("New task for Ada")
    }

    @Test
    fun withoutTasksThePageSaysWhereTheyStart() = openApp(now + ("tasks.list" to """{"tasks":[]}""")) {
        press("Tasks")
        see("No tasks yet")
        picture("tasks-none")
        check("no tasks")
        press("Open the chat")
        see("Message Ada")
        assertFalse(has("New task for Ada"))
    }

    @Test
    fun aCaptureForAnAgentIsAMessageInItsChat() = openApp(now + ("capture.create" to """{"note_path":"notes/a.md","revision":"1","created_people":[],"task_id":"ch1"}""")) {
        press("Capture")
        type("Note", "Ask Nordic for a sample.")
        press("Hand off to, None · save note only")
        press("The chat with Ada")
        see("Ada reads it as your message and answers there.")
        press("Save")
        val note = sent("capture.create")
        assertEquals("assistant_thread", note.word("handoff_mode"))
        assertEquals("a1", note.word("handoff_agent_id"))
        press("Open chat")
        see("Message Ada")
        assertTrue(computer.params("tasks.create").isEmpty())
    }

    /** Its cards come later. Until then an entry about a task says nothing that is not so. */
    @Test
    fun whatAnEntryAboutATaskSays() {
        fun entry(seq: Int, kind: String, title: String, card: String, more: String = "") =
            """{"task_id":"ch1","seq":$seq,"generation":4,"kind":"$kind","at":$NOW,"starred":false,"task":{"id":"t$seq","number":$seq,"title":"$title","kind":"work","status":"done"},"task_card":{"newest":true,"cost_e7":0,"unpriced":false,$card}$more}"""
        val entries = listOf(
            entry(4, "work", "Print the labels", """"state":"working""""),
            entry(5, "result", "Fold the boxes", """"state":"failed","ended":"failed""""),
            entry(6, "result", "Order the tape", """"state":"done","ended":"done"""", ""","text":"The tape is ordered.""""),
            entry(7, "folded", "Water the plants", """"state":"done","ended":"done""""),
        )
        val page = now.getValue("bot_chats.entries").let { it.dropLast(it.length - it.lastIndexOf(']')) + "," + entries.joinToString(",") + it.substring(it.lastIndexOf(']')) }
        openApp(now + ("bot_chats.entries" to page)) {
            openAda()
            see("Print the labels")
            see("The result of Fold the boxes")
            see("It failed, and there is no result.")
            see("The tape is ordered.")
            assertFalse(has("Finished without a message."))
            assertFalse(has("Water the plants"))
            picture("chat-task-entries")
        }
    }
}
