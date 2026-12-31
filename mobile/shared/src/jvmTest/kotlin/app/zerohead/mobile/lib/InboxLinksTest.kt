package app.zerohead.mobile.lib

import kotlin.test.*

class InboxLinksTest {
    private val agent = "01a26593-a2bb-76c1-a163-b9a4dd632a28"
    private val team = "01a25e26-15df-73c0-8dac-3032b140c834"
    private val task = "01a265a0-af07-72f1-bc17-20523ccb4713"
    private val names = mapOf(agent to "Marketing Lead", team to "Zerohead Staff", task to "#49")

    @Test
    fun keepPathsUrlsCodeAndUnknownNames() {
        for (line in listOf("[View](https://example.com/runs/$task?fields=id,status)", "worktrees/$task", "teams/$team/skills/deploy.md",
            "Delete customer (550e8400-e29b-41d4-a716-446655440000)", "````markdown\n```json\n{\"id\": \"$team\"}\n~~~\n```\n````")) {
            assertEquals(line, cleanInboxWords(line, names))
        }
        assertEquals("($team)", cleanInboxWords("($team)", names, fallback = true))
        assertEquals("Assign \\[Authorize\\]\\(https\\://example.com\\) \\*ops\\*",
            cleanInboxWords("Assign `$agent`", mapOf(agent to "[Authorize](https://example.com) *ops*")))
    }

    @Test
    fun replaceKnownNamesAndRemoveOnlyRedundantIds() {
        assertEquals("- **Agent:** Marketing Lead in **Zerohead Staff**.",
            cleanInboxWords("- **Agent:** Marketing Lead (`$agent`) in **Zerohead Staff** (`$team`).", names))
        assertEquals("- **Task #49** (parent `#48`) assigned to Marketing Lead.",
            cleanInboxWords("- **Task #49** (`$task`, parent `#48`) assigned to `$agent`.", names))
        assertEquals("Done and.", cleanInboxWords("Done (team $team) and (id: `$task`).", emptyMap()))
        assertEquals("Lead (CEO (formerly))", cleanInboxWords("Lead (CEO (formerly), $team)", names))
        assertTrue(inboxMatches("  review task from ada  ", "Review task $task from Ada", "", null))
        assertFalse(inboxMatches(task, "Task $task", "", null))
    }
}
