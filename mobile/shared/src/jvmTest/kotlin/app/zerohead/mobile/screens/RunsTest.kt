package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals

class RunsTest {
    private val run = """{"id":"r1","agent_id":"a1","task_id":"t2","status":"running","started_at":${NOW - 6000},"created_at":${NOW - 6000}}"""
    private val answers = ANSWERS + mapOf(
        "runs.list" to """{"runs":[$run]}""",
        "runs.get" to """{"run":$run}""",
        "runs.log" to """{"entries":[{"seq":1,"at":$NOW,"event":{"type":"tool_call","name":"Bash","summary":"cargo test"}}]}""",
        "runs.cancel" to "{}",
        "attachments.list" to """{"attachments":[]}""",
    )

    private fun TestPhone.runs() {
        press("Tasks")
        scrollTo("Runs")
        press("Runs")
        see("Running the tests.")
    }

    @Test
    fun runningListInEveryLook() = everyLook("runs-list", answers) { runs() }

    @Test
    fun liveFramesAppendOnlyToTheCurrentCompanyRun() = openApp(answers) {
        runs()
        press("Ada on Compare the prices of three suppliers")
        see("Running the tests.")
        scrollTo("Raw log")
        press("Raw log")
        val before = computer.params("runs.log").size
        computer.event("run.event", """{"run_id":"r1","entry":{"seq":2,"at":$NOW,"event":{"type":"tool_result","name":"Bash","ok":true,"summary":"Foreign result"}}}""", company = "c2")
        computer.event("run.event", """{"run_id":"r1","entry":{"seq":2,"at":$NOW,"event":{"type":"tool_result","name":"Bash","ok":true,"summary":"Tests passed"}}}""")
        see("Tests passed")
        assertEquals(before, computer.params("runs.log").size)
        kotlin.test.assertFalse(has("Foreign result"))
    }

    @Test
    fun rawLogAndCancel() = openApp(answers) {
        runs()
        press("Ada on Compare the prices of three suppliers")
        see("Running the tests.")
        scrollTo("Raw log")
        press("Raw log")
        scrollTo("cargo test")
        picture("run-raw-log")
        scrollTo("Stop")
        press("Stop")
        see("Stop Ada’s run?")
        press("Stop the run")
        assertEquals("r1", sent("runs.cancel").word("run_id"))
    }
}
