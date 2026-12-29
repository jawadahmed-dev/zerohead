package app.zerohead.mobile.lib

import app.zerohead.mobile.model.*
import kotlin.test.*

class WorkHistoryTest {
    @Test
    fun onlyAWholeProjectPrefixIsRemovedAndATimeNeverRoundsToZero() {
        assertEquals("/a.rs", shortStoryPath(" /w/site//a.rs ", "/w/site//"))
        assertEquals("/w/site-two/a.rs", shortStoryPath("/w/site-two/a.rs", "/w/site"))
        assertEquals("/a/b/c.rs", shortStoryPath("/a/b/c.rs"))
        for (path in listOf("/a/b/c/d.rs", "C:/a/b/c/d.rs")) assertEquals("b/c/d.rs", shortStoryPath(path))
        assertEquals("a/b/c/d/e.rs", shortStoryPath("a/b/c/d/e.rs"))
        assertEquals(listOf("1 s", "59 s", "1 min", "59 min", "1 h", "2 h", "1 h 1 min"),
            listOf(0, 59, 60, 59 * 60, 60 * 60, 120 * 60, 61 * 60).map { spanWords(0, it * 1_000L) })
    }

    private val task = Task("t", 49, "Formal teams", "Set up a team per product.", "todo")
    private val run = Run("run-1", "agent-1", "t", "succeeded", createdAt = 60_000, startedAt = 60_000, finishedAt = 180_000, resultText = "Two teams made.")

    @Test
    fun aCommentStaysWithTheRunThatWroteIt() {
        val comments = listOf(TaskComment("1", "user", "And the logout too.", 90_000), TaskComment("2", "agent:agent-1", "Login fixed.", 100_000))
        val rounds = taskRounds(task, comments, emptyList(), listOf(run)) { "CEO" }
        assertEquals(listOf("Set up a team per product.", "And the logout too."), rounds.map { it.request })
        assertEquals(RoundAnswer("Login fixed.", "CEO", 100_000), roundAnswer(rounds.first(), emptyMap()) { "CEO" })
        assertNull(roundAnswer(rounds.last(), emptyMap()) { "CEO" })
        assertEquals("2 min", spanWords(60_000, 180_000))
    }

    @Test
    fun aDecisionOpensARoundAndConsecutiveRequestsShareOne() {
        val decision = Approval("ap1", "plan", "Run the database migration.", status = "approved", createdAt = 120_000, decidedAt = 300_000)
        val comments = listOf(TaskComment("1", "user", "Also the logout.", 1), TaskComment("2", "system", "Run failed: error", 2))
        val rounds = taskRounds(task, comments, listOf(decision), listOf(run)) { "CEO" }
        assertEquals("Set up a team per product.\n\nAlso the logout.", rounds.first().request)
        assertTrue(rounds.first().comments.isEmpty())
        assertEquals(RoundAnswer("Two teams made.", "CEO", 180_000), roundAnswer(rounds.first(), emptyMap()) { "CEO" })
        assertEquals("You approved: Run the database migration", rounds.last().request)
        assertNull(rounds.last().asker)
        val system = taskRounds(task.copy(description = " ", createdBy = "system"), emptyList(), emptyList(), emptyList()) { "CEO" }.single()
        assertEquals("Formal teams", system.request)
        assertNull(system.asker)
        assertNull(needsFromYou("Fixed.\n\n- One\n- Two"))
        assertEquals(listOf("First"), needsFromYou("### To do\n1) First")?.asks)
    }

    @Test
    fun theWholeSubtreeMayCloseTogetherButNotOverAnOutsideBlocker() {
        val child = task.copy(id = "child", parentTaskId = task.id, blockedBy = listOf("t"))
        val grandchild = task.copy(id = "grandchild", parentTaskId = child.id, blockedBy = listOf("outside"))
        val outside = task.copy(id = "outside")
        val all = listOf(task, child, grandchild, outside, child.copy(id = "chat", kind = "chat"))
        assertEquals(setOf("child", "grandchild"), taskDescendants(all, "t"))
        assertNull(taskCompletionBlocker(all, task, false))
        assertEquals(grandchild to outside, taskCompletionBlocker(all, task, true))
        for (end in listOf("done", "cancelled")) assertNull(taskCompletionBlocker(all - outside + outside.copy(status = end), task, true))
        assertTrue(TaskFilters(title = " #49 ", hierarchy = "top").matches(task))
        assertFalse(TaskFilters(owner = "unassigned").matches(task.copy(assigneeTeamId = "design")))
        assertTrue(TaskFilters(owner = "personal").matches(task.copy(kind = "personal")))
        assertFalse(TaskFilters().matches(task.copy(kind = "chat")))
    }

    @Test
    fun nestedTeamsCountTheirOwnPeopleAndAskTheNearestManager() {
        val ada = Agent("a", "Ada")
        val bo = Agent("b", "Bo", teamId = "front")
        val cy = Agent("c", "Cy", teamId = "dev")
        val people = listOf(ada, bo, cy)
        val front = Team("front", "Frontend", parentTeamId = "dev")
        val teams = listOf(front, Team("dev", "Developers", parentAgentId = "a"))
        assertEquals("Developers › Frontend", teamPath(front, teams))
        assertEquals(listOf(bo, cy), teamPeople("dev", people, teams))
        assertEquals(listOf(0, 1, 2, 2, 3), teamOutline(people, teams).map { it.depth })
        val given = task.copy(assigneeTeamId = front.id, askedAgentId = "a")
        assertTrue(teamTasksWaiting(listOf(given), people, teams).isEmpty())
        assertEquals("Ada", handoffs(listOf(given), people, teams).single().routing)
        assertEquals(given, teamTasksWaiting(listOf(given), listOf(ada.copy(status = "paused")), teams).single().task)
        assertNull(agentAboveTeam("front", listOf(front, Team("dev", "Developers", parentTeamId = "front"))))
    }
}
