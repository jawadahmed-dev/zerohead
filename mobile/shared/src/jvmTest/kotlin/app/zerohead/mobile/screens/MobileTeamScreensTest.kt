package app.zerohead.mobile.screens

import kotlin.test.Test
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class MobileTeamScreensTest {
    private val ada = agentJson("a1", "Ada", "Writes and answers", ""","instructions":"Read company memory before you plan.","trust":"trusted"""")
        .replace("\"adapter_config\":{}", """"adapter_config":{"model":"opus","effort":"high","env":{"PRESENT":{"set":true}}}""")
    private val team = """{"id":"team1","name":"App","parent_agent_id":"a1"}"""
    private val answers = ANSWERS + mapOf(
        "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":86"),
        "agents.get" to """{"agent":$ada}""",
        "agents.update" to """{"agent":$ada}""",
        "agents.create" to """{"agent":${agentJson("a4", "Jo", "Checks the morning inbox")}}""",
        "teams.list" to """{"teams":[$team]}""",
        "teams.create" to """{"team":$team}""",
        "teams.update" to """{"team":$team}""",
        "teams.delete" to "{}",
        "routines.list" to """{"routines":[]}""",
        "companies.settings" to """{"settings":{"default_workspace_mode":"worktree","granular_connector_access":false}}""",
        "bot_files.get" to """{"agent_id":"a1","revision":3,"company_read":false,"files":[{"path":"memory.md","approved":"Note the new suppliers.","state":"saved"}]}""",
        "connectors.grants" to """{"grants":[]}""",
        "connectors.calls" to """{"calls":[]}""",
        "harness.models" to """{"catalogs":[{"harness":"claude_code","source":"discovered","models":[
            {"id":"opus","label":"Claude Opus","description":"For complex work and deep reasoning","effort_levels":["low","high"],"is_default":true,"secondary":false},
            {"id":"sonnet","label":"Claude Sonnet","effort_levels":["low","high"],"is_default":false,"secondary":false},
            {"id":"haiku-legacy","label":"Older Haiku","is_default":false,"secondary":true}
        ]}]}""",
    )

    private fun TestPhone.team() {
        see("need you")
        press("Team, 1 with something new")
        press("More about the team")
        press("Teams and settings")
        see("New agent")
    }

    /** Both files together were too long, so the second one came without its text. */
    private fun long(more: String) = """{"agent_id":"a1","revision":7,"company_read":false,"files":[{"path":"memory.md","approved":"Be kind.","state":"changed","review_id":"v1","observed_hash":"h1"$more}]}"""
    private val longText = List(350) { "Rule ${it + 1}." }.joinToString("\\n")

    @Test
    fun aLongFileIsReadToItsEndBeforeItIsUsed() = openApp(answers + mapOf("bot_files.get" to long(""","shortened":true"""), "bot_files.resolve" to long(""))) {
        agent()
        scrollTo("Look at memory.md")
        computer.answers["bot_files.get"] = long(""","observed":"$longText"""")
        press("Look at memory.md")
        see("Part 1 of 2")
        assertEquals("memory.md", computer.params("bot_files.get").last().word("path"))
        assertFalse(enabled("Use it"))
        picture("agent-file-long")
        press("Go on reading")
        see("Part 2 of 2")
        see("Rule 350.")
        ui.mainClock.advanceTimeBy(1_000)
        ui.waitForIdle()
        assertFalse(enabled("Use it"), "the end is not on the screen yet")
        ui.onNode(hasText("This is the end.")).performScrollTo()
        waitFor("the end to count") { enabled("Use it") }
        picture("agent-file-end")
        press("Use it")
        val sent = sent("bot_files.resolve")
        assertEquals(listOf("v1", "h1", "7", "use"), listOf("review_id", "observed_hash", "expected_revision", "decision").map { sent.word(it) })
    }

    @Test
    fun anOldComputerThatSendsOnlyAPartGetsNoYes() = openApp(answers + mapOf("bot_files.get" to long(""","shortened":true"""), "bot_files.resolve" to long(""))) {
        agent()
        scrollTo("Look at memory.md")
        press("Look at memory.md")
        see("too old to send all of this text")
        assertFalse(has("Use it"))
        press("Put it back")
        assertEquals("restore", sent("bot_files.resolve").word("decision"))
    }

    private fun TestPhone.agent() {
        team()
        scrollTo("Ada")
        press("Ada")
        see("Talk to Ada")
    }

    private fun TestPhone.role() {
        team()
        press("New agent")
        see("What should it do?")
    }

    private fun TestPhone.fillRole() {
        role()
        type("Name", "Jo")
        type("What it does", "Checks the morning inbox")
        press("Next")
        see("Which tool runs it?")
    }

    @Test fun teamOutline() = everyLook("team-outline", answers) { team(); see("The owner. Approvals and budgets end with you.") }
    @Test fun teamRearranged() = everyLook("team-rearrange", answers) { team(); press("Rearrange"); see("Move Ada up") }

    @Test
    fun theOwnersOrderIsSentWhole() = openApp(answers + ("agents.arrange" to """{"agent_ids":[]}""")) {
        team()
        press("Rearrange")
        press("Move Kit up")
        assertEquals("""["a1","a3","a2"]""", sent("agents.arrange").getValue("agent_ids").toString())
    }

    @Test fun teamSheet() = everyLook("team-sheet", answers) { team(); scrollTo("App", exact = true); press("App"); see("Sits under") }
    @Test fun newTeam() = everyLook("team-new", answers) { team(); press("New team"); see("Its people report to the agent it sits under.") }
    @Test fun agentDetail() = everyLook("agent-detail", answers) { agent() }
    @Test fun newAgentRole() = everyLook("agent-new-role", answers) { role() }
    @Test fun newAgentTool() = everyLook("agent-new-tool", answers) { fillRole() }
    @Test fun newAgentManager() = everyLook("agent-new-manager", answers) { fillRole(); press("Next"); see("Who does it report to?") }
    @Test fun modelPicker() = everyLook("agent-model", answers) { agent(); scrollTo("Model"); press("Model"); see("Select model") }

    @Test
    fun changingNameDoesNotSendOtherSettings() = openApp(answers) {
        agent()
        scrollTo("Instructions and settings")
        press("Name")
        type("Name", "Ada Lee")
        press("Save")
        val patch = sent("agents.update")
        assertEquals(setOf("company_id", "agent_id", "name"), patch.keys)
        assertEquals("Ada Lee", patch.word("name"))
    }

    @Test
    fun createsAgentOnceAndShowsMeet() = openApp(answers) {
        fillRole()
        press("Next")
        see("Who does it report to?")
        press("Create")
        see("Meet Jo")
        val request = sent("agents.create")
        assertEquals("Jo", request.word("name"))
        assertEquals("true", request.word("introduce"))
        assertEquals("a1", request.word("reports_to"))
        picture("agent-meet")
    }
}
