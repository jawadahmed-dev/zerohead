@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.requestFocus
import app.zerohead.mobile.screens.NOW
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.WAITS
import app.zerohead.mobile.screens.taskJson
import app.zerohead.mobile.screens.word
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val MIN = 60_000L
private const val HOUR = 60 * MIN
private const val DAY = 24 * HOUR

private fun going(id: String, agent: String, task: String, minutes: Int) =
    """{"id":"$id","agent_id":"$agent","task_id":"$task","status":"running","started_at":${NOW - minutes * MIN},"created_at":${NOW - minutes * MIN}}"""

private fun over(id: String, agent: String, task: String, status: String, ago: Long, more: String) =
    """{"id":"$id","agent_id":"$agent","task_id":"$task","status":"$status","started_at":${NOW - ago},"finished_at":${NOW - ago + 6 * MIN},"created_at":${NOW - ago}$more}"""

private fun task(id: String, number: Int, title: String, status: String, agent: String?, ago: Long, more: String = "") =
    taskJson(id, number, title, status, agent, more).replace("\"updated_at\":$NOW", "\"updated_at\":${NOW - ago}")

private val TODO = task("t9", 9, "Call the printer about the paper", "todo", null, HOUR).replace("\"work\"", "\"personal\"")

/** Something of every group: two that wait for the owner, three at work, one that failed, todos, later ones and what is over. */
internal val BUSY: Map<String, String> = OFFICE + mapOf(
    "tasks.list" to """{"tasks":[${task("t1", 1, "Order the parts", "blocked", "a2", 2 * MIN)},${task("t2", 2, "Compare the prices of three suppliers", "blocked", "a1", 20 * MIN)},
        ${task("t4", 4, "Draw the poster for the open day", "in_progress", "a4", 12 * MIN)},${task("t5", 5, "Write the text of the first page", "in_progress", "a5", 31 * MIN, ""","project_id":"pr1"""")},
        ${task("t12", 12, "Test the reader on a small phone", "in_progress", "a3", HOUR)},${task("t6", 6, "Print the labels", "in_progress", "a6", 3 * HOUR)},
        ${task("t7", 7, "Plan the spring fair", "todo", "a4", DAY, "").replace("\"medium\"", "\"high\"")},${task("t8", 8, "Find a courier for the larger boxes", "todo", "a2", 2 * DAY)},${task("t10", 10, "Sort the samples", "backlog", null, 3 * DAY)},$TODO,
        ${task("t3", 3, "Name the product", "done", "a1", 5 * HOUR)},${task("t13", 13, "Answer the questions about shipping", "done", "a5", DAY)},${task("t14", 14, "Look at the old website", "done", "a5", 4 * DAY)}]}""",
    "runs.list" to """{"runs":[${going("r1", "a4", "t4", 12)},${going("r2", "a5", "t5", 31)},${going("r7", "a3", "t12", 64)},
        ${over("r8", "a6", "t6", "failed", 3 * HOUR, ""","error":"The printer does not answer.","seen_at":null,"cost_e7":1900000""")},
        ${over("r9", "a5", "t13", "succeeded", 26 * HOUR, ""","result_text":"Two customers have their answer, and one waits for the new box.","cost_e7":4700000""")},
        ${over("r5", "a2", "t1", "succeeded", 4 * HOUR, ""","result_text":"I asked you about the order.","cost_e7":4700000""")},
        ${over("r10", "a1", "t3", "succeeded", 29 * HOUR, ""","result_text":"The product is called Fieldnotes.","cost_e7":3200000""")}]}""",
    "runs.list unseen_failed=true" to """{"runs":[${over("r8", "a6", "t6", "failed", 3 * HOUR, ""","error":"The printer does not answer.","seen_at":null""")}]}""",
    "runs.log" to """{"entries":[{"seq":1,"at":$NOW,"event":{"type":"tool_call","name":"WebFetch","summary":"https://nordic.example/shipping"}}]}""",
    "costs.by_task" to """{"rows":[{"task_id":"t3","cost_e7":3200000},{"task_id":"t5","cost_e7":6200000},{"task_id":"t13","cost_e7":null,"unpriced":true}]}""",
    // The clock of the routines is the one of this computer, as it mostly is.
    "routines.list" to OFFICE.getValue("routines.list").replace("Europe/Brussels", java.util.TimeZone.getDefault().id),
    "tasks.get" to WAITS.getValue("tasks.get"), "tasks.comments" to """{"comments":[]}""",
)

/** The open lists of a window: tasks with their board and week, runs, routines and spending. */
class ListsDeskTest {
    private fun TestPhone.place(name: String) {
        see("Spent this month")
        press("More")
        press(name)
    }

    private fun inEveryLook(test: TestPhone.(String) -> Unit) {
        for (look in TestLook.entries) for (design in listOf("ashfall", "photocopy"))
            openDesk(BUSY, look, 1440, 900, chosen = mapOf("zerohead.design" to design)) { test("$design-${look.file}") }
    }

    private fun TestPhone.shown(name: String) {
        picture(name)
        check(name)
    }

    @Test
    fun tasksInEveryLook() = inEveryLook { look ->
        press("Tasks")
        see("Waiting on you: Send the order to the supplier")
        see("Working, 3")
        shown("list-tasks-$look")
        press("Compare the prices of three suppliers")
        see("Write to this task")
        shown("list-tasks-pane-$look")
    }

    @Test
    fun theBoardInEveryLook() = inEveryLook { look ->
        press("Tasks")
        press("Board")
        see("In progress, 4")
        shown("list-board-$look")
        press("Draw the poster for the open day")
        see("Write to this task")
        shown("list-board-pane-$look")
    }

