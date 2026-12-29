package app.zerohead.mobile.screens

import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnowledgeActionsTest {
    @Test
    fun firstCompanyTemplatePreviewsBeforeImport() = openApp(ANSWERS + mapOf(
        "companies.list" to """{"companies":[]}""",
        "templates.list" to """{"templates":[{"id":"studio","name":"Print studio","description":"A small workshop","team_count":0,"agent_count":0,"routine_count":0,"memory_page_count":1}]}""",
        "companies.import_preview" to """{"preview":{"company_name":"Print studio","teams":[],"agents":[],"routines":[],"budgets":[],"memory_page_count":1},"agents":[],"connected_harnesses":[],"warnings":[]}""",
        "companies.import" to """{"company":{"id":"c1","name":"Paper club"}}""",
    )) {
        see("Start with one bot")
        press("Use a template")
        see("Print studio")
        picture("knowledge-first-template")
        press("Print studio")
        see("All imported agents and routines start paused")
        val preview = sent("companies.import_preview")
        assertEquals("studio", preview.getValue("source").jsonObject.word("template_id"))
        type("Company name", "Paper club")
        press("Create from template")
        val imported = sent("companies.import")
        assertEquals("Paper club", imported.word("name"))
        assertTrue(imported["source"]?.jsonObject?.containsKey("path") == false)
    }

    @Test
    fun operatorShowsPlanBeforeApplyingSelectedSteps() = openApp(ANSWERS + mapOf(
        "routines.list" to """{"routines":[]}""",
        "operator.config_get" to """{"config":{"enabled":true,"adapter":"pi","model":"openrouter/vendor/model"}}""",
        "operator.ask" to """{"session_id":"s1","turn_id":"t1"}""",
        "operator.apply_plan" to """{"block":{"id":"p1","kind":"action_proposal","status":"resolved","payload":{},"resolution":{"action":"apply","result":{"steps":[{"index":0,"status":"succeeded","entity":{"kind":"team","id":"new"},"approval_id":null,"message":null}]}}},"drifted":false}""",
    )) {
        press("Search workspace")
        press("Ask / Plan")
        type("Ask or plan with operator", "Plan a new team")
        press("Ask")
        assertEquals("Plan a new team", sent("operator.ask").word("prompt"))
        computer.event("operator.completed", """{"company_id":"c2","session_id":"s1","turn_id":"t1","text":"Wrong company","blocks":[]}""")
        computer.event("operator.completed", """{"company_id":"c1","session_id":"s1","turn_id":"t1","text":"I drafted a plan.","blocks":[{
            "id":"p1","kind":"action_proposal","status":"active","payload":{"title":"Set up the print team",
              "operations":[{"op":"create_team","name":"Print team","parent_team_id":null,"manager_agent_id":null}]}
        }]}""")
        see("Set up the print team")
        assertTrue(!has("Wrong company"))
        picture("knowledge-operator-plan")
        see("Create team Print team")
        press("Apply 1 change")
        assertEquals("p1", sent("operator.apply_plan").word("plan_id"))
        see("Applied 1 change")
    }

    @Test
    fun aStepThatThisAppDoesNotKnowCanOnlyBeDismissed() = openApp(ANSWERS + mapOf(
        "routines.list" to """{"routines":[]}""",
        "operator.config_get" to """{"config":{"enabled":true,"adapter":"pi","model":"openrouter/vendor/model"}}""",
        "operator.ask" to """{"session_id":"s1","turn_id":"t1"}""",
    )) {
        press("Search workspace")
        press("Ask / Plan")
        type("Ask or plan with operator", "Plan it")
        press("Ask")
        val _ = sent("operator.ask")
        computer.event("operator.completed", """{"company_id":"c1","session_id":"s1","turn_id":"t1","text":"","blocks":[{
            "id":"p1","kind":"action_proposal","status":"active","payload":{"title":"Move the shop",
              "operations":[{"op":"create_team","name":"Print team"},{"op":"move_company","address":"Harbour 4"}]}
        }]}""")
        see("Update zerohead to answer this.")
        assertTrue(has("Harbour 4"))
        assertTrue(!has("Apply 2 changes"))
        press("Dismiss plan")
        see("Proposal dismissed")
    }
}
