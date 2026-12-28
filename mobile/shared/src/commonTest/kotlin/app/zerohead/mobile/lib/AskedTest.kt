package app.zerohead.mobile.lib

import app.zerohead.mobile.model.BotAsk
import app.zerohead.mobile.model.BotEntry
import kotlin.test.Test
import kotlin.test.assertEquals

class AskedTest {
    private fun words(seq: Long) = BotEntry(seq, "reply", 0, "words")
    private fun asked(seq: Long, id: String, bot: String = "b$seq", state: String = "working", approval: String? = null) =
        BotEntry(seq, "handoff", 0, handoff = BotAsk(id, bot, "work", state, approvalId = approval))

    /** Newest first, as the chat has them. */
    private fun drawn(vararg entries: BotEntry) = drawnEntries(entries.sortedByDescending { it.seq })

    @Test
    fun whatIsAskedInOneReplyIsOneEntryAtThePlaceOfTheLast() {
        val all = drawn(words(1), asked(2, "x"), asked(3, "y"), words(4), asked(5, "z"))
        assertEquals(listOf(5L, 4L, 3L, 1L), all.map { it.entry.seq })
        assertEquals(listOf(emptyList(), emptyList(), listOf(2L, 3L), emptyList()), all.map { one -> one.group.map { it.seq } })
        assertEquals(2, all.indexOfFirst { it.holds(2) })
    }

    @Test
    fun aQuestionTheLineSaysAlreadyDoesNotPartAGroup() {
        val question = BotEntry(3, "request", 0, approvalId = "p1")
        assertEquals(listOf(listOf(2L, 4L)), drawn(asked(2, "x"), question, asked(4, "y", state = "asking", approval = "p1")).map { one -> one.group.map { it.seq } })
        // One of its own stays.
        assertEquals(3, drawn(asked(2, "x"), question, asked(4, "y")).size)
    }

    @Test
    fun anOlderComputerHadNoGroups() = assertEquals(2, drawn(asked(1, ""), asked(2, "")).size)

    @Test
    fun whoIsStillAtWork() = assertEquals(
        listOf("bo", "kit"),
        // The newest try of a request counts, and each bot is named once.
        stillAtWork(listOf(asked(6, "x:2", "bo"), asked(5, "y", "kit"), asked(4, "z", "kit"), asked(3, "x:1", "bo", "failed"), asked(2, "w", "ada", "done"))),
    )
}
