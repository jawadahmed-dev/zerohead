@file:OptIn(ExperimentalCoroutinesApi::class)

package app.zerohead.mobile.desktop

import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.model.BotEntry
import app.zerohead.mobile.model.TaskComment
import app.zerohead.mobile.platform.SettingsStore
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.rpc.LostError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class Words : SettingsStore {
    val all = mutableMapOf<String, String>()
    override fun get(name: String) = all[name]
    override fun set(name: String, value: String?) {
        if (value == null) all.remove(name) else all[name] = value
    }
}

/** A computer that keeps what the real one keeps: each key with what was sent under it, looked at before the files. */
private class Office : OutPorts {
    override var connected = true
    val written = mutableListOf<Pair<Outgoing, List<String>>>()
    val sends = mutableListOf<List<String>>()
    val staged = mutableSetOf<String>()
    var stagings = 0

    /** What becomes of the next sends: "lost" after it was written, "gone" before it, or a no in these words. */
    val next = ArrayDeque<String>()
    var hold: CompletableDeferred<Unit>? = null

    override suspend fun send(message: Outgoing, uploads: List<String>): Long? {
        sends += uploads
        hold?.await()
        val fate = next.removeFirstOrNull()
        if (fate == "gone") throw LostError("Connection lost.", mayBeSaved = false)
        // A task knows no keys.
        val before = if (message.comment) -1 else written.indexOfFirst { it.first.key == message.key }
        if (before >= 0) {
            if (written[before].second != uploads || written[before].first.body != message.body) throw ApiError("conflict", "This request key was already used for something else.")
        } else {
            if (fate != null && fate != "lost") throw ApiError("conflict", fate)
            if (!staged.containsAll(uploads)) throw ApiError("invalid", "staged upload not found for this target")
            staged -= uploads.toSet()
            written += message to uploads
        }
        if (fate == "lost") throw LostError("The computer did not answer in time.", mayBeSaved = true)
        return 10L + (if (before >= 0) before else written.lastIndex)
    }

    override suspend fun stage(message: Outgoing, file: PhoneFile, progress: (Int) -> Unit): String {
        hold?.await()
        progress(50)
        return "up${++stagings}".also { staged += it }
    }

    override suspend fun arrived(message: Outgoing): Boolean {
        looks++
        return written.count { it.first.body == message.body } > message.same
    }
    var looks = 0

    override suspend fun unstage(message: Outgoing, upload: String) {
        staged -= upload
    }
}

class OutboxTest {
    private val words = Words()
    private val files = InMemory()
    private val office = Office()
    private fun TestScope.box() = Outbox(words, "here", files, backgroundScope).also { it.use(office) }
    private fun message(key: String, body: String = "Order the parts", files: List<WaitingFile> = emptyList()) = Outgoing(key, "c1/chat/ch1", "c1", "ch1", 4, body, 1, 3, files = files)
    private suspend fun picture() = files.put(PhoneFile("plan.png", "image/png", ByteArray(20)))

    @Test
    fun aLostAnswerWritesTheMessageOnce() = runTest {
        val box = box()
        office.next += listOf("lost", "gone")
        box.add(message("k1", files = listOf(picture())))
        runCurrent()
        assertEquals(1, office.written.size)
        assertEquals(listOf(listOf("up1"), listOf("up1"), listOf("up1")), office.sends, "the same files each time")
        assertEquals(OutState.SENT, box.messages.single().state)
        assertEquals(10, box.messages.single().seq)
    }

    private fun toTask(key: String, same: Int = 0) = message(key).copy(chat = "c1/task/t1", task = "t1", comment = true, same = same)

    /** A task writes what comes twice twice, so a lost answer is looked up and never only repeated. */
    @Test
    fun aMessageToATaskWhoseAnswerWasLostIsFoundThere() = runTest {
        val box = box()
        office.next += "lost"
        box.add(toTask("k1"))
        runCurrent()
        assertEquals(1, office.written.size)
        assertEquals(1, office.sends.size)
        assertEquals(OutState.SENT, box.messages.single().state)
        box.settle("c1/task/t1", listOf(TaskComment("m1", "user", "Order the parts", 5)))
        assertTrue(box.messages.isEmpty())
    }

    @Test
    fun aMessageThatIsNotInTheTaskWaitsForTheOwner() = runTest {
        val box = box()
        // Nobody knows whether it was saved, and it was not.
        office.hold = CompletableDeferred()
        box.add(toTask("k1"))
        runCurrent()
        office.hold?.completeExceptionally(LostError("The computer did not answer in time.", mayBeSaved = true))
        runCurrent()
        assertEquals(OutState.FAILED, box.messages.single().state)
        assertEquals(1, office.sends.size, "not by itself")
        office.hold = null
        box.sendAgain("k1")
        runCurrent()
        assertEquals(2, office.looks)
        assertEquals(1, office.written.size)
        assertEquals(OutState.SENT, box.messages.single().state)
    }

    @Test
    fun theSameWordsTwiceAreTwoMessagesInATask() = runTest {
        val box = box()
        box.add(toTask("k1"))
        box.add(toTask("k2", same = 1))
        runCurrent()
        assertEquals(2, office.written.size)
        val one = TaskComment("m1", "user", "Order the parts", 5)
        box.settle("c1/task/t1", listOf(one))
        assertEquals(listOf("k2"), box.messages.map { it.key })
        box.settle("c1/task/t1", listOf(one, one.copy(id = "m2")))
        assertTrue(box.messages.isEmpty())
    }

    @Test
    fun afterThreeLostAnswersTheOwnerDecides() = runTest {
        val box = box()
        office.next += List(3) { "lost" }
        box.add(message("k1"))
        runCurrent()
        assertEquals(OutState.FAILED, box.messages.single().state)
        assertEquals(3, office.sends.size)
        box.sendAgain("k1")
        runCurrent()
        assertEquals(1, office.written.size)
        assertEquals(OutState.SENT, box.messages.single().state)
    }

