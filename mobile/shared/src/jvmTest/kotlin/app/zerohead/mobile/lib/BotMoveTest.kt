package app.zerohead.mobile.lib

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun moveReply(
    name: String = "June",
    role: String = "Checks the orders",
    instructions: String = "Read the full order before you answer.",
    memory: String = "Look for the blue stamp.",
    apps: String = "Gmail\nClickUp",
    more: String = "",
) = "[[BOT]]\n[[NAME]]\n$name\n[[ROLE]]\n$role\n[[INSTRUCTIONS]]\n$instructions\n[[MEMORY]]\n$memory\n[[APPS]]\n$apps\n$more\n[[END BOT]]"

internal fun moveRoutine(schedule: String = "Mon, Wed, Fri at 09:00, 12:30", zone: String = "", title: String = "Check the queue", text: String = "Read new orders.") =
    "[[ROUTINE]]\n$title\n[[SCHEDULE]]\n$schedule\n[[TIME ZONE]]\n$zone\n[[TEXT]]\n$text"

internal fun moveSkill(name: String = "Read an order", description: String = "Check the stamp", whenToUse: String = "When a new order arrives", body: String = "Compare the stamp with the register.") =
    "[[SKILL]]\n$name\n[[DESCRIPTION]]\n$description\n[[WHEN TO USE]]\n$whenToUse\n[[TEXT]]\n$body"

class BotMoveTest {
    private fun parse(text: String, zone: String? = "Asia/Kuala_Lumpur", several: Boolean = true) = readMoveReply(text, zone, several).bots

    @Test fun aWholeReply() {
        val bot = parse(moveReply(more = moveSkill() + "\n" + moveRoutine())).single()
        assertEquals("June", bot.name)
        assertEquals("Checks the orders", bot.title)
        assertEquals("Read the full order before you answer.", bot.instructions)
        assertEquals("memory.md", bot.pages.single().path)
        assertEquals("Look for the blue stamp.", bot.pages.single().text)
        assertEquals("Gmail\nClickUp", bot.apps)
        assertEquals("Read an order", bot.skills.single().fields.name)
        assertEquals("Compare the stamp with the register.", bot.skills.single().text)
        val routine = bot.routines.single()
        assertEquals("weekdays", routine.schedule.kind)
        assertEquals(listOf("mon", "wed", "fri"), routine.schedule.days)
        assertEquals(listOf("09:00", "12:30"), routine.schedule.times)
        assertEquals("Asia/Kuala_Lumpur", routine.zone)
        assertTrue(routine.usesYourZone)
        assertTrue(bot.leftOut.isEmpty())
        assertNull(bot.problem)
    }

    @Test fun severalFencedRepliesKeepTheWordsAndFencesInsideThem() {
        val words = "Look at **the stamp**.\n```text\nBlue\n```\nThen write."
        val first = moveReply(instructions = words).lineSequence().joinToString("\r\n") {
            if (it.startsWith("[[")) "  **${it.replace("END BOT", "end\tbot").replace("[[", "[ [ ").replace("]]", " ] ]")}**  " else it
        }
        val bots = parse("\uFEFF```text\r\n$first\r\n```\r\n\r\n~~~\n${moveReply("July")}\n~~~")
        assertEquals(listOf("June", "July"), bots.map(MoveBot::name))
        assertEquals(words, bots.first().instructions)
    }

    @Test fun aCutOffBotOrBrokenMarkerBlocksTheBatch() {
        val lost = assertFailsWith<MoveReplyProblem> { parse(moveReply() + "\n" + moveReply("July").substringBefore("[[END BOT]]")) }
        assertContains(lost.message.orEmpty(), "has no [[END BOT]]")
        assertFailsWith<MoveReplyProblem> { parse(moveReply().replace("[[MEMORY]]", "[[MY NOTES]]")) }
        assertContains(assertFailsWith<MoveReplyProblem> { parse(moveReply() + "\n[[NAME]]\nExtra") }.message.orEmpty(), "outside a bot")
    }

