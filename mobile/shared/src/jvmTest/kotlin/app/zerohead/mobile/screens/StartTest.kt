package app.zerohead.mobile.screens

import androidx.compose.runtime.Composable
import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.Problem
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.screens.start.PairScreen
import app.zerohead.mobile.screens.start.ReachScreen
import app.zerohead.mobile.shell.Phone
import app.zerohead.mobile.theme.Appearance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking

/** What stands before an open computer. */
class StartTest {
    private val platform = MemoryPlatform()
    private val account = Account(platform, CoroutineScope(Job()))

    private fun everyLook(name: String, content: @Composable () -> Unit, test: TestPhone.() -> Unit) {
        for (look in TestLook.entries) onPhone(look, content = { Themed(look, content) }) {
            test()
            picture("$name-${look.file}")
        }
        for (scale in listOf(1f, 1.6f)) onPhone(width = 360, fontScale = scale, content = { Themed(TestLook.DARK, content) }) {
            test()
            check("$name × $scale")
        }
    }

    @Test
    fun aCodeOfAnOlderComputer() = everyLook("pair", { PairScreen(account, "Test phone") {} }) {
        see("Enter your pairing code")
        press("Pair this phone")
        see("Type the code your computer shows.")
    }

    private fun phone(paired: Boolean): Phone {
        val signIn = SignIn("token", computer = ConnectComputer("k", "Studio Mac"), email = "jo@acme.example".takeIf { !paired })
        return Phone(account, Stage.Open(signIn, signIn.computer!!, Computer(RpcClient { TableComputer(emptyMap()) })), "0.1.0", Appearance(platform.settings), platform)
    }

    @Test
    fun refused() = everyLook("blocked", { ReachScreen(phone(false), ConnectionState.Blocked(Problem.REFUSED)) }) {
        see("The computer refused this phone")
        see("Choose another computer")
    }

    /** Signing in again forgets nothing, so nobody is asked whether to sign out. */
    @Test
    fun signedOutFromBefore() {
        val blocked = ConnectionState.Blocked(Problem.SIGNED_OUT)
        everyLook("signed-out", { ReachScreen(phone(false), blocked) }) {
            see("Older sign-ins end when a device is removed from your account")
            see("Nothing on this phone was deleted.")
        }
        runBlocking { platform.secrets.set(Account.SIGN_IN, "what it had") }
        onPhone(content = { Themed(TestLook.DARK) { ReachScreen(phone(false), blocked) } }) {
            press("Sign in again")
            waitFor("the sign-in") { account.stage == Stage.SignedOut }
            assertFalse(has("Sign out?"))
            assertEquals("what it had", runBlocking { platform.secrets.get(Account.SIGN_IN) })
        }
    }

    @Test
    fun aComputerThatIsOff() = onPhone(content = { Themed(TestLook.DARK) { ReachScreen(phone(true), ConnectionState.Waiting(Problem.COMPUTER_OFFLINE)) } }) {
        see("Your computer is offline")
        picture("offline")
        assertFalse(has("Choose another computer"))
        press("Forget this computer")
        see("To come back you need a new code from the computer.")
        picture("forget-sheet")
        check("forget")
    }

    @Test
    fun aFirstBotNeedsAToolThatIsSignedIn() {
        fun tool(id: String, label: String, more: String) = """{"harness":"$id","label":"$label","state":"connected","program":"$id"$more}"""
        val none = ANSWERS + mapOf("companies.list" to """{"companies":[]}""", "harness.list" to """{"harnesses":[]}""")
        openApp(none) {
            see("You need an account for the tool.")
            press("Open Agent tools")
            see("Only a tool you connect runs them.")
        }
        openApp(none + ("harness.list" to """{"harnesses":[${tool("claude_code", "Claude Code", ""","check":{"checked_at":1,"sign_in":"not_signed_in"}""")},
            ${tool("codex", "Codex", ""","check":{"checked_at":1,"sign_in":"signed_in"}""")}]}""")) {
            see("It answers with Codex. It writes to you first.")
        }
    }

    @Test
    fun aComputerWithoutACompany() = openApp(ANSWERS + ("companies.list" to """{"companies":[]}""")) {
        see("Start with one bot")
        picture("knowledge-no-company")
        press("Only a company")
        see("Create your first company")
        picture("knowledge-first-blank")
    }
}