    @Test
    fun afterARestartNothingIsSentByItselfAndThenOnlyOnce() = runTest {
        val file = picture()
        val first = box()
        office.next += List(3) { "lost" }
        first.add(message("k1", files = listOf(file)))
        runCurrent()
        // The app ends here, and what the computer has of it is not known.
        val again = box()
        again.resume()
        runCurrent()
        assertEquals(3, office.sends.size, "not by itself")
        assertEquals("Order the parts", again.messages.single().body)
        again.sendAgain("k1")
        runCurrent()
        assertEquals(1, office.written.size)
        assertEquals(1, office.stagings, "its files went once")
        assertEquals(OutState.SENT, again.messages.single().state)
        assertTrue(words.all.isEmpty())
        assertNull(files.get(file), "nothing waits any more")
    }

    @Test
    fun filesThatExpiredOnTheComputerGoAgainUnderTheSameKey() = runTest {
        val first = box()
        office.next += List(3) { "gone" }
        first.add(message("k1", files = listOf(picture())))
        runCurrent()
        office.staged.clear()
        val again = box()
        again.sendAgain("k1")
        runCurrent()
        assertEquals("k1", office.written.single().first.key)
        assertEquals(listOf("up2"), office.written.single().second)
        assertEquals(OutState.SENT, again.messages.single().state)
    }

    @Test
    fun withoutAConnectionTheyWaitAndArriveInOrder() = runTest {
        office.connected = false
        val box = box()
        for (n in 1..3) box.add(message("k$n", "Number $n"))
        runCurrent()
        assertTrue(office.sends.isEmpty() && box.messages.all { it.state == OutState.OFFLINE })
        office.connected = true
        box.resume()
        runCurrent()
        assertEquals(listOf("Number 1", "Number 2", "Number 3"), office.written.map { it.first.body })
    }

    @Test
    fun aRefusedMessageIsTheOwnersAgainWithItsFiles() = runTest {
        val box = box()
        val file = picture()
        office.next += "Ada was archived."
        box.add(message("k1", files = listOf(file)))
        runCurrent()
        val message = box.messages.single()
        assertTrue(message.refused && message.error == "Ada was archived.")
        runCurrent()
        assertTrue(office.staged.isEmpty(), "the computer keeps no file of it")
        assertEquals(listOf(file), box.take("k1")?.files)
        assertEquals(20, files.get(file)?.bytes?.size)
        assertTrue(box.messages.isEmpty() && words.all.isEmpty())
    }

    @Test
    fun anUploadIsStopped() = runTest {
        val box = box()
        office.hold = CompletableDeferred()
        box.add(message("k1", files = listOf(picture())))
        runCurrent()
        box.cancelUpload("k1")
        runCurrent()
        assertEquals("You cancelled the upload.", box.messages.single().error)
        assertTrue(office.sends.isEmpty())
    }

    @Test
    fun oneThatIsBeingSentCannotBeTakenOut() = runTest {
        val box = box()
        office.hold = CompletableDeferred()
        box.add(message("k1"))
        runCurrent()
        assertNull(box.take("k1"))
        office.hold!!.complete(Unit)
        runCurrent()
        assertEquals(1, office.written.size)
    }

    @Test
    fun itGoesOnceItIsAmongTheOthers() = runTest {
        val box = box()
        box.add(message("k1", "Yes"))
        box.add(message("k2", "Yes"))
        runCurrent()
        fun entry(seq: Long, text: String) = BotEntry(seq, "owner", 1, text)
        // The same words from before are another message.
        box.settle("c1/chat/ch1", 4, listOf(entry(2, "Yes")))
        assertEquals(2, box.messages.size)
        box.settle("c1/chat/ch1", 4, listOf(entry(2, "Yes"), entry(10, "Yes")))
        assertEquals(listOf("k2"), box.messages.map { it.key })
        // The messages of the chat were deleted.
        box.settle("c1/chat/ch1", 5, emptyList())
        assertTrue(box.messages.isEmpty())
    }

    @Test
    fun aDraftKeepsItsQuoteAndItsFiles() = runTest {
        val folder = Files.createTempDirectory("waiting")
        try {
            val disk = OnDisk(folder.resolve("in"))
            val file = disk.put(PhoneFile("../../plan.png", "image/png", byteArrayOf(1, 2, 3)))
            val drafts = Drafts(words)
            drafts.set("c1/chat/ch1", "Half a thought")
            drafts.setQuote("c1/chat/ch1", Quoted(7, "Nordic is cheapest."))
            drafts.setFiles("c1/chat/ch1", listOf(file))
            val again = Drafts(words)
            assertEquals("Half a thought", again.get("c1/chat/ch1"))
            assertEquals(Quoted(7, "Nordic is cheapest."), again.quote("c1/chat/ch1"))
            assertContentEquals(byteArrayOf(1, 2, 3), OnDisk(folder.resolve("in")).get(again.files("c1/chat/ch1").single())?.bytes)
            assertEquals(1, folder.resolve("in").toFile().list()!!.size, "a name never leads out of the folder")
            // What somebody wrote into the settings neither.
            assertNull(runCatching { disk.get(file.copy(id = "../secret")) }.getOrNull())
            disk.drop(file)
            assertTrue(folder.resolve("in").toFile().list()!!.isEmpty())
            disk.put(PhoneFile("plan.png", "image/png", byteArrayOf(1)))
            disk.clear()
            assertTrue(folder.resolve("in").toFile().list()!!.isEmpty())
            assertTrue(again.holds("c1/chat/ch1") && !again.holds("c1/chat/ch2"))
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
