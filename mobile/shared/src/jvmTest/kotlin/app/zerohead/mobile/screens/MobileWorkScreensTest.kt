package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class MobileWorkScreensTest {
    private val routine = """{"id":"rt1","title":"Morning brief","instructions":"Look over open tasks.","agent_id":"a1","schedule":{"kind":"weekdays","at":"08:30","days":["mon","tue","wed","thu","fri"]},"time_zone":"Europe/Brussels","paused":false,"notify":"each_time","next_due_at":${NOW + 86_400_000}}"""
    private val project = """{"id":"pr1","name":"Fieldnotes app","path":"/work/fieldnotes","workspace_mode":"in_place","sandbox_mode":"local","updated_at":$NOW}"""
    private val answers = ANSWERS + mapOf(
        "projects.list" to """{"projects":[$project]}""",
        "companies.settings" to """{"settings":{"default_workspace_mode":"in_place"}}""",
        "projects.inspect_git" to """{"is_git_repo":true,"default_branch":"main"}""",
        "projects.create" to """{"project":$project}""",
        "projects.update" to """{"project":$project}""",
        "routines.list" to """{"routines":[$routine]}""",
        "routines.create" to """{"routine":$routine}""",
        "routines.update" to """{"routine":$routine}""",
        "routines.run_now" to """{"task":${taskJson("t11", 11, "Morning brief", "todo", "a1")},"routine":$routine}""",
        "activity.list" to """{"activity":[{"id":"ac1","actor":"user","action":"task.created","entity_type":"task","entity_id":"t2","details":{"title":"Compare suppliers"},"created_at":$NOW}]}""",
    )

    private fun TestPhone.openMore(name: String) {
        see("need you")
        press("More")
        press(name)
    }

    @Test fun routines() = everyLook("routines", answers) { openMore("Routines"); see("Morning brief") }
    @Test fun routine() = everyLook("routine", answers) { openMore("Routines"); press("Morning brief"); see("Run now") }
    @Test fun aRoutineThatWaitsForTheOwner() = openApp(answers + mapOf(
        "routines.list" to """{"routines":[${routine.dropLast(1)},"open_task_id":"t9"}]}""",
        "tasks.list" to """{"tasks":[${taskJson("t9", 9, "Morning brief", "in_review", "a1", ",\"created_at\":1797030000000")}]}""",
    )) {
        openMore("Routines")
        press("Morning brief")
        see("Waits until you close the task of 12 December.")
    }
    @Test fun newRoutine() = everyLook("routine-new", answers) { openMore("Routines"); press("New routine"); see("Each task is called this") }
    @Test fun projects() = everyLook("projects", answers) { openMore("Projects"); see("Fieldnotes app") }
    @Test fun newProject() = everyLook("project-new", answers) { openMore("Projects"); press("New project"); see("Working folder"); press("Advanced"); see("Environment") }
    @Test fun editProject() = everyLook("project-edit", answers) { openMore("Projects"); press("Edit"); see("Edit Fieldnotes app") }
    @Test fun activity() = everyLook("activity", answers) { openMore("Activity"); see("created the task"); see("#2 Compare the prices of three suppliers"); press("Details"); see("task.created") }

    @Test
    fun routineTitleIsOnePatchAndRunNowIsConfirmed() = openApp(answers) {
        openMore("Routines")
        press("Morning brief")
        scrollTo("Settings")
        scrollTo("Title")
        press("Title")
        type("Title", "  Daily brief  ")
        press("Save")
        val patch = sent("routines.update")
        assertEquals(setOf("company_id", "routine_id", "title"), patch.keys)
        assertEquals("Daily brief", patch.word("title"))
        scrollTo("Run now")
        press("Run now")
        assertFalse(computer.params("routines.run_now").isNotEmpty())
        press("Make the task")
        assertEquals("rt1", sent("routines.run_now").word("routine_id"))
        see("Made task 11 for Ada.")
    }

    @Test
    fun projectUsesCompanyDefaultAndSendsPathOnlyOnce() = openApp(answers) {
        openMore("Projects")
        press("New project")
        assertFalse(has("In place (shared folder)"))
        press("Advanced")
        see("In place (shared folder)")
        type("Name", " Fieldnotes ")
        type("Working folder", "/work/fieldnotes")
        press("Check folder")
        see("Git repository detected")
        press("Create project")
        val patch = sent("projects.create")
        assertEquals("/work/fieldnotes", patch.word("path"))
        assertEquals("in_place", patch.word("workspace_mode"))
        assertEquals("main", patch.word("base_branch"))
    }
}
