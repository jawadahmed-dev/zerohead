package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.AgentHold
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.Attachment
import app.zerohead.mobile.model.Project
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.TaskComment
import app.zerohead.mobile.model.TaskFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TaskTalkTest {
    private val task = Task("t", 4, "Compare prices", "Look at shipping too.", "in_review", assigneeAgentId = "ada", createdAt = 1_000)
    private fun run(id: String, from: Long, to: Long?, text: String? = null, agent: String = "ada", status: String = if (to == null) "running" else "succeeded") =
        Run(id, agent, "t", status, resultText = text, createdAt = from, startedAt = from, finishedAt = to)
    private fun wrote(id: String, at: Long, body: String, by: String = "user") = TaskComment(id, by, body, at)
    private fun keys(comments: List<TaskComment> = emptyList(), runs: List<Run> = emptyList(), approvals: List<Approval> = emptyList(), files: List<TaskFile> = emptyList()) =
        taskTalk(task, comments, approvals, runs, files, emptyList()).map { it.key }

    @Test
    fun everythingStandsInTheOrderOfTime() {
        val said = listOf(wrote("m1", 5_000, "And with shipping?"), wrote("m2", 9_000, "Thanks"))
        val done = listOf(run("r2", 5_500, 8_000, "Alpine then."), run("r1", 1_500, 4_000, "Nordic is cheapest."))
        assertEquals(listOf("asked", "answer/r1", "did/r1", "comment/m1", "answer/r2", "did/r2", "comment/m2"), keys(said, done))
    }

    @Test
    fun whatHeWritesWhileItWorksStandsBeforeTheAnswerOfThatRun() =
        assertEquals(listOf("asked", "comment/m1", "answer/r1", "did/r1", "answer/r2", "did/r2"),
            keys(listOf(wrote("m1", 3_000, "Quickly")), listOf(run("r1", 1_500, 4_000, "One."), run("r2", 4_100, 5_000, "Two."))))

    @Test
    fun severalRunsWithNothingSaidBetweenThemAreOneLine() {
        val parts = taskTalk(task, emptyList(), emptyList(), listOf(run("r1", 1_500, 2_000), run("r2", 2_500, 4_000, "Done."), run("r3", 4_500, 5_000, "Checked.", agent = "bo")), emptyList(), emptyList())
        assertEquals(listOf("asked", "answer/r2", "did/r1", "answer/r3", "did/r3"), parts.map { it.key })
        assertEquals(listOf("r1", "r2"), parts.filterIsInstance<Did>().first().runs.map { it.id })
    }

    @Test
    fun aCommentThatSaysTheAnswerIsNotSaidTwice() {
        val answer = run("r1", 1_500, 4_000, "Nordic is\ncheapest.")
        assertEquals(listOf("asked", "comment/m1", "did/r1"), keys(listOf(wrote("m1", 3_900, "Nordic is cheapest.", "agent:ada")), listOf(answer)))
        // One that only says how far it is does not hide the answer.
        assertEquals(listOf("asked", "comment/m1", "answer/r1", "did/r1"), keys(listOf(wrote("m1", 2_000, "I am on it.", "agent:ada")), listOf(answer)))
    }

    @Test
    fun aRunThatFailedSaysItselfAndNotAsAComment() {
        val failed = run("r1", 1_500, 4_000, "no credit", status = "failed").copy(error = "no credit")
        assertEquals(listOf("asked", "ended/r1", "did/r1"), keys(listOf(wrote("m1", 4_000, "Run failed: no credit", "system")), listOf(failed)))
    }

    @Test
    fun filesStandWithWhatTheyCameWith() {
        fun file(id: String, run: String? = null, comment: String? = null, at: Long = 1_000) = TaskFile(Attachment(id, id), run, comment, at)
        val parts = taskTalk(task, listOf(wrote("m1", 6_000, "See this")), emptyList(), listOf(run("r1", 1_500, 4_000, "Here."), run("r2", 6_500, null)),
            listOf(file("brief"), file("chart", run = "r1", at = 3_000), file("photo", comment = "m1", at = 6_000), file("later", at = 9_000), file("half", run = "r2", at = 7_000)), emptyList())
        fun of(key: String) = when (val part = parts.first { it.key == key }) {
            is Said -> part.files.map { it.id }
            is Shown -> part.files.map { it.id }
            else -> emptyList()
        }
        assertEquals(listOf("brief"), of("asked"))
        assertEquals(listOf("chart"), of("answer/r1"))
        assertEquals(listOf("photo"), of("comment/m1"))
        assertEquals(listOf("asked", "answer/r1", "did/r1", "comment/m1", "file/half", "file/later"), parts.map { it.key })
    }

    @Test
    fun aDecisionIsPartOfItAndBeginsNewWork() {
        val yes = Approval("p", "risky_step", "Send the order.", status = "approved", createdAt = 4_000, decidedAt = 5_000)
        assertEquals(listOf("asked", "answer/r1", "did/r1", "decided/p", "answer/r2", "did/r2"),
            keys(runs = listOf(run("r1", 1_500, 4_000, "May I?"), run("r2", 5_100, 6_000, "Sent.")), approvals = listOf(yes)))
        assertEquals(5_000, lastSpoken(task, emptyList(), listOf(yes)))
        assertEquals(1_000, lastSpoken(task, emptyList(), listOf(yes.copy(status = "pending", decidedAt = null))))
    }

    @Test
    fun aPartStandsWhereItWasHandedOn() {
        val part = Task("p", 5, "Write the text", status = "in_progress", assigneeAgentId = "milo", createdAt = 2_000, createdBy = "agent:ada", parentTaskId = "t")
        assertEquals(listOf("asked", "part/p", "answer/r1", "did/r1"), taskTalk(task, emptyList(), emptyList(), listOf(run("r1", 1_500, 4_000, "Handed on.")), emptyList(), emptyList(), handed = listOf(part)).map { it.key })
        val names = mapOf("ada" to "Ada", "milo" to "Milo")
        assertEquals("Ada gave Milo", handedWords(part, "Milo", names::getValue))
        assertEquals("You added a part", handedWords(part.copy(createdBy = "user"), null, names::getValue))
        assertEquals("1 of 2 done", partsWords(listOf(part, part.copy(status = "done"))))
        assertNull(partsWords(emptyList()))
    }

    @Test
    fun theWayUpGoesThroughEveryLevelAndEnds() {
        val top = Task("a", 1, "Website", status = "todo")
        val middle = Task("b", 2, "Launch page", status = "todo", parentTaskId = "a")
        val part = Task("c", 3, "Text", status = "todo", parentTaskId = "b")
        assertEquals(listOf("b", "a"), partOf(part, listOf(part, middle, top)).map { it.id })
        assertEquals(emptyList(), partOf(part.copy(parentTaskId = "gone"), listOf(part, top)))
        // Two that name each other.
        assertEquals(listOf("b"), partOf(part, listOf(part, middle.copy(parentTaskId = "c"))).map { it.id })
    }

    private val ada = Agent("ada", "Ada", adapter = "claude_code")
    private fun wait(task: Task = this.task.copy(status = "todo"), agent: Agent? = ada, runs: List<Run> = emptyList(), spoken: Long = 5_000, team: String? = null, project: Project? = null,
        unconnected: Boolean = false, elsewhere: Boolean = false, now: Long = 6_000) = taskWait(task, spoken, runs, agent, team, project, unconnected, false, elsewhere, now)

    @Test
    fun nobodyIsWaitedForWhileSomebodyWorksOrHasAnswered() {
        assertNull(wait(runs = listOf(run("r1", 1_500, null))))
        assertNull(wait(runs = listOf(run("r1", 5_100, 5_900, "Yes."))))
        assertNull(wait(task.copy(kind = "personal", status = "todo")))
        assertNotNull(wait(runs = listOf(run("r1", 1_500, 4_000, "Before."))))
    }

    @Test
    fun itSaysWhyNobodyStarts() {
        assertEquals("Ada starts in a moment.", wait()?.hold?.words)
        assertEquals("Ada has not started yet. It is tried again by itself.", wait(now = 200_000)?.hold?.words)
        assertEquals("Ada works on something else. It starts on this after that.", wait(elsewhere = true)?.hold?.words)
        assertEquals(TaskPress.REOPEN, wait(task.copy(status = "done"))?.press)
        assertEquals("This task is cancelled, so nobody starts on it.", wait(task.copy(status = "cancelled"))?.hold?.words)
        assertEquals(TaskPress.GIVE, wait(agent = null)?.press)
        assertEquals("Given to Design. The agent above it picks who does this.", wait(agent = null, team = "Design")?.hold?.words)
        assertEquals("Ada is archived, so nobody starts on this.", wait(agent = ada.copy(archivedAt = 1))?.hold?.words)
        assertEquals(Way.RESUME, wait(agent = ada.copy(status = "paused"))?.hold?.way)
        assertEquals("Choose the folder of Shop in Projects.", wait(project = Project("p", "Shop"))?.hold?.words)
        assertEquals(Way.TOOLS, wait(unconnected = true)?.hold?.way)
        assertEquals(HoldPlace.SPENDING, wait(agent = ada.copy(holds = listOf(AgentHold("budget_reached", scope = "agent"))))?.note?.place)
    }
}
