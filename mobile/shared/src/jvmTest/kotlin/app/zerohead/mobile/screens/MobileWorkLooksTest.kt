package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals

class MobileWorkLooksTest {
    @Test
    fun taskDetail() = everyLook("task-detail") {
        press("Tasks")
        scrollTo("Compare the prices of three suppliers")
        press("Compare the prices of three suppliers")
        scrollTo("Nordic is cheapest")
    }

    @Test
    fun approvalDetail() = everyLook("approval-detail") {
        press("More")
        press("Inbox")
        scrollTo("Send the order to the supplier")
        press("Send the order to the supplier")
        scrollTo("Please send 30 housings to our workshop.")
    }

    @Test
    fun openApprovalLinkMarksTheInboxItemReadOnce() = openApp {
        press("More")
        press("Inbox")
        scrollTo("Open approval")
        press("Open approval")
        assertEquals("i1", sent("inbox.mark_read").word("item_id"))
        see("Please send 30 housings to our workshop.")
    }

    @Test
    fun aBotFileSuggestionKeepsTheReviewedRevision() = openApp(ANSWERS + mapOf(
        "inbox.list" to """{"items":[{"id":"file-inbox","kind":"bot_file","title":"Ada suggested a change to its notes","agent_id":"a1","bot_file_path":"memory.md","created_at":$NOW}],"unread_count":1,"needs_count":1}""",
        "bot_files.get" to """{"agent_id":"a1","revision":4,"company_read":false,"files":[{"path":"memory.md","approved":"Saved notes.","state":"waiting","proposal":{"review_id":"proposal-1","message":"Keep the latest preference.","text":"New notes.","created_at":$NOW}}]}""",
        "bot_files.resolve" to """{"agent_id":"a1","revision":5,"company_read":false,"files":[]}""",
    )) {
        press("More")
        press("Inbox")
        scrollTo("Ada suggested a change to its notes")
        press("Ada suggested a change to its notes")
        scrollTo("New notes.")
        press("Use it")
        val result = sent("bot_files.resolve")
        assertEquals("proposal-1", result.word("review_id"))
        assertEquals("4", result.word("expected_revision"))
        assertEquals("use", result.word("decision"))
    }

    @Test
    fun taskForm() = everyLook("new-task-form") {
        press("Tasks")
        type("New task", "Print the labels")
        press("Add details")
        see("Create task")
    }

    @Test
    fun runDetail() = everyLook("run-detail", ANSWERS + mapOf(
        "runs.get" to """{"run":{"id":"r1","agent_id":"a1","task_id":"t2","status":"succeeded","started_at":${NOW - 6000},"finished_at":$NOW,"created_at":${NOW - 6000},"result_text":"Nordic is cheapest.", "cost_e7":3500000}}""",
        "runs.log" to """{"entries":[{"seq":1,"at":$NOW,"event":{"type":"text","text":"I will check shipping."}}]}""",
        "attachments.list" to """{"attachments":[]}""",
    )) {
        press("More")
        press("Runs")
        scrollTo("Ada on Compare the prices of three suppliers")
        press("Ada on Compare the prices of three suppliers")
        scrollTo("Nordic is cheapest.")
    }
}
