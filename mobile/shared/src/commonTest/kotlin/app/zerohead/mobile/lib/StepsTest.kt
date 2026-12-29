package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.NextStep
import app.zerohead.mobile.model.Occasion
import app.zerohead.mobile.model.OccasionStep
import kotlin.test.*

/** The same cases as `web/src/lib/steps.test.ts`. */
class StepsTest {
    private val agents = listOf(Agent(id = "Ada", name = "Ada"), Agent(id = "Bo", name = "Bo"), Agent(id = "Cy", name = "Cy", trust = "low"))
    private fun step(agent: String, what: String = "Check it.") = NextStep(agent, what)

    @Test
    fun saysWhatIsMissing() {
        assertNull(stepsProblem(emptyList(), "Ada", agents))
        assertNull(stepsProblem(listOf(step("Bo")), "Ada", agents))
        assertEquals("Choose who does step 2.", stepsProblem(listOf(step("")), "Ada", agents))
        assertEquals("Say what step 3 should do.", stepsProblem(listOf(step("Bo"), step("Ada", " ")), "Ada", agents))
        assertNull(stepsProblem(listOf(step("Bo", "\uD83D\uDC4D".repeat(4_000))), "Ada", agents))
        assertNotNull(stepsProblem(listOf(step("Bo", "x".repeat(4_001))), "Ada", agents))
    }

    @Test
    fun neverHandsLowTrustWordsToAnother() {
        assertTrue("Cy has low trust" in stepsProblem(listOf(step("Bo")), "Cy", agents).orEmpty())
        assertTrue("Cy has low trust" in stepsProblem(listOf(step("Cy"), step("Bo")), "Ada", agents).orEmpty())
        assertNull(stepsProblem(listOf(step("Cy"), step("Cy")), "Ada", agents))
    }

    @Test
    fun movesByOneAndStopsAtTheEnds() {
        val steps = listOf(step("Ada"), step("Bo"), step("Cy"))
        assertEquals(listOf("Bo", "Ada", "Cy"), moveStep(steps, 1, -1).map { it.agentId })
        assertEquals(steps, moveStep(steps, 0, -1))
        assertEquals(steps, moveStep(steps, 2, 1))
    }

    @Test
    fun tellsHowFarItCame() {
        val occasion = Occasion("o1", "Post", "open", listOf(
            OccasionStep("Ada", state = "done"), OccasionStep("Bo", state = "open", taskStatus = "in_progress"), OccasionStep("Cy", state = "waiting"),
        ), position = 1)
        assertEquals("At step 2 of 3.", occasionWords(occasion))
        assertEquals("All 3 steps are done.", occasionWords(occasion.copy(state = "done")))
        assertEquals("Stopped at step 2 of 3. Its task was cancelled.", occasionWords(occasion.copy(state = "stopped", why = "Its task was cancelled.")))
        assertEquals(listOf("Done", "In progress", "Not started"), occasion.steps.map(::stepStateWords))
    }
}