    @Test
    fun theWeekInEveryLook() = inEveryLook { look ->
        press("Tasks")
        scrollLast("Every week, 5")
        press("Every week, 5")
        scrollLast("Add something regular")
        shown("list-week-$look")
        press("Morning brief")
        see("Tasks it made")
        shown("list-week-pane-$look")
    }

    @Test
    fun runsAndRoutinesInEveryLook() = inEveryLook { look ->
        place("Runs")
        see("Working, 3")
        shown("list-runs-$look")
        press("Nia on Answer the questions about shipping")
        see("Two pictures are still missing.")
        shown("list-runs-pane-$look")
        // The button carries the name of the place that is open.
        press("Runs")
        press("Routines")
        see("Active, 4")
        shown("list-routines-$look")
        press("Morning brief")
        see("Tasks it made")
        shown("list-routines-pane-$look")
    }

    @Test
    fun spendingInEveryLook() = inEveryLook { look ->
        place("Spending")
        see("Who spent it")
        shown("list-spending-$look")
        press("Day by day")
        see("By day")
        shown("list-costs-$look")
        press("Subscriptions")
        see("Seven-day window")
        shown("list-usage-$look")
    }

    @Test
    fun theOthersInEveryLook() = inEveryLook { look ->
        place("Activity")
        see("created the task")
        shown("list-activity-$look")
        press("Activity")
        press("Projects")
        see("Housing drawings")
        shown("list-projects-$look")
        press("Projects")
        press("Views")
        see("The week")
        shown("list-views-$look")
        press("The week")
        see("Agent spend")
        shown("list-view-$look")
    }

    @Test
    fun tasksFitEveryWidth() {
        for (width in listOf(700, 1000, 1180, 2000)) openDesk(BUSY, width = width, height = 900) {
            press("Tasks")
            see("Working, 3")
            press("More filters")
            shown("list-tasks-filters-$width")
            press("More filters")
            press("Board")
            see("In progress, 4")
            shown("list-board-$width")
            press("List")
            press("Order the parts")
            see("Write to this task")
            shown("list-tasks-pane-$width")
        }
    }

    @Test
    fun whoseTasksAndFiltersNarrowTheList() = openDesk(BUSY, height = 1400) {
        press("Tasks")
        press("Whose tasks: Everyone")
        press("My todos")
        see("Call the printer about the paper")
        gone("Order the parts")
        press("Whose tasks: My todos")
        press("Everyone")
        press("More filters")
        // What is looked for is never folded.
        type("Filter by title or number", "name the")
        see("Name the product")
        press("More filters (on)")
        see("Only “name the”")
        press("Clear filters")
        see("Order the parts")
        press("More filters")
        press("Only what needs you")
        gone("Find a courier for the larger boxes")
        see("Order the parts")
        press("Clear filters")
        press("By agent")
        see("Mo, 2")
        press("All together")
        gone("Mo, 2")
        press("By what it needs")
        see("Working, 3")
    }

    @Test
    fun aTodoIsTickedInTheList() = openDesk(BUSY + ("tasks.update" to """{"task":$TODO}"""), height = 1000) {
        press("Tasks")
        press("Mark Call the printer about the paper as done")
        assertEquals("done", sent("tasks.update").word("status"))
    }

    @Test
    fun aTodoOpensBesideTheList() = openDesk(BUSY + ("tasks.get" to """{"task":${TODO.replace("\"description\":\"\"", "\"description\":\"Ask for the matt one, 120 g.\"")}}"""), TestLook.LIGHT, 1440, 900) {
        press("Tasks")
        press("Call the printer about the paper")
        see("Ask for the matt one, 120 g.")
        shown("list-todo-pane")
    }

    @Test
    fun whatIsOverUnfoldsInItsPlace() = openDesk(BUSY, height = 1400) {
        press("Tasks")
        see("Finished, 3")
        assertFalse(has("Name the product"))
        press("Finished, 3")
        see("Look at the old website")
        press("Finished, 3")
        gone("Name the product")
    }

    @Test
    fun somethingRegularIsDoneNowOnlyAfterTheYes() = openDesk(BUSY, height = 1000) { at ->
        press("Tasks")
        scrollLast("Every week, 5")
        press("Every week, 5")
        scrollLast("Add something regular")
        press("More about Morning brief")
        press("Do it now")
        see("Give Ada this task now?")
        assertTrue(computer.params("routines.run_now").isEmpty())
        press("Make the task")
        assertEquals("rt1", sent("routines.run_now").word("routine_id"))
        scrollLast("Ada has it now, as task 11.")
        assertEquals(0, at.desk.keys.dialogs)
    }

    @Test
    fun aCardMovesWithTheKeysAndTheRowHasTheFocusAgain() = openDesk(BUSY + ("tasks.update" to """{"task":$TODO}""")) { at ->
        fun focused() = ui.onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull()?.config?.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text } +
            ui.onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull()?.config?.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()
        press("Tasks")
        button("Order the parts").requestFocus()
        ui.waitForIdle()
        key(at, Key.DirectionDown)
        assertFalse("Order the parts" in focused(), "the arrows go from row to row: ${focused()}")
        key(at, Key.DirectionUp)
        press("Order the parts")
        see("Write to this task")
        escape()
        gone("Write to this task")
        assertTrue("Order the parts" in focused(), "the row has the focus again: ${focused()}")
        press("Board")
        button("Plan the spring fair").requestFocus()
        ui.waitForIdle()
        key(at, Key.DirectionRight, alt = true)
        assertEquals("in_progress", sent("tasks.update").word("status"))
    }
}
