package app.zerohead.mobile.screens

import kotlin.test.Test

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
        press("Inbox, 2 unread")
        scrollTo("Send the order to the supplier")
        press("Send the order to the supplier")
        scrollTo("Please send 30 housings to our workshop.")
    }

    @Test
    fun taskForm() = everyLook("new-task-form") {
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
        press("Tasks")
        scrollTo("Runs")
        press("Runs")
        scrollTo("Ada on Compare the prices of three suppliers")
        press("Ada on Compare the prices of three suppliers")
        scrollTo("Nordic is cheapest.")
    }
}
