package app.zerohead.mobile.lib

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PlanWordsTest {
    private val names = PlanNames(
        agent = { if (it == "a1") "Ada" else null }, team = { if (it == "t1") "Print" else null },
        task = { if (it == "k1") "#14 Fix it" else null }, routine = { null }, connector = { "GitHub" }, project = { null },
    )

    private fun step(json: String) = planStep(Json.parseToJsonElement(json).jsonObject, names)
    private fun words(json: String) = assertNotNull(step(json), json).let { listOfNotNull(it.title, it.detail) }

    @Test
    fun aRoutineNamesEveryTimeOrCannotBeApproved() {
        val create = """{"op":"create_routine","name":"Check","schedule":{"kind":"daily","at":"09:00","also":["11:00","13:00"]},"prompt":"Check.","assignee_agent_id":"a1"}"""
        assertEquals("daily at 09:00, 11:00, 13:00 UTC · Ada", words(create).last())
        assertNull(step(create.replace("also", "later")))
        assertNull(step(create.replace("11:00", "09:15")))
    }

    @Test
    fun aRoutineShowsTheZoneItWillKeep() {
        assertEquals(listOf("Create routine Count", "daily at 09:00, 11:00, 13:00 Asia/Tokyo · Ada"),
            words("""{"op":"create_routine","name":"Count","time_zone":"Asia/Tokyo","schedule":{"kind":"daily","at":"09:00","also":["11:00","13:00"]},"prompt":"Count.","assignee_agent_id":"a1"}"""))
    }

    @Test
    fun eachStepSaysWhatItDoes() {
        assertEquals(listOf("Create team Ink", "inside Print · under Ada"), words("""{"op":"create_team","name":"Ink","parent_team_id":"t1","manager_agent_id":"a1"}"""))
        assertEquals(
            listOf("Hire agent Bo", "Tester · Codex · high effort · reports to Ada · starts paused"),
            words("""{"op":"create_agent","name":"Bo","role":"Tester","adapter":"codex","model":null,"effort":"high","manager_agent_id":"a1","team_id":null,"instructions":"Test.","paused":true}"""),
        )
        assertEquals(listOf("Update agent Ada", "model (empty) · resume · clear instructions"), words("""{"op":"update_agent","agent_id":"a1","patch":{"model":"","paused":false,"instructions":""}}"""))
        assertEquals(listOf("Create task: Sweep", "for team Print · urgent priority"), words("""{"op":"create_task","title":"Sweep","assignee_team_id":"t1","priority":"urgent"}"""))
        assertEquals(listOf("Update task #14 Fix it", "status In review · assign to Ada"), words("""{"op":"update_task","task_id":"k1","status":"in_review","assignee_agent_id":"a1"}"""))
        assertEquals(
            listOf("Create routine Count", "Mon, Fri at 09:00 UTC · Ada · notify each time"),
            words("""{"op":"create_routine","name":"Count","schedule":{"kind":"weekdays","days":["mon","fri"],"at":"09:00"},"prompt":"Count.","assignee_agent_id":"a1","notify":"each_time"}"""),
        )
        assertEquals(listOf("Pause routine r1"), words("""{"op":"toggle_routine","routine_id":"r1","paused":true}"""))
        assertEquals(listOf("Set Ada budget to $1,250/mo"), words("""{"op":"set_budget","scope":"agent","target_id":"a1","monthly_limit_cents":125000}"""))
        assertEquals(listOf("Set company budget to $0.05/mo"), words("""{"op":"set_budget","scope":"company","target_id":null,"monthly_limit_cents":5}"""))
        assertEquals(listOf("Disable tool close_issue on GitHub"), words("""{"op":"toggle_connector_tool","connector_id":"c","tool_name":"close_issue","disabled":true}"""))
        assertEquals(listOf("Enable granular connector access"), words("""{"op":"update_company_policy","field":"granular_connector_access","enabled":true}"""))
        val view = assertNotNull(step("""{"op":"save_lens","title":"Mine","description":null,"sections":[{"kind":"filtered_tasks","status":["todo"],"team_id":null,"limit":5},{"kind":"spend_comparison","days":7}]}"""))
        assertEquals(listOf("Up to 5 tasks · To do · All teams", "Compare agent spend over 7-day periods"), view.texts.map { it.value })
    }

    @Test
    fun whatIsNotUnderstoodIsNeverSaidInPart() {
        for (bad in listOf(
            """{"op":"move_company"}""", """{"name":"x"}""", """{"op":"create_team"}""",
            """{"op":"create_team","name":"Ink","budget":5}""", """{"op":"update_agent","agent_id":"a1","patch":{"trust":"trusted"}}""",
            """{"op":"update_company_policy","field":"other","enabled":true}""", """{"op":"set_budget","scope":"planet","monthly_limit_cents":1}""",
            """{"op":"create_routine","name":"C","schedule":{"kind":"moon"},"prompt":"p","assignee_agent_id":"a1"}""",
            """{"op":"save_lens","title":"M","sections":[{"kind":"chart"}]}""",
        )) assertNull(step(bad), bad)
    }

    @Test
    fun theResultCountsWhatWasMadeAskedAndFailed() {
        val steps = planResults(Json.parseToJsonElement("""{"action":"apply","result":{"steps":[
            {"index":0,"status":"succeeded","entity":{"kind":"team","id":"t"},"approval_id":null,"message":null},
            {"index":1,"status":"succeeded","entity":null,"approval_id":"p","message":null},
            {"index":2,"status":"failed","entity":null,"approval_id":null,"message":"No such agent."},{"index":3,"status":"skipped"}]}}""").jsonObject)
        assertEquals("Applied 1 change · 1 approval requested · 1 failed", planSummary(steps))
        assertEquals(listOf("Applied", "Approval requested", "Failed", "Skipped"), steps.map { it.word })
        assertEquals("No changes applied", planSummary(emptyList()))
        assertEquals(listOf("Ada no longer exists", "Print was updated"),
            planDrift(Json.parseToJsonElement("""{"entries":[{"entity":"Ada","missing":true},{"entity":"Print","missing":false}]}""").jsonObject))
    }
}
