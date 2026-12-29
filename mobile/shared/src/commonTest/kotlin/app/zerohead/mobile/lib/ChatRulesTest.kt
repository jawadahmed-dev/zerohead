package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.BotLivePart
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.model.BotThread
import app.zerohead.mobile.model.Team
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatRulesTest {
    @Test
    fun liveUsesBytesAndRecoversWithoutRepeatingWords() {
        val live = ChatLiveText()
        assertTrue(live.append(BotLivePart("é🙂", 6, false)))
        assertFalse(live.append(BotLivePart("!", 10, false)))
        assertEquals(6L, live.offset)
        assertTrue(live.append(BotLivePart(" oui", 10, false)))
        assertTrue(live.append(BotLivePart(" oui", 10, false)))
        assertEquals("é🙂 oui", live.text)
    }

    @Test
    fun sortsByPriorityThenMostRecent() {
        val bot = BotRow("a", "Ada", state = "idle")
        val others = listOf(bot, bot.copy(agentId = "b", state = "archived", lead = true),
            bot.copy(agentId = "c", pinned = true), bot.copy(agentId = "d", lead = true))
        assertEquals(listOf("d", "c", "a", "b"), orderedBots(others).map { it.agentId })
        val threads = listOf(BotThread("done", "Done", "done", unread = 1),
            BotThread("older", "Needs you", "needs", lastAt = 1), BotThread("newer", "Failed", "failed", lastAt = 2))
        assertEquals(listOf("newer", "older", "done"), orderedThreads(threads).map { it.taskId })
        assertEquals("Done, new", threadWord(threads.first()))
    }

    @Test
    fun movesAnInlineSkillWithoutDroppingAdjacentText() {
        val text = "Compare /pri these prices"
        val token = checkNotNull(slashToken(text, 12))
        assertTrue(token.inline)
        assertEquals("/prices Compare these prices" to 16, insertSlash(text, token, "prices"))
    }

    @Test
    fun dictatesIntoTheSelection() {
        assertEquals("Hello Ada, welcome." to 9, insertDictation("Hello XX, welcome.", 6, 8, " Ada "))
    }

    @Test
    fun mediaLimitsAndFileNamesFollowTheWeb() {
        assertEquals("image", mediaKind("photo.PNG", "application/octet-stream", 10 * MIB))
        assertEquals("audio", mediaKind("sound", "audio/mp4", 25 * MIB))
        assertEquals("video", mediaKind("clip.mov", "", 50 * MIB))
        for (ext in listOf("txt", "md", "markdown", "xlsx", "csv", "pdf")) {
            assertEquals("document", mediaKind("file.$ext", "", 25 * MIB, documents = true))
        }
        assertFailsWith<IllegalArgumentException> { mediaKind("report.pdf", "application/pdf", 25 * MIB + 1, documents = true) }
        assertEquals("report.exe.pdf", fileName("report.exe", "application/pdf"))
        assertEquals("Markdown", documentLabel("text/markdown"))
        assertFailsWith<IllegalArgumentException> { mediaKind("photo.svg", "image/png", 42) }
        assertFailsWith<IllegalArgumentException> { mediaKind("photo.png", "image/png", 10 * MIB + 1) }
        assertEquals("_some_file.jpg", fileName("../some/file", "image/jpeg"))
    }

    private val people = listOf(
        Agent("ada", "Ada"), Agent("bo", "Bo", teamId = "design"), Agent("cy", "Cy", teamId = "web"), Agent("dee", "Dee"), Agent("eve", "Eve", teamId = "design"),
        Agent("fay", "Fay", teamId = "design"), Agent("gus", "Gus", independent = true),
    )
    private val design = Team("design", "Design", createdAt = 1)
    private val web = Team("web", "Web", parentTeamId = "design", createdAt = 2)

    /** The later in the list, the newer what was said. */
    private val rows = people.mapIndexed { at, agent -> BotRow(agent.id, agent.name, state = "idle", lastAt = at.toLong(), lead = agent.id == "dee", pinned = agent.id == "fay") }

    private fun sections(teams: List<Team>, arranged: Boolean = true, bots: List<BotRow> = rows) =
        botSections(bots, people, teams, arranged).map { part -> part.title to part.bots.joinToString(" ") { it.name } }

    @Test
    fun theTeamTabShowsWhereATeamBegins() {
        assertEquals(listOf(null to "Dee Fay Ada Gus", "Design" to "Bo Eve", "Design › Web" to "Cy"), sections(listOf(design, web)))
        assertEquals(listOf(null to "Dee Fay Gus Ada", "Design" to "Eve Bo", "Design › Web" to "Cy"), sections(listOf(design, web), arranged = false))
    }

    @Test
    fun oneTeamOrNoneHasNoName() {
        assertEquals(listOf<Pair<String?, String>>(null to "Dee Fay Ada Cy Gus Bo Eve"), sections(listOf(design)))
        assertEquals(listOf<Pair<String?, String>>(null to "Dee Fay Ada Bo Cy Eve Gus"), sections(emptyList()))
        assertEquals(listOf<Pair<String?, String>>(null to "Dee Fay Gus Eve Cy Bo Ada"), sections(emptyList(), arranged = false))
    }

    @Test
    fun archivedOnesComeLastAndWhoIsNotKnownYetIsNotLost() {
        val more = rows.map { if (it.name == "Bo") it.copy(state = "archived") else it } + BotRow("new", "New", state = "idle")
        assertEquals(listOf(null to "Dee Fay Ada Gus New", "Design" to "Eve", "Design › Web" to "Cy", "Archived" to "Bo"), sections(listOf(design, web), bots = more))
    }
}
