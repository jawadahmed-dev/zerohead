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
    fun byWhatTheyNeed() = openApp(ANSWERS + ("inbox.list" to ANSWERS.getValue("inbox.list").replace("\"t2\"", "\"other\""))) {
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
        assertFalse(has("Add a todo for yourself"))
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
    fun aTaskAtWorkInEveryLook() = everyLook("task-working", AT_WORK) {
        open()
        see("Ada is working")
        see("And with shipping to Norway?")
    }

    @Test
    fun aTaskThatWaitsForHimInEveryLook() = everyLook("task-waits", WAITS) {
        open()
        // What he has to answer is there without scrolling.
        see("Which colour should the housing be?")
        see("Your answer")
    }

    @Test
    fun aFinishedTaskInEveryLook() = everyLook("task-finished", FINISHED) {
        open()
        see("What Ada did · 9 min · $0.32")
        see("Finished")
        assertFalse(has("Mark as done"))
    }

    @Test
    fun aLongTaskInEveryLook() = everyLook("task-long", longTask(300)) {
        open()
        see("Message 300")
        assertFalse(has("Message 100"), "only what is near is drawn")
    }

    @Test
    fun whoWorksForWhomInEveryLook() = everyLook("task-parts", PARTS) {
        open()
        see("Part of Launch page, for Kit")
        see("1 of 3 done")
        // What a part of a part needs stands above the box, with whose it is.
        see("Bo, for “Buy one of each”")
        see("May I spend 40 euros on samples?")
        scrollTo("Ask Nordic for samples")
        see("Ada gave Bo")
    }

    @Test
    fun theResultOfAPartFoldsOutInItsLine() = openApp(PARTS) {
        open()
        scrollTo("Ask Nordic for samples")
        assertFalse(has("samples on Monday"))
        press("The result of Ask Nordic for samples")
        see("They send two samples on Monday.")
        picture("task-part-result")
    }

    private val newer = "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90")
    private val free = "agents.hold_status" to """{"held":false}"""

    @Test
    fun stopWithThePartsIsOneRequestForAllOfIt() = openApp(PARTS + newer + free + ("tasks.update" to PARTS.getValue("tasks.get"))) {
        open()
        press("Stop")
        see("Stop the parts too?")
        see("Bo works on a part of this.")
        picture("task-stop-whole")
        check("stop with parts, all at once")
        press("Stop all of it")
        gone("Stop the parts too?")
        val asked = sent("tasks.update")
        assertEquals("cancelled", asked.word("status"))
        assertEquals("true", asked.word("include_subtasks"))
        assertTrue(computer.params("runs.cancel").isEmpty())
    }

    @Test
    fun stopWithoutThePartsEndsOnlyItsRun() = openApp(PARTS + newer + free + ("tasks.update" to PARTS.getValue("tasks.get"))) {
        open()
        press("Stop")
        press("Stop Ada only")
        gone("Stop the parts too?")
        assertEquals("r5", sent("runs.cancel").word("run_id"))
        assertTrue(computer.params("tasks.update").isEmpty())
    }

    /** Also when nobody works on it now: a part that has not started yet would still start. */
    @Test
    fun aTaskThatOnlyWaitsForItsPartsIsStoppedWithThem() = openApp(PARTS + newer + free + mapOf(
        "tasks.update" to PARTS.getValue("tasks.get"), "runs.list" to """{"runs":[]}""", "runs.list task_id=t2" to """{"runs":[]}""",
    )) {
        open()
        press("Stop")
        see("Stop this and its parts?")
        see("Nobody works on its open parts now.")
        picture("task-stop-waiting")
        press("Stop all of it")
        gone("Stop this and its parts?")
        assertEquals("true", sent("tasks.update").word("include_subtasks"))
    }

    @Test
    fun onAnOlderComputerStopAsksAboutThePartsAndClosesNothing() = openApp(PARTS) {
        open()
        press("Stop")
        see("Stop the parts too?")
        see("Bo works on a part of this.")
        picture("task-stop-parts")
        check("stop with parts")
        press("Stop all of them")
        waitFor("both to stop") { computer.params("runs.cancel").size == 2 }
        assertEquals(listOf("r5", "r6"), computer.params("runs.cancel").map { it.word("run_id") })
        // A part that is closed would wake the one who handed it on.
        assertTrue(computer.params("tasks.update").isEmpty())
    }

    @Test
    fun itsDetailsAreASheetOnAPhone() = openApp(FINISHED) {
        open()
        press("Details")
        see("Who does it")
        press("Change the task")
        type("Title", "Compare four suppliers")
        see("Save changes")
        picture("task-details")
        check("the details of a task")
        press("Close")
        gone("Who does it")
        // What was not saved is there again.
        press("Details")
        see("Save changes")
        assertTrue(has("Compare four suppliers"))
    }

    @Test
    fun whatAnAgentDidOpensUnderItsAnswer() = openApp(FINISHED + ("runs.get" to """{"run":${ended("r1", "a1", "t2", 3_200_000, "Nordic.")}}""")) {
        open()
        press("What Ada did · 9 min · $0.32")
        see("Ada started working.")
        see("How did this run go?")
        press("Show the raw log")
        see("Raw log")
    }

    @Test
    fun whyNobodyStartsIsSaid() = openApp(answered + mapOf(
        "agents.list" to """{"agents":[${agentJson("a1", "Ada", "Writes").replace("\"active\"", "\"paused\"")}]}""",
        "agents.update" to """{"agent":${agentJson("a1", "Ada", "Writes")}}""",
        "tasks.comment" to """{"comment":{"id":"m1","author":"user","body":"And now?","created_at":${NOW - 2_000}}}""",
    )) {
        open()
        computer.onAsk = { if (it == "tasks.comment") computer.answers["tasks.comments"] = """{"comments":[{"id":"m1","author":"user","body":"And now?","created_at":${NOW - 2_000}}]}""" }
        type("Write to this task", "And now?")
        press("Send")
        see("Ada is paused. It goes on with this once you resume it.")
        picture("task-paused")
        press("Resume, Ada")
        assertEquals("active", sent("agents.update").word("status"))
    }

    /** The message is in the task, and only the second step failed. It is never written again. */
    @Test
    fun aFinishedTaskThatCouldNotBeReopenedSaysSo() = openApp(FINISHED + mapOf(
        "tasks.comment" to """{"comment":{"id":"m9","author":"user","body":"One more thing","created_at":$NOW}}""", "tasks.update" to "!The task has open blockers.",
    )) {
        open()
        computer.onAsk = { if (it == "tasks.comment") computer.answers["tasks.comments"] = """{"comments":[{"id":"m9","author":"user","body":"One more thing","created_at":$NOW}]}""" }
        type("Write to this task", "One more thing")
        see("Sending this reopens the task and wakes Ada.")
        press("Send")
        see("This task is finished, so nobody starts on it.")
        assertEquals("todo", sent("tasks.update").word("status"))
        press("Reopen")
        see("The task has open blockers.")
        assertEquals(1, computer.params("tasks.comment").size)
    }

    @Test
    fun aTodoOfHisOwnStaysASimplePage() = openApp(ANSWERS + ("tasks.get" to """{"task":${taskJson("t2", 2, "Compare the prices of three suppliers", "todo", null).replace("\"work\"", "\"personal\"")}}""")) {
        open()
        see("You · Personal todo")
        assertFalse(has("What Ada did"))
        picture("task-todo")
        check("a todo")
    }

    private fun TestPhone.open() {
        press("Tasks")
        see("More filters")
        if (!has("Compare the prices of three suppliers")) press("Finished")
        press("Compare the prices of three suppliers")
        see("Write to this task")
    }

    /** An agent's task starts in its chat, so here is only a box for himself. */
    @Test
    fun onlyATodoOfHisOwnIsAddedHere() = openApp(ANSWERS + ("tasks.create" to """{"task":${taskJson("t9", 9, "Call the printer", "todo", null).replace("\"work\"", "\"personal\"")}}""")) {
        press("Tasks")
        type("Add a todo for yourself", "Call the printer")
        press("Add todo")
        val made = sent("tasks.create")
        assertEquals("personal", made.word("kind"))
        assertFalse("assignee_agent_id" in made)
        see("Personal todo #9 created.")
        assertFalse(presses("New task"))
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
    fun aSlashOffersSkillsInTheBoxOfATask() = openApp(answered + withSkills.filterKeys { it in setOf("slash.catalog", "skills.list") } + mapOf(
        "slash.execute" to """{"kind":"dispatch_ready"}""", "tasks.comment" to "{}",
    )) {
        open()
        type("Write to this task", "for the housing /pri")
        see("Finds the cheapest")
        picture("task-skills")
        assertFalse(has("/model"))
        press("/prices")
        press("Send")
        assertEquals("/prices for the housing", sent("tasks.comment").word("body"))
    }

    @Test
    fun aSkillTheAssigneeCannotReachIsNotSent() = openApp(answered + withSkills.filterKeys { it == "skills.list" } + ("slash.catalog" to """{"entries":[]}""")) {
        open()
        type("Write to this task", "/prices for the housing")
        see("This assignee cannot reach the selected skill.")
        assertFalse(enabled("Send"))
    }
}
