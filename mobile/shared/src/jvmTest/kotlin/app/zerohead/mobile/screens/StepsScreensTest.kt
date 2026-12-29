package app.zerohead.mobile.screens

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class StepsScreensTest {
    private val occasion = """{"id":"o1","title":"Evening post — 9 Dec 2026","state":"stopped","position":0,"why":"It was paused.","steps":[
        {"agent_id":"a1","instructions":"Write a post.","state":"done","task_id":"t2","task_number":2,"task_status":"done"},
        {"agent_id":"a2","instructions":"Check it.","state":"waiting"}],"can_go_on":true,"needs_agent":false,"started_at":1,"updated_at":1}"""

    private fun routine(extra: String) =
        """{"id":"rt1","title":"Evening post","instructions":"Write a post.","agent_id":"a1","schedule":{"kind":"daily","at":"18:00"},"time_zone":"UTC","paused":false,"notify":"each_time"$extra}"""

    private fun answers(extra: String = ""","steps":[{"agent_id":"a2","instructions":"Check it."}],"last_occasion":$occasion""", level: Int = 89) = ANSWERS + mapOf(
        "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":$level"),
        "routines.list" to """{"routines":[${routine(extra)}]}""",
        "routines.create" to """{"routine":${routine(extra)}}""",
        "routines.update" to """{"routine":${routine(extra)}}""",
        "steps.of_task" to """{"occasion":$occasion}""",
        "steps.go_on" to """{"occasion":$occasion}""",
    )

    private fun TestPhone.routines() {
        see("need you")
        press("More")
        press("Routines")
        see("Evening post")
    }

    @Test
    fun theRoutine() = everyLook("steps-routine", answers()) { routines(); press("Evening post"); see("Then Bo: Check it.") }

    @Test
    fun newOnesAreMovedAndSentInOrder() = openApp(answers()) {
        routines()
        press("New routine")
        type("Title", "Evening post")
        press("Add a step")
        type("What step 2 should do", "Publish it.")
        press("Add a step")
        type("What step 3 should do", " Check it. ")
        press("Move step 3 up")
        press("Create")
        val steps = sent("routines.create").getValue("steps").jsonArray
        assertEquals(listOf("Check it.", "Publish it."), steps.map { it.jsonObject.word("instructions") })
    }

    @Test
    fun goOnIsSentOnce() = openApp(answers()) {
        routines()
        press("Evening post")
        scrollTo("Go on")
        see("Stopped at step 1 of 2. It was paused.")
        press("Go on")
        assertEquals("o1", sent("steps.go_on").word("occasion_id"))
        assertEquals(1, computer.params("steps.go_on").size)
        assertFalse("agent_id" in sent("steps.go_on"))
    }

    @Test
    fun anOlderComputerShowsNone() = openApp(answers("", 85)) {
        routines()
        press("Evening post")
        see("Run now")
        assertFalse(has("What follows"))
    }
}
