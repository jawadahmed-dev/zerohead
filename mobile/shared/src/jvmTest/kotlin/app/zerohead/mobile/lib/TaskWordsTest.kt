package app.zerohead.mobile.lib

import app.zerohead.mobile.model.*
import kotlinx.serialization.json.*
import kotlin.test.*

class TaskWordsTest {
    private fun task(id: String, status: String = "todo", blockedBy: List<String> = emptyList()) =
        Task(id, 1, "Task $id", status = status, blockedBy = blockedBy, assigneeAgentId = "a")
    private fun comment(body: String, by: String = "agent:a", at: Long = 1) = TaskComment("c$at", by, body, at)
    private fun run(status: String = "succeeded", cost: Long? = null, text: String? = null, from: Long = 0, to: Long = 60_000) =
        Run("r$from", "a", status = status, costE7 = cost, resultText = text, startedAt = from, finishedAt = to, createdAt = from)

    @Test
    fun aPullRequestComesFirstAndEachAddressOnce() {
        val said = RunLogEntry(1, 5, buildJsonObject { put("type", "text"); put("text", "Opened https://github.com/acme/shop/pull/93, see (https://shop.example/a_(b)).") })
        val links = taskLinks(
            listOf(comment("**https://github.com/acme/shop/pull/93**", at = 2), comment("https://mine.example", "user", 9), comment("https://a.example/${"x".repeat(60)}/", at = 7)),
            listOf(listOf(said)), listOf(run(text = "Done: https://git.example/team/sub/shop/-/merge_requests/4.")),
            listOf(TaskLink("https://docs.example/plan", "The plan", false, 3), TaskLink("https://user:pw@bad.example", "No", false, 3)),
        )
        assertEquals(listOf("team/sub/shop #4", "acme/shop #93"), links.filter { it.pullRequest }.map { it.label })
        assertEquals("https://github.com/acme/shop/pull/93" to 5L, links.first { it.label == "acme/shop #93" }.let { it.url to it.at })
        assertEquals(listOf("a.example/" + "x".repeat(37) + "…", "shop.example/a_(b)", "The plan"), links.filterNot { it.pullRequest }.map { it.label })
        assertEquals("https://shop.example/a_(b)", links[3].url)
        assertTrue(links.none { "mine" in it.url || "bad" in it.url })
    }

    @Test
    fun onlyOpenTasksWaitAndAMissingBlockerIsNotCalledResolved() {
        val all = listOf(task("a"), task("b", blockedBy = listOf("a")), task("c", "done", listOf("a")), task("d"))
        assertEquals(listOf("b"), unblockedBy(all[0], all).map { it.id })
        assertEquals(emptyList(), unblockedBy(all[0].copy(status = "done"), all))
        assertEquals("Unblocks 1 task", unblocksWords(1))
        assertEquals("Unblocks 2 tasks", unblocksWords(2))
        assertEquals("Subtasks · 1 of 2 done", subtasksWords(listOf(task("a"), task("b", "done"))))
        assertEquals("Subtasks · 2 open", subtasksWords(listOf(task("a"), task("b"))))
        assertEquals("Subtasks · All closed", subtasksWords(listOf(task("a", "cancelled"))))
        assertEquals("Blocked by · All resolved", blockersWords(listOf(task("a", "done")), 0))
        assertEquals("Blocked by · 1 open", blockersWords(listOf(task("a", "done")), 1))
    }

    @Test
    fun aRoundSaysWhoHowLongAndNeverZeroForNoPrice() {
        fun round(vararg runs: Run) = TaskRound(0, null, "Go", runs.toList(), emptyList())
        fun words(round: TaskRound) = roundWords(round, { "Ada" }, 90_000)
        assertEquals("No run", words(round()))
        assertEquals("Ada · 1 min · $1.96", words(round(run(cost = 19_600_000))))
        assertEquals("Ada · 2 min · $1.96+", words(round(run(cost = 19_600_000), run(from = 60_000, to = 120_000))))
        assertEquals("Ada · 1 min · cost unknown", words(round(run())))
        assertEquals("Ada · working", words(round(run("running"))))
        assertEquals("Ada · starting", words(round(run("queued"))))
        assertEquals("Ada · starting", words(round(run("timed_out").copy(continues = true))))
    }

    @Test
    fun aRequestShowsItsCommandAndOneSentenceOfWhy() {
        val plain = Approval("p", "plan", "Clean up", "The **old** builds fill the disk. More words.\n```sh\nrm -r build\n```\nand\n```\nls\n```", status = "pending", createdAt = 1)
        val ask = requestAsk(plain)
        assertEquals("The old builds fill the disk.", ask.reason)
        assertEquals("rm -r build", ask.command)
        assertEquals(1, ask.more)
        assertEquals("The agent gave no details.", requestAsk(plain.copy(details = " ")).reason)
        val call = requestAsk(plain.copy(kind = "external_action", external = ExternalAction("g", "GitHub", "create_issue", """{"a":1}""")))
        assertEquals("It calls create_issue on GitHub.", call.reason)
        assertEquals("""{"a":1}""", call.command)
    }

    @Test
    fun theBoxSaysWhatSendingDoes() {
        val ada = Agent("a", "Ada")
        val open = task("a")
        assertEquals("Sending wakes Ada, which starts a run.", commentHint(open, ada))
        assertEquals("Ada is paused. Sending saves your message until it is resumed.", commentHint(open, ada.copy(status = "paused")))
        assertEquals("Ada is archived. Sending adds a note without waking it.", commentHint(open, ada.copy(archivedAt = 1)))
        assertEquals("Ada was deleted. Sending adds a note without waking it.", commentHint(open.copy(status = "done"), ada.copy(archivedAt = 1, deletedAt = 2)))
        assertEquals("This task is cancelled. Sending adds a note without waking Ada.", commentHint(open.copy(status = "cancelled"), ada))
        assertNull(commentHint(open.copy(kind = "personal"), null))
        assertEquals("b", askedForBy(open.copy(createdBy = "agent:b")))
        assertNull(askedForBy(open.copy(createdBy = "agent:a")))
        assertNull(askedForBy(open))
    }

    @Test
    fun theWordsOfABoxMakeATitleAndTheRest() {
        assertEquals("Print the labels" to "Forty of them.", taskFrom("  Print the labels\n\nForty of them. "))
        assertEquals("Print the labels" to "", taskFrom("Print the labels"))
        assertEquals("" to "", taskFrom("  "))
        val long = "Print " + "many ".repeat(40) + "labels"
        val (title, what) = taskFrom(long)
        assertTrue(title.length <= 120 && title.endsWith("many…"), title)
        assertEquals(long, what)
    }
}
