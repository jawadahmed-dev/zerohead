package app.zerohead.mobile.contract

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** An agent's task is started in its chat, and nowhere else (`plan/63` §3a). */
class WhereTasksStartTest {
    private val sources = File("src/commonMain").walk().filter { it.extension == "kt" }.associate { it.name to it.readText() }

    /** Every file that makes a task, and why it may. */
    private val may = mapOf(
        "CreateTask.kt" to "The dialog of the chat.",
        "TodoDock.kt" to "A todo of the owner himself.",
        "TaskList.kt" to "The same, in a column of the board.",
        "RunFeedback.kt" to "\"Make a skill of this\" on a run that is over.",
    )

    @Test
    fun onlyTheseFilesMakeATask() {
        val making = Regex("""\bNewTask\(|["']tasks\.create["']""")
        val found = sources.filter { (name, text) -> name != "TasksApi.kt" && making.containsMatchIn(text) }.keys
        assertEquals(may.keys.sorted(), found.sorted(), "An agent's task starts in its chat only. For another reason to make one, say it here.")
    }

    @Test
    fun theBoxAndTheBoardMakeOnlyTodosOfHisOwn() {
        for (name in listOf("TodoDock.kt", "TaskList.kt")) for (made in Regex("""NewTask\([^\n]*""").findAll(sources.getValue(name))) {
            assertEquals(true, "personal = true" in made.value, "$name: ${made.value}")
        }
    }

    @Test
    fun theDialogIsOpenedOnlyFromAChatOrForAnAgentWithoutOne() =
        assertEquals(listOf("AgentScreen.kt", "ChatScreen.kt"), sources.filter { (name, text) -> name != "CreateTask.kt" && "CreateTaskSheet(" in text }.keys.sorted())
}
