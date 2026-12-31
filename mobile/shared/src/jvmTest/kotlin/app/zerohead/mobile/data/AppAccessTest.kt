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

class AppAccessTest {
    @Test
    fun anExistingAccountIsNamedWhenSigningInAgain() = runTest {
        val waiting = """{"sign_in":{"id":"s1","state":"waiting","url":"https://example.com/sign-in"}}"""
        val channel = TableComputer(ANSWERS + mapOf("app_sign_in.start" to waiting, "app_sign_in.get" to waiting))
        val rpc = RpcClient { channel }
        rpc.start(backgroundScope)
        rpc.state.first { it is ConnectionState.Connected }
        val api = Computer(rpc).company("c1").connectors
        val opened = mutableListOf<String>()
        val first = api.startSignIn("linear", null) { opened += it }
        assertEquals(listOf("https://example.com/sign-in"), opened)
        assertFalse(first.toString().contains("https:"))
        channel.answers["app_sign_in.start"] = waiting.replace("\"url\"", "\"only_on_computer\":true,\"url\"")
        api.startSignIn("linear", "k1") { fail("Only on the computer") }
        val calls = channel.params("app_sign_in.start")
        assertEquals("linear", calls.first().word("app_id"))
        assertNull(calls.last().word("app_id"))
        assertEquals("k1", calls.last().word("connector_id"))
        channel.answers["app_sign_in.get"] = channel.answers.getValue("app_sign_in.start")
        api.startSignIn("linear", null, local = true) { opened += it }
        api.resumeSignIn(first.id, local = true) { opened += it }
        assertEquals(List(3) { "https://example.com/sign-in" }, opened)
        channel.answers["app_sign_in.get"] = waiting.replace("waiting", "new_state")
        assertEquals("new_state", api.resumeSignIn(first.id) { fail("Not waiting") }.state)
        assertTrue(channel.refused.isEmpty(), channel.refused.toString())
    }

    @Test
    fun aGrantNamesOnlyTheChosenToolsAndRevocationSendsNoScope() = runTest {
        val channel = TableComputer(ANSWERS + mapOf("connectors.grant" to "{}", "connectors.revoke" to "{}", "connectors.set_tool_approval" to "{}"))
        val rpc = RpcClient { channel }
        rpc.start(backgroundScope)
        rpc.state.first { it is ConnectionState.Connected }
        val api = Computer(rpc).company("c1").connectors
        api.grant("k1", "a1", "tools", setOf("list_issues"))
        api.grant("k1", "a1", "none", setOf("list_issues"))
        api.approval("k1", "create_issue", true)
        val grant = channel.params("connectors.grant").single()
        assertEquals("c1", grant.word("company_id"))
        assertEquals("a1", grant.word("agent_id"))
        assertEquals(Json.parseToJsonElement("""{"type":"tools","tools":["list_issues"]}"""), grant["scope"])
        assertNull(channel.params("connectors.revoke").single()["scope"])
        val approval = channel.params("connectors.set_tool_approval").single()
        assertEquals("create_issue", approval.word("tool"))
        assertEquals(JsonPrimitive(true), approval["needs_approval"])
        assertTrue(channel.refused.isEmpty(), channel.refused.toString())
    }
}
