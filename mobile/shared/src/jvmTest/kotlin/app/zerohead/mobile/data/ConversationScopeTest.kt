package app.zerohead.mobile.data

import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.rpc.start
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.word
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class ConversationScopeTest {
    @Test
    fun aChatKeepsTheSendKeyAndTheFilesAndOnlyItsOwnReadingPlace() = runTest {
        val channel = TableComputer(ANSWERS + ("bot_chats.send" to "{}"))
        val rpc = RpcClient { channel }
        rpc.start(backgroundScope)
        rpc.state.first { it is ConnectionState.Connected }
        val computer = Computer(rpc)
        val chats = computer.company("c1").chats
        val key = newKey()
        assertNotEquals(key, newKey())
        chats.send("t1", 3, key, "  Hello Ada.\n", 7, listOf("file1", "file2"))
        val params = channel.params("bot_chats.send").single()
        assertEquals(key, params.word("key"))
        assertEquals("  Hello Ada.\n", params.word("body"))
        assertEquals(JsonPrimitive(7), params["reply_to_seq"])
        assertEquals(JsonPrimitive(3), params["generation"])
        assertEquals(Json.parseToJsonElement("""["file1","file2"]"""), params["staged_upload_ids"])
        chats.keepPlace("t1", 12)
        assertEquals(12L, computer.company("c1").chats.place("t1"))
        assertNull(computer.company("c2").chats.place("t1"))
        assertNull(chats.place("t2"))
        chats.keepPlace("t1", null)
        assertNull(chats.place("t1"))
        assertTrue(channel.refused.isEmpty(), channel.refused.toString())
    }

    @Test
    fun aReviewAsksForEveryWordAndAHandoffUsesItsOwnDecision() = runTest {
        val channel = TableComputer(ANSWERS + mapOf(
            "approvals.payload" to """{"parts":[{"label":"Comment","text":"  All **done**.\n"}],"more":false,"hidden":false}""",
            "handoffs.decide" to "{}", "memory.list" to """{"pages":[]}""",
        ))
        val rpc = RpcClient { channel }
        rpc.start(backgroundScope)
        rpc.state.first { it is ConnectionState.Connected }
        val company = Computer(rpc).company("c1")
        assertEquals("  All **done**.\n", company.approvals.payload("ap1").parts.single().text)
        assertEquals(JsonPrimitive(true), channel.params("approvals.payload").single()["whole"])
        company.approvals.decideAsk("ap2", "once")
        assertEquals("once", channel.params("handoffs.decide").single().word("decision"))
        assertTrue(channel.params("approvals.decide").isEmpty())
        company.memory("a1").pages()
        company.memory().pages()
        val requests = channel.params("memory.list")
        assertEquals("a1", requests.first().word("agent_id"))
        assertNull(requests.last()["agent_id"])
        assertTrue(channel.refused.isEmpty(), channel.refused.toString())
    }
}
