package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals

class TasksTest {
    @Test
    fun taskListInEveryLook() = everyLook("tasks-list") {
        press("Tasks")
        see("More filters")
    }

    @Test
    fun boardInEveryLook() = everyLook("tasks-board") {
        press("Tasks")
        press("Board")
        scrollTo("Backlog")
    }

    @Test
    fun aTask() = openApp(ANSWERS + ("tasks.comment" to "{}")) {
        press("Tasks")
        see("Compare the prices")
        picture("tasks")
        check("tasks")
        press("Compare the prices of three suppliers")
        see("Nordic is cheapest")
        picture("task")
        check("task")
        scrollTo("Comments")
        type("Write to this task", "Yes, with shipping")
        press("Send")
        assertEquals("Yes, with shipping", sent("tasks.comment").word("body"))
    }

    @Test
    fun aNewTaskWithDetails() = openApp(look = TestLook.ALPINE_LIGHT) {
        see("needs you")
        type("New task", "Print the labels")
        press("Add details")
        see("Assignee")
        picture("new-task")
        check("new task")
        press("Assignee, Unassigned")
        press("Ada")
        press("Create task")
        val sent = sent("tasks.create")
        assertEquals("Print the labels", sent.word("title"))
        assertEquals("a1", sent.word("assignee_agent_id"))
    }
}
