package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TasksTest {
    @Test
    fun taskListInEveryLook() = everyLook("tasks-list") {
        press("Tasks")
        see("More filters")
    }

    private val news = """{"id":"r1","title":"Morning news","agent_id":"a1","schedule":{"kind":"daily","at":"09:00"},"time_zone":"UTC","next_due_at":${NOW + 3_600_000}}"""
    private val report = """{"id":"r2","title":"Weekly report","agent_id":"a3","schedule":{"kind":"weekdays","days":["fri"],"at":"16:00"},"time_zone":"UTC","paused":true}"""
    private val regular = ANSWERS + ("routines.list" to """{"routines":[$news,$report]}""")

    @Test
    fun byWhatTheyNeed() = openApp {
        press("Tasks")
        see("Needs you")
        see("Bo asks: Send the order to the supplier.")
        scrollTo("Working now")
        assertFalse(has("Name the product"))
        press("Finished")
        see("Name the product")
    }

    @Test
    fun theWeekInEveryLook() = everyLook("tasks-week", regular) {
        press("Tasks")
        press("Every week")
        see("Morning news")
        assertFalse(has("Send task"))
    }

    @Test
    fun aRoutineIsPausedAndRunOnlyAfterTheYes() = openApp(regular + mapOf(
        "routines.pause" to """{"routine":$news}""",
        "routines.run_now" to """{"routine":$news,"task":${taskJson("t9", 9, "Morning news", "todo", "a1")}}""",
    )) {
        press("Tasks")
        press("Every week")
        scrollTo("Paused. Every Fri")
        press("Pause Morning news")
        assertEquals("r1", sent("routines.pause").word("routine_id"))
        press("Do it now: Morning news")
        see("Give Ada this task now?")
        assertEquals(0, computer.params("routines.run_now").size)
        press("Make the task")
        assertEquals("r1", sent("routines.run_now").word("routine_id"))
        scrollTo("Ada has it now, as task 9.")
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
        see("Which colour should the housing be?")
        type("Write to this task", "Yes, with shipping")
        press("Send")
        assertEquals("Yes, with shipping", sent("tasks.comment").word("body"))
    }

    /** A task that Ada answered, with nothing going on. */
    private val answered = QUIET + mapOf(
        "tasks.get" to """{"task":${taskJson("t2", 2, "Compare the prices of three suppliers", "in_review", "a1", ""","created_at":${NOW - 700_000}""")}}""",
        "tasks.comments" to """{"comments":[]}""",
        "runs.list" to """{"runs":[${ended("r1", "a1", "t2", 3_200_000, "Nordic is cheapest, at 12.40 each.")}]}""",
    )

    /** The owner, 2026-12-30: after Send the page kept the last answer, as if nothing had happened. */
    @Test
    fun whatHeWritesStandsUnderTheAnswerWithTheWork() = openApp(answered + ("tasks.comment" to "{}")) {
        press("Tasks")
        press("Compare the prices of three suppliers")
        see("Nordic is cheapest, at 12.40 each.")
        computer.onAsk = { if (it == "tasks.comment") {
            computer.answers["tasks.comments"] = """{"comments":[{"id":"m1","author":"user","body":"And with shipping?","created_at":${NOW - 2_000}}]}"""
            computer.answers["runs.list"] = """{"runs":[{"id":"r2","agent_id":"a1","task_id":"t2","status":"running","started_at":${NOW - 1_000},"created_at":${NOW - 1_000}},${ended("r1", "a1", "t2", 3_200_000, "Nordic is cheapest, at 12.40 each.")}]}"""
        } }
        type("Write to this task", "And with shipping?")
        press("Send")
        assertEquals("And with shipping?", sent("tasks.comment").word("body"))
        computer.event("run.started", """{"run":{"id":"r2","task_id":"t2"}}""")
        see("Ada is working")
        assertFalse(has("last answer"), "an answer from before stands as if it were the new one")
        assertTrue(top("Nordic is cheapest, at 12.40 each.") < top("And with shipping?"), "the answer from before stands above what he wrote")
        assertTrue(top("And with shipping?") < top("Ada is working"), "the work stands under what he wrote")
    }

    /** Before the computer has said anything. */
    @Test
    fun whatHeSendsIsThereAtOnce() = openApp(answered + ("tasks.comment" to "?")) {
        press("Tasks")
        press("Compare the prices of three suppliers")
        see("Nordic is cheapest, at 12.40 each.")
        type("Write to this task", "And with shipping?")
        press("Send")
        see("Sending")
        assertTrue(top("Nordic is cheapest, at 12.40 each.") < top("And with shipping?"))
        assertTrue(top("And with shipping?") < top("Write to this task"), "it is out of the box and among the messages")
    }

    @Test
    fun aNewTaskWithDetails() = openApp(look = TestLook.LIGHT) {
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
