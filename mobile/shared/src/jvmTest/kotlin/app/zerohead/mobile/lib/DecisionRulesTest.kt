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
