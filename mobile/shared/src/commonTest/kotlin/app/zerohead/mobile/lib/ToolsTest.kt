package app.zerohead.mobile.lib

import app.zerohead.mobile.data.WireJson
import app.zerohead.mobile.model.*
import kotlin.test.*

class ToolsTest {
    private fun tool(kind: String, state: String = "connected", signIn: String? = null, canSignIn: Boolean = false, program: String = "tool", label: String = adapterLabel(kind)) =
        HarnessInfo(kind, label, state, program = program, canSignIn = canSignIn, check = signIn?.let { HarnessCheck(signIn = it) })

    @Test
    fun newerToolsAreOfferedOnlyWhenConnectedOrInUse() {
        val tools = listOf(tool("acp_gemini"), tool("acp_goose", "not_installed"))
        assertTrue("claude_code" in toolsToOffer(null))
        assertFalse(toolsToOffer(null).any(::canAskFirst))
        assertEquals(listOf("acp_gemini"), toolsToOffer(tools).filter(::canAskFirst))
        assertEquals(setOf("acp_gemini", "acp_goose"), toolsToOffer(tools, "acp_goose").filter(::canAskFirst).toSet())
    }

    @Test
    fun onlySomeToolsPromiseToAsk() {
        assertEquals(setOf("acp_grok", "acp_copilot", OTHER_PROGRAM), ADAPTER_LABELS.keys.filter { canAskFirst(it) && !promisesToAsk(it) }.toSet())
        assertFalse(ADAPTER_LABELS.keys.any { !canAskFirst(it) && promisesToAsk(it) })
    }

    @Test
    fun aProgramByItsPathGoesByItsOwnName() {
        assertEquals("Another program", toolName("acp_other", null))
        assertEquals("My agent", toolName("acp_other", listOf(tool("acp_other", label = "My agent"))))
        assertEquals("GitHub Copilot", toolName("acp_copilot", null))
    }

    @Test
    fun aSignInIsOfferedAlsoWhereTheToolCannotSay() {
        assertTrue(offersSignIn(tool("acp_kimi", signIn = "unknown", canSignIn = true)))
        assertFalse(offersSignIn(tool("acp_goose", signIn = "unknown")))
        assertFalse(offersSignIn(tool("acp_kimi", signIn = "signed_in", canSignIn = true)))
        assertFalse(offersSignIn(tool("codex", signIn = "unknown", canSignIn = true)))
        assertTrue(offersSignIn(tool("codex", signIn = "not_signed_in", canSignIn = true)))
        assertTrue("type qwen" in signInAdvice(tool("acp_qwen", signIn = "not_signed_in", program = "qwen"))!!)
        assertTrue("the way its maker says" in signInAdvice(tool("acp_other", signIn = "not_signed_in", program = ""))!!)
        assertTrue(saysSignedOut("acp_grok", "Grok Build is not signed in."))
    }

    @Test
    fun theWordsBehindAPathAreSplitAtSpacesAndKeptInQuotes() {
        assertEquals(listOf("agent", "--name", "two words", "stdio"), wordsBehind("""  agent --name "two words"  stdio """))
        assertEquals(emptyList(), wordsBehind("  "))
    }

    @Test
    fun aQuestionOfAToolIsAnsweredForOneTime() {
        fun approval(status: String) = WireJson.decodeFromString(Approval.serializer(),
            """{"id":"p1","kind":"external_action","title":"Run a command","details":"","agent_id":"a1","status":"$status","created_at":1,
            "external":{"connector_id":"$TOOL_ACTION","connector_name":"Gemini CLI","tool":"execute","arguments_summary":"Command: ls"}}""")
        assertEquals("Gemini CLI asks before it does this.", externalLine(approval("pending")))
        assertEquals("Approved, for this one time. Ada goes on.", decidedWords(true, approval("approved"), "Ada", false))
        assertEquals("Not allowed. Nothing was done.", decidedWords(true, approval("rejected"), "Ada", false))
        assertEquals("Rejected. Ada goes on without it.", decidedWords(false, approval("rejected"), "Ada", true))
    }
}
