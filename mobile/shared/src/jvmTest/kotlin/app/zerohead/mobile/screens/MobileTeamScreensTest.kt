package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals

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

    @Test fun teamSheet() = everyLook("team-sheet", answers) { team(); scrollTo("App"); press("App"); see("Sits under") }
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
