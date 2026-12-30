package app.zerohead.mobile.lib

import app.zerohead.mobile.model.*
import app.zerohead.mobile.screens.approvals.canApprove
import kotlinx.serialization.json.*
import kotlin.test.*

class DecisionRulesTest {
    private val request = Approval("ap1", "tracker_write", "Send", status = "pending", createdAt = 1)
    private fun tracker(action: String) = request.copy(details = """{
        "integration_id":"i", "integration_name":"Eng", "kind":"linear", "task_id":"t", "task_number":1,
        "external_id":"x", "external_key":"ENG-1", "external_url":"https://linear.app/x", "actor":"user", "action":$action
    }""")

    @Test
    fun trackerApprovalKeepsTheExactWordsAndNeedsAKnownAction() {
        val comment = tracker("""{"type":"post_comment","body":"All **done**.","comment_id":"c"}""")
        val update = tracker("""{"type":"update_status","from_status":"todo","to_status":"done","external_state_id":"s","external_state_name":"Done"}""")
        assertEquals("All **done**.", trackerWrite(comment)?.action?.body)
        assertEquals("Post comment to Linear ENG-1: “All **done**.”", trackerWriteLine(assertNotNull(trackerWrite(comment))))
        assertEquals("Update Linear ENG-1 status (To do → Done, external: Done).", trackerWriteLine(assertNotNull(trackerWrite(update))))
        assertTrue(canApprove(comment, null) && canApprove(update, null))
        assertNull(trackerWrite(comment.copy(kind = "plan")))
        for (bad in listOf(request.copy(details = "Please post it."), tracker("""{"type":"post_comment","comment_id":"c"}"""),
            tracker("""{"type":"new_action"}"""), update.copy(details = update.details.replace("todo", "new_state")),
            comment.copy(details = comment.details.replace("linear", "unknown")))) assertFalse(canApprove(bad, null))
        assertEquals("Approved. Check the task for delivery status.", decidedWords(true, comment.copy(status = "approved"), "Ada", false))
    }

    @Test
    fun aDecisionSaysWhatTheComputerActuallyDid() {
        val hire = request.copy(kind = "hire_agent", hire = buildJsonObject { put("name", "Bo"); put("title", "Writer"); put("adapter", "codex") })
        assertEquals("Wants to hire Bo, Writer, on Codex.", requestLine(hire, "Ada", null))
        assertEquals("Not hired. Nothing was made. Ada will run again once.", decidedWords(true, hire.copy(status = "rejected"), "Ada", false))
        assertContains(decidedWords(true, hire.copy(status = "approved"), "Ada", true), "paused: resume it to start its introduction")
        val delete = request.copy(kind = "delete_agent", delete = DeleteRequest("Bo"), status = "rejected", reason = "Bo moved.")
        assertEquals("Bo moved. Nothing was deleted. Ada will run again once.", decidedWords(true, delete, "Ada", false))
        val outside = request.copy(kind = "external_action", external = ExternalAction("github", "GitHub", "create_issue", "{}"))
        assertEquals("Calls create_issue on GitHub.", externalLine(outside))
        val chain = ApprovalHandoff(listOf(ApprovalAsker("Ada"), ApprovalAsker("Cora")), 41, "Check the prices.", "Google Drive")
        assertEquals("Bo, for Ada, who works for Cora. Task 41, Check the prices. Goes to Google Drive.",
            requestLine(outside.copy(handoff = chain), "Bo", null))
    }

