package app.zerohead.mobile.lib

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The words of a plan, against those of `web/src/components/ui-blocks/format.ts`. */
class ProposalsTest {
    private val names = ProposalNames(
        mapOf("a1" to "Ada"), mapOf("g1" to "Design"), mapOf("t1" to "#1 Order the parts"), mapOf("r1" to "Morning report"), mapOf("x1" to "GitHub"), mapOf("p1" to "Website"),
    )
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun said(text: String) = describeStep(json(text), names)

    private val steps = mapOf(
        """{"op":"create_team","name":"Print","parent_team_id":"g1","manager_agent_id":"a1"}""" to ProposedStep("Create team Print", "inside Design · under Ada"),
        """{"op":"create_agent","name":"Bo","role":"Buyer","adapter":"claude_code","model":"","effort":"high","manager_agent_id":"a1","team_id":"g1","instructions":"Buy paper.","paused":true}""" to
            ProposedStep("Hire agent Bo", "Buyer · Claude Code · model (empty) · high effort · team Design · reports to Ada · starts paused", listOf(ProposedText("Instructions", "Buy paper."))),
        """{"op":"update_agent","agent_id":"a1","patch":{"name":"Eve","role":"","team_id":"g1","paused":false,"instructions":""}}""" to
            ProposedStep("Update agent Ada", "rename to Eve · role (empty) · team Design · resume · clear instructions", listOf(ProposedText("Instructions", "", clears = true))),
        """{"op":"create_task","title":"Call the printer","description":"At noon.","assignee_agent_id":"a1","assignee_team_id":null,"project_id":"p1","priority":"high"}""" to
            ProposedStep("Create task: Call the printer", "for Ada · project Website · high priority", listOf(ProposedText("Description", "At noon."))),
        """{"op":"update_task","task_id":"t1","status":"todo","assignee_agent_id":null,"assignee_team_id":"g1"}""" to ProposedStep("Update task #1 Order the parts", "status To do · assign to team Design"),
        """{"op":"create_routine","name":"Report","schedule":{"kind":"weekdays","days":["mon","fri"],"at":"09:00"},"prompt":"Write it.","assignee_agent_id":"a1","notify":"never"}""" to
            ProposedStep("Create routine Report", "Mon, Fri at 09:00 UTC · Ada · no routine notifications", listOf(ProposedText("Routine prompt", "Write it."))),
        """{"op":"toggle_routine","routine_id":"r1","paused":true}""" to ProposedStep("Pause routine Morning report"),
        """{"op":"set_budget","scope":"agent","target_id":"a1","monthly_limit_cents":123450}""" to ProposedStep("Set Ada budget to $1,234.50/mo"),
        """{"op":"toggle_connector_tool","connector_id":"x1","tool_name":"push","disabled":false}""" to ProposedStep("Enable tool push on GitHub"),
        """{"op":"update_company_policy","field":"agents_edit_own_instructions","enabled":false}""" to ProposedStep("Disable agents editing their own instructions"),
        """{"op":"save_lens","title":"Mine","description":null,"sections":[{"kind":"filtered_tasks","status":["todo"],"team_id":null,"limit":5},{"kind":"spend_comparison","days":7}]}""" to
            ProposedStep("Save view “Mine”", null, listOf(ProposedText("Section 1", "Up to 5 tasks · To do · All teams"), ProposedText("Section 2", "Compare agent spend over 7-day periods"))),
    )

    @Test
    fun everyStepIsSaidInWords() {
        for ((step, words) in steps) assertEquals(words, said(step), step)
        assertEquals("Update task task t9", said("""{"op":"update_task","task_id":"t9"}""")?.summary)
        assertEquals("$1,000,000/mo", centsAMonth(100_000_000))
    }

    /** It is about to be approved, so a sentence never leaves something out. */
    @Test
    fun aStepWithSomethingUnknownIsNotPutIntoWords() {
        for (step in steps.keys) assertNull(said(step.replaceFirst("{", """{"new_field":"x",""")), step)
        assertNotNull(said("""{"op":"toggle_routine","routine_id":"r1","paused":true,"new_field":null}"""), "nothing is in it")
        for (step in listOf(
            """{"op":"fire_everybody"}""", """{}""",
            """{"op":"update_agent","agent_id":"a1","patch":{"env":{"A":"b"}}}""",
            """{"op":"create_routine","name":"R","schedule":{"kind":"daily","at":"09:00","zone":"Mars"},"prompt":"p","assignee_agent_id":"a1","notify":null}""",
            """{"op":"create_routine","name":"R","schedule":{"kind":"hourly"},"prompt":"p","assignee_agent_id":"a1","notify":null}""",
            """{"op":"save_lens","title":"V","description":null,"sections":[{"kind":"map"}]}""",
            """{"op":"set_budget","scope":"planet","target_id":null,"monthly_limit_cents":1}""", """{"op":"set_budget","scope":"company","target_id":null,"monthly_limit_cents":"a lot"}""",
            """{"op":"update_company_policy","field":"pay_everybody","enabled":true}""", """{"op":"toggle_routine","routine_id":"r1"}""",
        )) assertNull(said(step), step)
    }

    @Test
    fun whatBecameOfAPlan() {
        val result = json("""{"steps":[{"index":0,"status":"succeeded","approval_id":null},{"index":1,"status":"succeeded","approval_id":"p9"},{"index":2,"status":"failed","message":"No such team."},{"index":3,"status":"skipped","message":" "}]}""")
        assertEquals("Applied 1 change · 1 approval requested · 1 failed", planResult(result))
        assertEquals(listOf("Step 3: No such team."), planMessages(result))
        assertEquals("No changes applied", planResult(null))
        assertEquals(listOf("Agent Ada was updated", "Team Print no longer exists"), planDrift(json("""{"entries":[{"entity":"Agent Ada","missing":false},{"entity":"Team Print","missing":true}]}""")))
    }
}