    @Test fun chatterOutsideTheBotsIsShownAndNotImported() {
        val reply = readMoveReply("Here’s the setup:\n${moveReply()}\nAnother one:\n${moveReply("July")}\nLet me know if you need more.", null, true)
        assertEquals(listOf("June", "July"), reply.bots.map(MoveBot::name))
        assertEquals("Here’s the setup:\nAnother one:\nLet me know if you need more.", reply.extra)
        assertFailsWith<MoveReplyProblem> { parse(moveReply() + "\nPassword: " + "pretend-private-phrase") }
    }

    @Test fun privateWordsAreRefusedWithoutEchoingTheirValues() {
        val example = "pretend-private-phrase"
        val password = assertFailsWith<MoveReplyProblem> { parse(moveReply(memory = "**Password:** $example")) }.message.orEmpty()
        assertContains(password, "in memory")
        assertFalse(password.contains(example))
        val shapes = listOf("sk-" + "a".repeat(22), "ghp_" + "X".repeat(26), "xai-" + "f".repeat(20), "-----BEGIN RSA PRIVATE KEY-----")
        for (shape in shapes) {
            val error = assertFailsWith<MoveReplyProblem> { parse(moveReply(more = moveSkill(body = shape))) }.message.orEmpty()
            assertContains(error, "in text")
            assertFalse(error.contains(shape))
        }
        assertEquals("Password: [redacted]", parse(moveReply(memory = "Password: [redacted]")).single().pages.single().text)
    }

    @Test fun onlyAnExactScheduleAndZoneBecomeARoutine() {
        val bad = listOf("Monthly at 09:00", "Daily at 09:00, 09:30", "Daily at 09:00 after an email", "Every 25 hours", "Fri at 9 AM", "Every 4 hours from 09:00")
        val bot = parse(moveReply(more = (bad.map { moveRoutine(it) } + listOf(moveRoutine(zone = "PST"), moveRoutine("Every hour", "UTC"))).joinToString("\n"))).single()
        assertEquals(1, bot.routines.single().schedule.hours)
        assertEquals("UTC", bot.routines.single().zone)
        assertFalse(bot.routines.single().usesYourZone)
        assertEquals(bad.size + 1, bot.leftOut.size)
        bad.forEach { assertContains(bot.pages.last().text, it) }
        assertContains(bot.pages.last().text, "PST")
        assertTrue(parse(moveReply(more = moveRoutine()), zone = null).single().routines.isEmpty())
        assertTrue(parse(moveReply(more = moveRoutine(zone = "UTC")), several = false).single().routines.isEmpty())
    }

    @Test fun limitsAreShownAndLongMemoryIsKeptWholeInPages() {
        val bytes = 256 * 1024
        val oldMemory = "🐈".repeat(bytes / 4 + 1)
        val bot = parse(moveReply(
            name = "🐈".repeat(101), role = "🐈".repeat(201), instructions = "a".repeat(bytes + 1), memory = oldMemory,
            more = listOf(moveSkill(name = "a".repeat(81)), moveSkill(description = "a".repeat(161)),
                moveSkill(whenToUse = "a".repeat(201)), moveSkill(body = "a".repeat(bytes)),
                moveRoutine(title = "a".repeat(201)), moveRoutine(text = "a".repeat(10_001))).joinToString("\n"),
        )).single()
        assertContains(moveNameProblem(bot.name).orEmpty(), "100 characters")
        assertEquals("🐈".repeat(200), bot.title)
        assertContains(bot.problem.orEmpty(), "256 KiB")
        assertEquals(7, bot.leftOut.size)
        assertTrue(bot.skills.isEmpty() && bot.routines.isEmpty())
        assertEquals(oldMemory, bot.pages.filter { it.path.startsWith("notes/moved-memory-") }.joinToString("") { it.text })
        assertTrue(bot.pages.all { it.text.encodeToByteArray().size <= bytes })
        assertFailsWith<MoveReplyProblem> { parse(moveReply(memory = "🐈".repeat(MOVE_REPLY_BYTES / 4))) }
    }
}