    @Test
    fun aRequestWithSomethingUnknownCannotBeApproved() {
        fun read(more: String) = app.zerohead.mobile.data.readApproval(Json.parseToJsonElement(
            """{"id":"ap1","kind":"deploy","title":"Ship it","details":"Tonight.","agent_id":"a","run_id":"r","task_id":null,"status":"pending","blocked_task":false,"created_at":1,"updated_at":1$more}""").jsonObject)
        // An agent gives its request any name, and all of it is in the title and the details.
        assertTrue(canApprove(read(""), null))
        assertTrue(canApprove(read(""","payment":null"""), null))
        assertEquals(setOf("payment"), read(""","payment":{"amount":9}""").unknown)
        assertFalse(canApprove(read(""","payment":{"amount":9}"""), null))
        assertFalse(canApprove(read("").copy(runId = ""), null))
        assertTrue(canApprove(read("").copy(kind = "automation_change"), null))
        assertFalse(canApprove(read("").copy(kind = "automation_change", details = ""), null))
        val details = "Proposed\nCheck · Ada\nEvery day at 09:00, 11:00, 13:00 (UTC)\nLook.\n\nBefore\nNone"
        val check = read("").copy(kind = "automation_change", details = details)
        assertEquals("Check · Ada · Every day at 09:00, 11:00, 13:00 (UTC).", requestLine(check, "Ada", null))
        val several = read(""","routine_times":"Every day at 09:00, 11:00, 13:00"""").copy(kind = "automation_change", details = details)
        assertTrue(canApprove(several, null))
        assertEquals("Every day at 09:00, 11:00, 13:00 (UTC)", requestLine(several, "Ada", null))
        assertFalse(canApprove(several.copy(details = details.replace(", 13:00", "")), null))
        assertFalse(canApprove(read(""","later":["15:00"]""").copy(kind = "automation_change", details = details), null))
    }

    private fun asked(kind: String, inside: String) = app.zerohead.mobile.data.readApproval(Json.parseToJsonElement(
        """{"id":"ap1","kind":"$kind","title":"Please","details":"","agent_id":"a","run_id":"r","status":"pending","created_at":1,$inside}""").jsonObject)

    @Test
    fun aHireShowsWhatItHasNoWordsForAndNeedsAllOfItsOwn() {
        val whole = """"name":"Bo","title":"Tester","adapter":"codex","instructions":"Test.","reason":"Work.""""
        fun lines(more: String) = hireLines(assertNotNull(asked("hire_agent", """"hire":{$whole$more}""").hire)) { null }.toMap()
        assertTrue(canApprove(asked("hire_agent", """"hire":{$whole}"""), null))
        // Shown as it was sent, also deep inside.
        val shift = asked("hire_agent", """"hire":{$whole,"shift":{"from":"22:00","days":["mon","tue"]}}""")
        assertEquals("from: 22:00\ndays: mon, tue", hireLines(assertNotNull(shift.hire)) { null }.toMap()["Shift"])
        assertTrue(canApprove(shift, null))
        assertEquals("Codex (gpt), region: far away", lines(""","fallback_chain":[{"adapter":"codex","model":"gpt","region":"far away"}]""")["Fallback"])
        assertEquals("nobody's", lines(""","trust":"nobody's"""")["Memory trust"])
        assertEquals("other", lines(""","model":"gpt","adapter_config":{"model":"other"}""")["Model"])
        assertTrue("KEY=1" in lines(""","adapter_config":{"env":"KEY=1"}""").values)
        assertEquals("everything", lines(""","adapter_config":"everything"""")["Adapter config"])
        assertEquals("p9", lines(""","project_ids":["p1"],"default_project_id":"p9"""")["Default project"])
        for (missing in listOf("name", "title", "adapter", "instructions", "reason")) {
            assertFalse(canApprove(asked("hire_agent", """"hire":{${whole.replace("\"$missing\"", "\"was_$missing\"")}}"""), null), missing)
        }
        assertFalse(canApprove(asked("hire_agent", """"hire":{$whole},"payment":9"""), null))
    }

    @Test
    fun aDeleteWithSomethingUnknownInsideHasNoApprove() {
        assertTrue(canApprove(asked("delete_agent", """"delete":{"agent_id":"a2","name":"Bo","title":"Tester"}"""), null))
        assertTrue(canApprove(asked("delete_agent", """"delete":{"agent_id":"a2","name":"Bo","title":"Tester","and":null}"""), null))
        val more = asked("delete_agent", """"delete":{"agent_id":"a2","name":"Bo","title":"Tester","and":["a3","a4"]}""")
        assertEquals(setOf("delete.and"), more.unknown)
        assertFalse(canApprove(more, null))
    }

    @Test
    fun anOutsideCallSaysWhetherItStillCounts() {
        val call = request.copy(kind = "external_action", external = ExternalAction("github", "GitHub", "create_issue", "{}"))
        fun said(status: String, used: Long? = null, until: Long? = null) =
            externalStanding(call.copy(status = status, external = call.external?.copy(usedAt = used, expiresAt = until)), 100)
        assertEquals("Waiting for your decision. Nothing has been called.", said("pending"))
        assertEquals("Expired. It was not used in time, so it authorises nothing.", said("approved", until = 100))
        assertEquals("No longer usable: it was used, or the connector changed or was removed.", said("approved", used = 5, until = 100))
        assertContains(assertNotNull(said("approved", until = 101)), "once. Good until ")
        assertEquals("Rejected. Nothing was called.", said("rejected"))
        assertNull(externalStanding(request, 100))
        assertEquals("notes/2026/a.md", sourceNote("notes/2026/a.md"))
        for (bad in listOf(null, "people/a.md", "notes/../a.md", "notes/.a.md", "notes//a.md", "notes/a.txt", "notes/a:b.md")) assertNull(sourceNote(bad), bad)
    }

    @Test
    fun aHireSaysEverySettingAndKeepsSecretsToTheirNames() {
        val hire = Json.parseToJsonElement("""{"name":"Bo","title":"Tester","adapter":"claude_code","model":"opus","heartbeat_interval_s":1800,"trust":"low",
            "project_ids":["p1","p2"],"default_project_id":"p1","fallback_mode":"custom","fallback_chain":[{"adapter":"codex","model":"gpt","provider":null,"effort":"high"}],
            "workspace_mode":"worktree","adapter_config":{"permission_mode":"plan","env":{"KEY":{"set":true}},"new_setting":3},"shift":"night","instructions":"Test.","reason":"Why."}""").jsonObject
        val lines = hireLines(hire) { if (it == "p1") "Shop" else null }.toMap()
        assertEquals("Claude Code, model opus", lines["Tool"])
        assertEquals("Shop (default), p2", lines["Projects"])
        assertEquals("Every 30 min", lines["Wakes"])
        assertEquals("Codex (gpt · high)", lines["Fallback"])
        assertEquals("KEY", lines["Environment"])
        assertEquals("plan", lines["Permission mode"])
        assertEquals("3", lines["New setting"])
        assertEquals("night", lines["Shift"])
    }

    private val item = InboxItem("act-1", "action_needed", "Start local Postgres", agentId = "a", createdAt = 1)

    @Test
    fun anApprovalCountsOnceAndOnlyAnOpenQuestionNeedsAnAnswer() {
        val approval = request.copy(agentId = "a")
        val spike = item.copy(kind = "spend_anomaly")
        val done = item.copy(doneAt = 2)
        assertTrue(item.needsYou && !item.toRead && item.copy(readAt = 2).needsYou)
        assertFalse(done.needsYou || done.toRead || spike.needsYou)
        assertTrue(spike.toRead)
        assertEquals("Spend spike", inboxKind(spike.kind))
        val input = AgentsStateInput(listOf(Agent("a", "Ada")), approvals = listOf(approval, approval.copy(id = "2", status = "approved")),
            inbox = listOf(done, spike, item, item.copy(kind = "approval", approvalId = approval.id)))
        val result = computeAgentsState(input)
        assertEquals(AgentsState.NEEDS, result.state)
        assertEquals(setOf("asked:act-1", "approval:ap1"), result.needs.map { it.key }.toSet())
        assertEquals(mapOf("a" to 2), needsByAgent(result.needs + Need.FailedRun(Run("r", "a", status = "failed", createdAt = 1))))
        assertEquals("New reason", inboxKind("new_reason"))
        assertEquals("new_tool", adapterLabel("new_tool"))
        assertEquals("new_kind", approvalKind("new_kind"))
        assertEquals("new_clock", scheduleWords(RoutineSchedule("new_clock")))
    }

    @Test
    fun onlyOpenQuestionsAboutTheTwoAgentFilesCount() {
        val file = item.copy(kind = "bot_file", botFilePath = SOUL_FILE)
        fun question(title: String) = assertNotNull(fileQuestion(file.copy(title = title)))
        val changed = question("Ada's instructions were changed outside zerohead")
        val suggested = question("Ada suggested a change to its instructions")
        assertEquals(FileQuestionKind.DELETED, question("Ada's instructions were deleted outside zerohead").kind)
        assertEquals(FileQuestionKind.UNUSABLE, question("Ada's instructions file cannot be read").kind)
        assertEquals("Ada's soul.md was changed outside zerohead.", "Ada" + questionWords(listOf(changed)))
        assertEquals("Nothing changes until you say so.", untilDecided("Ada", listOf(suggested)))
        assertEquals("soul.md waits for you", fileLineWords(listOf(changed, suggested)))
        assertEquals("Its files wait for you", fileLineWords(listOf(changed, suggested.copy(path = NOTES_FILE))))
        for (other in listOf(file.copy(doneAt = 1), file.copy(kind = "note"), file.copy(botFilePath = "notes/a.md"))) assertNull(fileQuestion(other))
    }
}
