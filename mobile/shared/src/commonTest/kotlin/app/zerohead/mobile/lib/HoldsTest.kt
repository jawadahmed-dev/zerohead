package app.zerohead.mobile.lib

import app.zerohead.mobile.model.AskNeed
import app.zerohead.mobile.model.BotAsk
import app.zerohead.mobile.model.BotThread
import app.zerohead.mobile.model.BotWait
import app.zerohead.mobile.parts.Tone
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The words of the web app (`handoffWords.ts`, `wait.ts`), so that both say the same. */
class HoldsTest {
    private val minute = 60_000L
    private val now = 1_000 * minute
    private fun ask(state: String, change: BotAsk.() -> BotAsk = { this }) = BotAsk("h1:1", "bo", "Order the labels", state, askedBy = "ada", sentAt = now - 6 * minute).change()
    private fun names(id: String) = mapOf("ada" to "Ada", "bo" to "Bo", "cy" to "Cy").getValue(id)
    private fun line(ask: BotAsk) = askLine(ask, "Ada", ::names, now)

    @Test
    fun aPriceThatIsNotKnownIsNeverNothing() {
        assertEquals("Finished in 5 min · Price not known", line(ask("done") { copy(endedAt = now - minute, unpriced = true) }).words)
        assertEquals("Finished in 5 min · At least $0.35", line(ask("done") { copy(endedAt = now - minute, cost = 3_500_000, unpriced = true) }).words)
        assertEquals("Finished in 5 min", line(ask("done") { copy(endedAt = now - minute) }).words)
    }

    @Test
    fun whatNeedsTheOwnerSaysSo() {
        val limit = line(ask("held") { copy(wait = BotWait("run_limit")) })
        assertTrue(limit.tone == Tone.YOU && limit.way == Way.CONTINUE && limit.stop)
        assertEquals("Bo asks you: Blue or grey?", line(ask("needs") { copy(needs = AskNeed("question", "i1", "Blue or grey?")) }).words)
        assertEquals(Tone.NONE, line(ask("waiting") { copy(wait = BotWait("computer_full")) }).tone)
        // Nothing was started, so there is nothing to stop.
        assertFalse(line(ask("asking")).stop)
        assertEquals("wants to ask", line(ask("asking")).verb)
    }

    @Test
    fun aResultThatWaitsSaysWhere() {
        val held = line(ask("done") { copy(resultHeld = true) })
        assertEquals("You paused bots that ask each other, so Ada gets this when you turn it on again.", held.more)
        assertEquals(Way.HANDOFFS, held.way)
    }

    @Test
    fun stoppingNamesWhatStopsWithIt() = assertEquals(
        "Bo asked Cy for help, and that work stops too. What waits for your answer is closed, and nothing is sent. What they have so far is kept. Ada is told that it was stopped.",
        stopWords(ask("needs") { copy(needs = AskNeed("question", "i1")) }, listOf(ask("working") { copy(bot = "cy") }, ask("done") { copy(bot = "ada") }), ::names),
    )

    @Test
    fun aMomentToWaitFor() {
        val day = 1_440 * minute
        val noon = 20_000 * day + 720 * minute
        assertEquals("15:30", pointWords(noon + 210 * minute, noon, TimeZone.UTC))
        assertEquals("tomorrow, 9:05", pointWords(noon + day - 175 * minute, noon, TimeZone.UTC))
        assertEquals("yesterday, 12:00", pointWords(noon - day, noon, TimeZone.UTC))
        assertEquals("Sunday, 12:00", pointWords(noon + 2 * day, noon, TimeZone.UTC))
    }

    @Test
    fun threeThreadsAndTheOneBeingRead() {
        val threads = (1..6).map { BotThread("t$it", "Thread $it", if (it == 5) "needs" else "done") }
        val (shown, hidden) = foldThreads(threads, false, "t6")
        assertEquals(listOf("t1", "t2", "t3", "t6"), shown.map { it.taskId })
        assertEquals("1 needs you", hiddenThreads(hidden))
        assertEquals(threads, foldThreads(threads, true, null).first)
        assertTrue(foldThreads(threads.take(3), false, null).second.isEmpty())
        val empty = BotThread("t9", "New", "not_sent")
        assertFalse(isListed(empty, draft = false, current = null))
        assertTrue(isListed(empty, draft = true, current = null) && isListed(empty, draft = false, current = "t9"))
    }
}
