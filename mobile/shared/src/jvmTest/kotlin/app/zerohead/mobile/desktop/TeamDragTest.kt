@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performMouseInput
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.agentJson
import app.zerohead.mobile.screens.word
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The owner's order of the team in the list of everybody. */
class TeamDragTest {
    private val team = ANSWERS + mapOf(
        "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":86"),
        "agents.arrange" to """{"agent_ids":[]}""",
        "agents.update" to """{"agent":${agentJson("a0", "Lea", "Runs the workshop", ""","team_id":"g1"""")}}""",
        "teams.list" to """{"teams":[{"id":"g1","name":"Design","parent_agent_id":"a3","created_at":1}]}""",
        "agents.list" to """{"agents":[${agentJson("a0", "Lea", "Runs the workshop")},${agentJson("a3", "Kit", "Tests")},
            ${agentJson("a1", "Ada", "Writes", ""","team_id":"g1"""")},${agentJson("a4", "Mo", "Draws", ""","team_id":"g1"""")}]}""",
    )

    /** The list once Mo stands over Ada, as the computer gives it after that. */
    private val moved = """{"agents":[${agentJson("a0", "Lea", "Runs the workshop")},${agentJson("a3", "Kit", "Tests")},
            ${agentJson("a4", "Mo", "Draws", ""","team_id":"g1"""")},${agentJson("a1", "Ada", "Writes", ""","team_id":"g1"""")}]}"""

    private fun TestPhone.row(name: String): Offset =
// The last one is in the list, and the first one in the bar.
        ui.onAllNodes(SemanticsMatcher("$name’s row") { node -> SemanticsActions.OnClick in node.config && node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.any { it.startsWith("$name,") } })
            .fetchSemanticsNodes().last().boundsInRoot.center

    private fun TestPhone.everybody() = press(labels().first { it.startsWith("Everybody,") })

    private fun TestPhone.carry(from: Offset, to: Offset, picture: String? = null) {
        ui.onAllNodes(isRoot()).onFirst().performMouseInput {
            moveTo(from); press(); moveTo(from + Offset(3f, 20f)); moveTo(from + (to - from) / 2f); moveTo(to - Offset(1f, 0f)); moveTo(to)
        }
        ui.waitForIdle()
        picture?.let { picture(it) }
        ui.onAllNodes(isRoot()).onFirst().performMouseInput { release() }
        ui.waitForIdle()
    }

    @Test
    fun aRowIsDraggedToAnotherPlace() = openDesk(team) {
        see("Lea,")
        everybody()
        computer.answers["agents.list"] = moved
        carry(row("Mo"), row("Ada") - Offset(0f, 12f), "desk-team-held")
        assertEquals("""["a0","a3","a4","a1"]""", sent("agents.arrange").getValue("agent_ids").toString())
        waitFor("the new order") { row("Mo").y < row("Ada").y }
        assertTrue(computer.params("bot_chats.open").isEmpty() && computer.params("agents.update").isEmpty(), "a drag is no press")
        // Back where it was is no change, and beside the list is nowhere.
        carry(row("Mo"), row("Mo") + Offset(8f, 6f))
        carry(row("Mo"), Offset(1200f, 300f))
        assertEquals(1, computer.params("agents.arrange").size)
    }

    /** Each section is another [app.zerohead.mobile.shell.Here], and the bar stays. */
    @Test
    fun itIsDraggedFromAnySection() = openDesk(team) {
        see("Lea,")
        press("Tasks")
        press("Library")
        everybody()
        carry(row("Mo"), row("Ada") - Offset(0f, 12f))
        assertEquals("""["a0","a3","a4","a1"]""", sent("agents.arrange").getValue("agent_ids").toString())
    }

    @Test
    fun anotherTeamIsAskedAbout() = openDesk(team) {
        see("Lea,")
        everybody()
        // Her threads belong to her, so "after Ada" is under them.
        carry(row("Lea"), row("Supplier prices"))
        see("Move Lea to Design?")
        see("Lea will report to Kit.")
        assertTrue(computer.params("agents.update").isEmpty())
        press("Move")
        assertEquals("g1", sent("agents.update").word("team_id"))
        assertEquals("""["a3","a1","a0","a4"]""", sent("agents.arrange").getValue("agent_ids").toString())
        gone("Move Lea to Design?")
    }

    @Test
    fun nobodyGoesIntoATeamUnderThemselves() = openDesk(team) {
        see("Lea,")
        everybody()
        carry(row("Kit"), row("Ada"))
        assertEquals(0, count("Move Kit to Design?"))
        // And out of one is asked about too.
        carry(row("Ada"), row("Lea") - Offset(0f, 12f))
        see("Take Ada out of the team?")
        press("Go back")
        assertTrue(computer.params("agents.update").isEmpty() && computer.params("agents.arrange").isEmpty())
    }

    @Test
    fun altAndAnArrowMoveTheOneWithTheFocus() = openDesk(team) { at ->
        see("Lea,")
        everybody()
        val row = ui.onAllNodes(hasContentDescription("Mo,", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus)).onLast().fetchSemanticsNode()
        main { assertTrue(row.config[SemanticsActions.RequestFocus].action!!()) }
        ui.waitForIdle()
        computer.answers["agents.list"] = moved
        key(at, Key.DirectionUp, alt = true)
        assertEquals("""["a0","a3","a4","a1"]""", sent("agents.arrange").getValue("agent_ids").toString())
        see("Mo is now 1 of 2.")
        // It is the first of its team now.
        key(at, Key.DirectionUp, alt = true)
        assertEquals(1, computer.params("agents.arrange").size)
    }

    @Test
    fun aComputerWithoutAnOrderHasNothingToDrag() = openDesk(team + ("connect.status" to ANSWERS.getValue("connect.status"))) {
        see("Lea,")
        everybody()
        carry(row("Mo"), row("Ada") - Offset(0f, 12f))
        assertTrue(computer.params("agents.arrange").isEmpty())
    }
}
