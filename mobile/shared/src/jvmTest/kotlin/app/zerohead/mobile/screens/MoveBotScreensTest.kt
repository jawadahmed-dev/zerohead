package app.zerohead.mobile.screens

import app.zerohead.mobile.desktop.openDesk
import app.zerohead.mobile.lib.MOVE_BOT
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.lib.moveReply
import app.zerohead.mobile.lib.moveRoutine
import app.zerohead.mobile.lib.moveSkill
import app.zerohead.mobile.platform.DesktopMedia
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MoveBotScreensTest {
    private val schedule = """{"kind":"weekdays","at":"09:00","also":["12:30"],"days":["mon","wed","fri"]}"""
    private val ada = agentJson("a1", "Ada", "Writes")
    private val june = """{"id":"a9","name":"June","title":"Checks the orders","adapter":"codex","instructions":"Read the full order before you answer.","status":"paused"}"""
    private val answers = ANSWERS + zoneAnswers + mapOf(
        "agents.list archived=true" to """{"agents":[]}""",
        "agents.list" to """{"agents":[$ada]}""",
        "agents.create" to """{"agent":$june}""",
        "harness.list" to """{"harnesses":[{"harness":"codex","label":"Codex","state":"connected"},{"harness":"claude_code","label":"Claude Code","state":"connected"},{"harness":"pi","label":"Pi","state":"missing"}]}""",
        "memory.write" to "{}",
        "skills.save" to "{}",
        "routines.list" to """{"routines":[]}""",
        "routines.create" to """{"routine":{"id":"r1","title":"Check the queue","agent_id":"a9","schedule":$schedule,"paused":true}}""",
    )

    private fun TestPhone.teamOnPhone() {
        see("need you")
        press("Team, 1 with something new")
        press("More about the team")
        press("Teams and settings")
    }

    private fun TestPhone.moveOnDesk() {
        press("Team")
        press(MOVE_BOT)
        see("Review replies")
    }

    private fun TestPhone.review(reply: String) {
        type("Bot replies", reply)
        press("Review replies")
        see("Review your bots")
        assertTrue(top("Review your bots") > 100, "the review opens with its title in view")
    }

    private fun TestPhone.noneRan() {
        assertTrue(computer.params("tasks.create").isEmpty())
        assertTrue(computer.params("agents.run_now").isEmpty())
        assertTrue(computer.params("routines.run_now").isEmpty())
        assertTrue(computer.params("routines.resume").isEmpty())
        assertTrue(computer.params("agents.update").isEmpty())
    }

    @Test fun phoneEntry() = everyLook("move-bot-phone", answers) {
        teamOnPhone()
        press(MOVE_BOT)
        see("Read the message")
        see("Review replies")
    }

    @Test fun photocopyEntry() {
        for (look in TestLook.entries) openApp(answers, look, chosen = mapOf("zerohead.design" to "photocopy")) {
            teamOnPhone()
            press(MOVE_BOT)
            see("Review replies")
            picture("move-bot-phone-photocopy-${look.file}")
            check("Move from Grok Bot in Photocopy ${look.file}")
        }
    }

    @Test fun phoneReviewCanRenameAnExistingNameAndLeaveAnotherBotOut() = openApp(answers) {
        teamOnPhone()
        press(MOVE_BOT)
        review("Here’s the setup:\n" + moveReply("Ada") + "\nOne more:\n" + moveReply("July") + "\nLet me know if you need more.")
        see("Text outside the bot sections will be left out.")
        see("Here’s the setup:")
        see("One more:")
        see("Let me know if you need more.")
        see("An agent already has this name")
        assertFalse(ticked("Ada"))
        assertTrue(ticked("July"))
        type("Name for bot 1", "June")
        press("Ada")
        press("July")
        press("Import paused")
        see("Move complete")
        see("July: Left out")
        assertEquals("June", sent("agents.create").word("name"))
        noneRan()
    }

    @Test fun opensForTheFirstCompanyBeforeMakingAnyAgent() = openApp(answers + mapOf(
        "companies.list" to """{"companies":[]}""",
        "companies.create" to """{"company":{"id":"c1","name":"Print shop"}}""",
    )) {
        see("Start with one bot")
        press(MOVE_BOT)
        see("Create a company for the bots you want to move.")
        type("Company name", "Print shop")
        computer.onAsk = { method -> if (method == "companies.create") computer.answers["companies.list"] = """{"companies":[{"id":"c1","name":"Print shop"}]}""" }
        press("Create company")
        see("Review replies")
        assertEquals("Print shop", sent("companies.create").word("name"))
        assertTrue(computer.params("agents.create").isEmpty())
        noneRan()
    }

    @Test fun aTextFileShowsAndSavesOnlyTheReviewedFields() = openDesk(answers) {
        moveOnDesk()
        picture("move-bot-window")
        val source = moveReply(more = listOf(moveSkill(), moveRoutine(), moveRoutine("Monthly at 09:00", "UTC", "Month end", "Tally the orders.")).joinToString("\n"))
        DesktopMedia.picked = PhoneFile("setup.md", "text/markdown", source.encodeToByteArray())
        try {
            press("Choose files…")
            see("1 file loaded.")
        } finally {
            DesktopMedia.picked = null
        }
        press("Review replies")
        see("Review your bots")
        see("your time zone")
        see("Monthly at 09:00")
        see("kept in a notes page")
        assertTrue(computer.params("agents.create").isEmpty())
        picture("move-bot-review")
        press("Agent tool, Codex")
        press("Claude Code")
        press("Import paused")
        see("Move complete")
        see("turn it off in Grok Bot before you turn it on")
        see("Choose each app under Connect apps and sign in.")
        picture("move-bot-result")

        val agent = sent("agents.create")
        assertEquals(setOf("company_id", "adapter", "name", "title", "instructions", "paused"), agent.keys)
        assertEquals(listOf("c1", "claude_code", "June", "Checks the orders", "Read the full order before you answer.", "true"),
            listOf("company_id", "adapter", "name", "title", "instructions", "paused").map(agent::word))
        val memory = computer.params("memory.write")
        assertEquals(listOf("memory.md", "notes/moved-notes.md"), memory.map { it.word("path") })
        assertEquals("Look for the blue stamp.", memory.first().word("content"))
        assertTrue(memory.last().word("content").orEmpty().contains("Tally the orders."))
        assertTrue(memory.all { it.word("base_revision") == "absent" && it.word("agent_id") == "a9" })
        val skill = sent("skills.save")
        assertEquals("a9", skill.word("agent_id"))
        assertEquals("absent", skill.word("base_revision"))
        assertEquals("Compare the stamp with the register.", skill.word("body"))
        assertEquals("Read an order", skill.getValue("frontmatter").jsonObject.word("name"))
        val routine = sent("routines.create")
        assertEquals(setOf("company_id", "agent_id", "title", "instructions", "schedule", "time_zone", "paused"), routine.keys)
        assertEquals(listOf("a9", "Check the queue", "Read new orders.", "Asia/Kuala_Lumpur", "true"),
            listOf("agent_id", "title", "instructions", "time_zone", "paused").map(routine::word))
        assertEquals(Json.parseToJsonElement(schedule), routine.getValue("schedule"))
        noneRan()
    }

    @Test fun aLostCreateAnswerLooksForTheSamePausedAgentAndNeverSendsASecondCreate() = openDesk(answers + ("agents.create" to "?")) {
        moveOnDesk()
        review(moveReply())
        computer.onAsk = { method -> if (method == "agents.create") {
            computer.answers["agents.list"] = """{"agents":[$ada,$june]}"""
            computer.stop()
        } }
        press("Import paused")
        see("Check and continue")
        assertTrue(computer.params("memory.write").isEmpty())
        computer.start()
        press("Check and continue")
        see("Move complete")
        assertEquals("a9", sent("memory.write").word("agent_id"))
        assertEquals(1, computer.params("agents.create").size)
        noneRan()
    }

    @Test fun aFailedSkillCanBeRetriedWithoutRepeatingTheAgentOrPages() = openDesk(answers + ("skills.save" to "!!invalid")) {
        moveOnDesk()
        review(moveReply(more = moveSkill() + "\n" + moveRoutine("Daily at 09:00")))
        press("Import paused")
        see("Agent notes: Saved")
        see("Skill: Read an order: Not saved")
        assertTrue(computer.params("routines.create").isEmpty())
        picture("move-bot-partial")
        press("Close")
        press(MOVE_BOT)
        see("2 of 4 steps saved.")
        computer.answers["skills.save"] = "{}"
        press("Continue import")
        see("Move complete")
        assertEquals(1, computer.params("agents.create").size)
        assertEquals(1, computer.params("memory.write").size)
        assertEquals(2, computer.params("skills.save").size)
        assertEquals(1, computer.params("routines.create").size)
        noneRan()
    }
}
