package app.zerohead.mobile.desktop

import androidx.compose.ui.input.key.Key
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.platform.DesktopMedia
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.word
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Operator, Quick Capture and dictation in a window, and what goes on while it is not looked at. */
class AskAndWriteTest {
    private val answers = ANSWERS + mapOf(
        "routines.list" to """{"routines":[{"id":"r1","title":"Morning report","agent_id":"a1","schedule":{"kind":"daily","at":"09:00"},"paused":false}]}""",
        "operator.config_get" to """{"config":{"enabled":true,"adapter":"pi","model":"openrouter/vendor/model"}}""",
        "operator.ask" to """{"session_id":"s1","turn_id":"t1"}""",
        "operator.apply_plan" to """{"block":{"id":"p1","kind":"action_proposal","status":"resolved","payload":{},
            "resolution":{"action":"apply","result":{"steps":[{"index":0,"status":"succeeded","entity":null,"approval_id":null,"message":null}]}}},"drifted":false}""",
        "voice.status" to """{"mode":"local","ready":true}""",
        "capture.audio_start" to """{"upload_id":"u1","chunk_size":512000}""",
        "capture.audio_chunk" to """{"received_bytes":4}""",
        "capture.audio_finish" to """{"transcript":" Call the printer. ","people_matches":[]}""",
        "capture.audio_abort" to "{}",
        "capture.create" to """{"note_path":"notes/2026/call-the-printer.md"}""",
        "people.resolve" to """{"results":[]}""",
    )
    private val plan = """{"company_id":"c1","session_id":"s1","turn_id":"t1","text":"I drafted a plan.","blocks":[{"id":"p1","kind":"action_proposal","status":"active","payload":{
        "title":"A quieter week","rationale":"You are away.","impact_notes":["Nothing runs at night."],"operations":[
        {"op":"toggle_routine","routine_id":"r1","paused":true},
        {"op":"create_task","title":"Answer the printer","description":"Say that we are back on Monday.","assignee_agent_id":"a1","assignee_team_id":null,"project_id":null,"priority":null}]}}]}"""

    /** Asks something the search has nothing for, and gets a plan with two steps. */
    private fun TestPhone.plan(at: TestDesk) {
        see("need you")
        key(at, Key.K, control = true)
        see("Type to find a screen")
        press("Ask / Plan")
        type("Ask or plan with operator", "Make next week quieter")
        key(at, Key.Enter)
        assertEquals("Make next week quieter", sent("operator.ask").word("prompt"))
        computer.event("operator.completed", plan)
        see("Pause routine Morning report")
    }

    @Test
    fun aPlanIsReadInWordsAndAppliedInParts() = openDesk(answers) { at ->
        plan(at)
        see("Create task: Answer the printer")
        see("for Ada")
        see("Say that we are back on Monday.")
        picture("desk-operator")
        press("Create task: Answer the printer")
        press("Apply 1 change")
        val asked = sent("operator.apply_plan")
        assertEquals("p1", asked.word("plan_id"))
        assertEquals("[0]", asked.getValue("selected_op_indices").toString())
        see("Applied 1 change")
        assertFalse(presses("Apply 1 change"))
        press("Dismiss")
        see("need you")
    }

    @Test
    fun aPlanWithSomethingUnknownIsOnlyRead() = openDesk(answers) { at ->
        see("need you")
        key(at, Key.K, control = true)
        press("Ask / Plan")
        type("Ask or plan with operator", "Do it")
        key(at, Key.Enter)
        val _ = sent("operator.ask")
        computer.event("operator.completed", plan.replace("\"paused\":true", "\"paused\":true,\"until\":\"Monday\""))
        see("Update zerohead to answer this.")
        // All of it is there, also what the app has no words for.
        see("Monday")
        assertFalse(presses("Apply 2 changes"))
    }

    @Test
    fun aNoteIsDictatedAndSavedWithTheKeys() = openDesk(answers) { at ->
        DesktopMedia.recorded = PhoneFile("recording.wav", "audio/wav", ByteArray(4))
        try {
            see("need you")
            key(at, Key.Period, control = true)
            see("Quick Capture")
            type("Note", "Before noon.")
            press("Dictate")
            see("Voice dictation active")
            press("Stop dictation")
            waitFor("the words") { "Call the printer." in written("Note") }
            assertEquals("Before noon.\n\nCall the printer.", written("Note"))
            picture("desk-capture")
            key(at, Key.Enter, control = true)
            val note = sent("capture.create")
            assertEquals("Before noon.\n\nCall the printer.", note.word("text"))
            see("Note saved")
        } finally {
            DesktopMedia.recorded = null
        }
    }

    /** Compose counts a window without the keyboard as paused. The app counts one that is seen. */
    @Test
    fun theComputerIsToldWhoLooks() = openDesk { at ->
        openAda()
        waitFor("the computer to be told") { computer.params("bot_chats.looking").lastOrNull()?.word("task_id") == "ch1" }
        main { at.desk.seen.set(false) }
        waitFor("nobody to look any more") { computer.params("bot_chats.looking").last().word("task_id") == null }
        main { at.desk.seen.set(true) }
        waitFor("it to be told again") { computer.params("bot_chats.looking").last().word("task_id") == "ch1" }
    }

    @Test
    fun aLinkGoesToItsPlace() = openDesk(answers) { at ->
        see("need you")
        main { at.desk.pressed.value = app.zerohead.mobile.platform.Pressed("/tasks/t2") }
        see("Compare the prices of three suppliers")
        assertTrue(computer.params("tasks.get").any { it.word("task_id") == "t2" })
        assertEquals(null, at.desk.pressed.value)
    }

    @Test
    fun theOperatorInLight() = openDesk(answers, TestLook.LIGHT) { at ->
        plan(at)
        picture("desk-operator-light")
        check("a plan")
    }
}
