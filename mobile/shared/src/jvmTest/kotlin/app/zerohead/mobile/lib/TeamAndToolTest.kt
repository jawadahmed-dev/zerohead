package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import kotlin.test.*

class TeamAndToolTest {
    @Test
    fun theTeamCountsEachAgentOnceAndPutsNeedsFirst() {
        assertEquals("No agents yet.", teamHeading(emptyList(), emptyMap()).before)
        val agents = listOf(Agent("a", "Ada"), Agent("b", "Bo"), Agent("c", "Cy", status = "paused"))
        val lines = mapOf("a" to AgentLine("Waiting", needsYou = true), "b" to AgentLine("Working", ring = Ring.WORKING))
        assertEquals(HomeSentence("", "One agent", " needs you.", "Three agents in all, one working, one paused."), teamHeading(agents, lines))
        assertEquals("One agent is at work.", teamHeading(agents, lines - "a").before)
        assertEquals("Three agents are quiet.", teamHeading(agents, emptyMap()).before)
        assertEquals(listOf("twelve", "13"), listOf(12, 13).map(::countWord))
    }

    @Test
    fun aReportingLoopDoesNotLoseAnybodyOrIncludeAnIndependentAgent() {
        val agents = listOf(Agent("a", "Ada", reportsTo = "b"), Agent("b", "Bo", reportsTo = "a"),
            Agent("c", "Cy", independent = true), Agent("d", "Dee", reportsTo = "missing"))
        assertEquals(setOf("a", "b"), agentSubtree(agents, "a"))
        val rows = teamOutline(agents, emptyList()).filterIsInstance<OutlineRow.OfAgent>()
        assertEquals(listOf("d", "a", "b"), rows.map { it.agent.id })
        assertEquals(0, rows.first().depth)
    }

    @Test
    fun aModelHasOnlyItsOwnEffortLevels() {
        assertEquals("Antigravity", adapterLabel("antigravity"))
        assertTrue(isAgentTool("antigravity"))
        val models = fallbackModels("antigravity").associateBy { it.id }
        assertEquals("Gemini 4 Neon", models.values.single { it.isDefault }.label)
        val efforts = listOf("low", "medium", "high", "xhigh")
        for (model in listOf("gemini-4-neon", "gemini-4-hydrogen")) assertEquals(efforts, models.getValue(model).effortLevels)
        assertEquals(efforts.dropLast(1), models.getValue("gemini-4-carbon").effortLevels)
        assertEquals("Claude Opus 5.5", models.getValue("claude-opus-5-5").label)
        assertEquals("Claude Sonnet 5.5", models.getValue("claude-sonnet-5-5").label)
        assertEquals("Extra high", effortLabels["xhigh"])
        assertTrue(fallbackModels("a_later_tool").isEmpty())
        assertEquals("a_later_tool", adapterLabel("a_later_tool"))
    }
}
