package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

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
        press("Tasks")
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

    @Test
    fun aTaskThatIsGoneSaysSo() = openApp(ANSWERS - "tasks.get") {
        press("Tasks")
        press("Compare the prices of three suppliers")
        see("This task is gone.")
        picture("task-gone")
        assertFalse(has("Try again"))
        assertFalse(has("Write to this task"))
    }

    private val skill = """{"name":"prices","label":"Compare prices","description":"Finds the cheapest","kind":"skill","skill_path":"skills/prices.md","skill_scope":"team","qualified_name":"company:prices"}"""
    private val withSkills = ANSWERS + mapOf(
        "slash.catalog" to """{"entries":[$skill,{"name":"model","label":"Model","description":"","kind":"control","qualified_name":"model"}]}""",
        "skills.list" to """{"skills":[{"path":"skills/prices.md","slug":"prices","scope":"team","name":"Compare prices","slash":"prices","team_id":"g1"}]}""",
    )

    @Test
    fun aSlashOffersSkillsInTheBoxOfTasks() = openApp(withSkills) {
        press("Tasks")
        type("New task", "for the housing /pri")
        see("Finds the cheapest")
        picture("tasks-skills")
        assertFalse(has("/model"))
        press("/prices")
        press("Send task")
        assertEquals("/prices for the housing", sent("tasks.create").word("title"))
    }

    @Test
    fun aSkillTheAssigneeCannotReachIsNotSent() = openApp(withSkills) {
        press("Tasks")
        type("New task", "/prices for the housing")
        see("Send task")
        computer.answers["slash.catalog"] = """{"entries":[]}"""
        press("Assign task to, Unassigned")
        press("Bo")
        see("This assignee cannot reach the selected skill.")
        assertFalse(enabled("Send task"))
    }
}
