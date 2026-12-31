package app.zerohead.mobile.desktop

import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

class CarriedServerTest {
    private val asked = mutableListOf<List<String>>()
    private val opened = mutableListOf<String>()

    private fun server(os: Os = Os.WINDOWS, vararg answers: Commands.Printed?): CarriedServer {
        val left = answers.toMutableList()
        return CarriedServer(Path.of("/app/zerohead"), os, { command, _ -> asked += command; left.removeFirst() }, { command -> asked += command; inside[command.drop(1)]?.encodeToByteArray() }) { opened += it }
    }

    /** What `wsl.exe` says to these words. */
    private val inside = mutableMapOf<List<String>, String>()

    @Test
    fun onlyTheTrialAsksItsOwnLinuxProgram() = runBlocking {
        val env = mapOf("ZEROHEAD_TRIAL_PROGRAM" to "/home/test/trial/bin/zerohead", "ZEROHEAD_HOME" to "/home/test/trial/data", "ZEROHEAD_TRIAL_DISTRO" to "Ubuntu")
        assertNull(WslTrial.from(false, env::get))
        assertNull(WslTrial.from(true, (env + ("ZEROHEAD_HOME" to "/home/test/.local/share/zerohead"))::get))
        for (bad in listOf("relative", "/with space", "/a;command", "/a/../b", "/a\n")) {
            for (key in listOf("ZEROHEAD_TRIAL_PROGRAM", "ZEROHEAD_HOME")) assertNull(WslTrial.from(true, (env + (key to bad))::get))
        }
        val trial = checkNotNull(WslTrial.from(true, env::get))
        val programs = Programs { asked += it; null }
        assertNull(WslAccess("Ubuntu", programs, trial).read())
        assertNull(WslAccess.version("Ubuntu", programs, trial))
        val command = listOf("wsl.exe", "-d", "Ubuntu", "-e", "/home/test/trial/bin/zerohead", "--home", "/home/test/trial/data")
        assertEquals(listOf(command + listOf("access", "--json"), command + "--version"), asked)
    }

    private fun status(rest: String) = Commands.Printed(0, """{"ok":true,"version":"0.42.0","address":"http://localhost:4747","home":"/data",$rest}""")
    private val old = """{"path":"/bin/zerohead","version":"0.41.0"}"""

    @Test
    fun whatIsHereAlready() = runBlocking {
        val older = Already.Older("0.41.0", "/bin/zerohead", "/data", "http://localhost:4747")
        for ((said, there) in listOf<Pair<String, Already?>>(
            """"service":"not_installed","running":false,"answers":null""" to null,
            """"service":"installed","running":true,"ours":true,"answers":"0.41.0","program":$old,"runs":$old""" to older,
            // It runs, and does not answer yet.
            """"service":"installed","running":true,"ours":false,"answers":null,"runs":$old""" to older,
            // The service runs one from another folder.
            """"service":"installed","running":true,"ours":true,"answers":"0.9.0","program":$old,"runs":{"path":"/opt/zerohead","version":"0.9.0"}""" to Already.Older("0.9.0", "/opt/zerohead", "/data", "http://localhost:4747"),
            """"service":"installed","running":true,"ours":true,"answers":"0.42.0","runs":{"path":"/bin/zerohead","version":"0.42.0"}""" to null,
            """"service":"installed","running":true,"ours":true,"answers":"0.100.0","runs":{"path":"/bin/zerohead","version":"0.100.0"}""" to null,
            """"service":"installed","running":false,"answers":null,"runs":$old""" to Already.Stopped(older = true),
            """"service":"installed","running":false,"answers":null,"runs":null""" to Already.Stopped(older = false),
            """"service":"not_installed","running":false,"answers":"0.41.0"""" to Already.ByHand("0.41.0"),
        )) assertEquals(there, server(Os.LINUX, status(said)).look(), said)
        assertNull(server(Os.LINUX, null).look())
        assertNull(server(Os.LINUX, Commands.Printed(1, """{"ok":false,"error":"No."}""")).look())
    }

    @Test
    fun whatIsInLinuxOnWindows() = runBlocking {
        inside[listOf("-l", "-q")] = "Debian\nUbuntu\n"
        inside[listOf("-d", "Ubuntu", "-e", "sh", "-lc", "zerohead --version 2>/dev/null || ~/.local/bin/zerohead --version 2>/dev/null")] = "Welcome\nzerohead 0.41.0\n"
        val nothing = """"service":"not_installed","running":false,"answers":"""
        assertEquals(Already.InLinux("Ubuntu", "0.41.0", true, "http://localhost:4747"), server(Os.WINDOWS, status("$nothing\"0.41.0\"")).look())
        assertEquals(Already.InLinux("Ubuntu", "0.41.0", true, null), server(Os.WINDOWS, status("${nothing}null")).look())
        // One that Windows itself runs comes first.
        assertTrue(server(Os.WINDOWS, status(""""service":"installed","running":true,"ours":true,"answers":"0.41.0","runs":$old""")).look() is Already.Older)
        assertEquals(Already.Stopped(older = true), server(Os.WINDOWS, status(""""service":"installed","running":false,"answers":null,"runs":$old""")).look())
        // While the one in Linux answers, starting the other one would not help.
        assertTrue(server(Os.WINDOWS, status(""""service":"installed","running":false,"answers":"0.41.0","runs":$old""")).look() is Already.InLinux)
    }

    /** Its own program does it, so no command of ours stops anything. */
    @Test
    fun theOlderOneUpdatesItself() = runBlocking {
        val older = Already.Older("0.41.0", "/bin/zerohead", "/data", "http://localhost:4747")
        val steps = mutableListOf<UpdateStep>()
        val out = "0.42.0 is available.\nAsked the zerohead service to update. It goes on if you stop waiting (Ctrl-C).\nChecking for a release.\nDownloading 0.42.0.\nWaiting for the runs going to end before updating to 0.42.0. New runs wait.\nRestarting zerohead to finish the update to 0.42.0.\nUpdated to 0.42.0.\n"
        server(Os.LINUX, Commands.Printed(0, out)).update(older) { steps += it }
        assertEquals(UpdateStep.entries.toList(), steps.toList())
        assertEquals(listOf("/bin/zerohead", "--home", "/data", "update"), asked.single())
        for ((said, words) in listOf<Pair<Commands.Printed?, String>>(
            Commands.Printed(0, "Up to date.\n") to "It found no newer version for this computer yet.",
            Commands.Printed(1, "", "Error: Could not reach zerohead.app.\n") to "Check your internet connection",
            Commands.Printed(1, "", "Error: The zerohead service did not answer, so nothing was changed. Is it running? (systemctl --user status zerohead)\n") to "It could not be updated. zerohead 0.41.0 runs on as before",
            Commands.Printed(1, "", "Error: zerohead did not answer as 0.42.0 in time. `zerohead status` says what runs\n") to "does not answer yet",
            Commands.Printed(1, "", "Error: zerohead is in a folder this user cannot change. Update it the way it was installed.\n") to "It could not be updated: zerohead is in a folder this user cannot change.",
            null to "open http://localhost:4747, then Settings, then Updates",
        )) {
            val error = assertFailsWith<SetUpFailed> { server(Os.LINUX, said).update(older) {} }.message.orEmpty()
            assertTrue(words in error, error)
            assertFalse("systemctl" in error || "`" in error, error)
        }
    }

    @Test
    fun theRealProgramIsFollowed() = runBlocking {
        if (Os.now == Os.WINDOWS) return@runBlocking
        val lines = mutableListOf<String>()
        val done = Commands.Real.follow(listOf("/bin/sh", "-c", "echo one; echo two; echo 'Error: no' >&2; exit 3")) { lines += it }
        assertEquals(listOf("one", "two"), lines)
        assertEquals(3 to "Error: no", done?.code to done?.errors?.trim())
        assertNull(Commands.Real.follow(listOf("/there/is/nothing")) {})
        Unit
    }

    @Test
    fun installingSaysWhatTheProgramSaid() = runBlocking {
        val good = """noise
            |{"ok":true,"version":"0.42.0","service":"installed","running":true,"git":{"found":false,"path":null}}
            |""".trimMargin()
        assertFalse(server(Os.LINUX, Commands.Printed(0, good)).install().hasGit)
        assertEquals(listOf("service", "install", "--from-app", "--json"), asked.single().drop(1))
        for ((said, words) in listOf(
            Commands.Printed(1, """{"ok":false,"error":"The port is taken."}""") to "The port is taken.",
            Commands.Printed(0, """{"ok":true,"service":"no_manager","reason":"systemd is not running"}""") to "This computer has nothing that keeps zerohead running in the background: systemd is not running.",
            Commands.Printed(101, "panic") to "zerohead could not be set up. Try again, or install the app again.",
            null to "zerohead did not say whether it was set up. Try again.",
        )) assertEquals(words, assertFailsWith<SetUpFailed> { server(Os.LINUX, said).install() }.message)
    }

    /** Any doubt means that it is still there. */
    @Test
    fun itIsGoneOnlyWithoutServiceAndProgram() = runBlocking {
        for ((said, gone) in listOf(
            """{"ok":true,"service":"not_installed","running":false,"answers":null,"program":null,"git":{"found":true}}""" to true,
            """{"ok":true,"service":"not_installed","answers":null,"program":{"path":"/home/jo/.local/bin/zerohead","version":"0.41.0"}}""" to false,
            """{"ok":true,"service":"not_installed","answers":"0.42.0","program":null}""" to false,
            """{"ok":true,"service":"installed","running":false,"answers":null,"program":null}""" to false,
            """{"ok":true,"service":"no_manager","reason":"systemd is not running","answers":null,"program":null}""" to false,
            """{"ok":false,"error":"The service could not be read."}""" to false,
            "panic" to false,
        )) assertEquals(gone, server(Os.LINUX, Commands.Printed(0, said)).isGone(), said)
        assertFalse(server(Os.LINUX, null).isGone())
    }

    @Test
    fun gitForEachSystem() = runBlocking {
        assertNull(server(Os.LINUX).installGit)
        assertNull(server(Os.WINDOWS, Commands.Printed(0, "")).installGit!!())
        assertTrue("Git’s website is open" in server(Os.WINDOWS, Commands.Printed(1, "")).installGit!!().orEmpty())
        assertEquals("https://git-scm.com/downloads/win", opened.single())
        assertTrue("Press Install there" in server(Os.MAC, null).installGit!!().orEmpty())
        assertTrue(server(Os.MAC, Commands.Printed(0, """{"ok":true,"git":{"found":true}}""")).hasGit())
    }
}

class LoopbackSignInTest {
    private fun get(address: String): Int = (URI(address).toURL().openConnection() as HttpURLConnection).run { responseCode.also { disconnect() } }

    @Test
    fun theBrowserComesBack() = runBlocking {
        var opened = ""
        val signIn = LoopbackSignIn({ opened = it }, 1.minutes)
        val answer = async { signIn.ask { to -> "https://connect.example/sign-in/google?$to&state=s" } }
        while (opened.isEmpty()) delay(5.milliseconds)
        assertTrue(opened.startsWith("https://connect.example/sign-in/google?to=desktop&port="))
        val port = opened.substringAfter("port=").substringBefore('&')
        // Whatever else asks gets nothing, and it goes on waiting.
        assertEquals(404, get("http://127.0.0.1:$port/favicon.ico"))
        assertFalse(answer.isCompleted)
        assertEquals(200, get("http://127.0.0.1:$port/signed-in?code=c&state=s"))
        assertEquals("http://127.0.0.1:$port/signed-in?code=c&state=s", answer.await())
        assertFailsWith<java.io.IOException> { get("http://127.0.0.1:$port/signed-in?code=c&state=s") }
        Unit
    }

    @Test
    fun itStops() = runBlocking {
        var opened = ""
        val signIn = LoopbackSignIn({ opened = it }, 1.minutes)
        val answer = async { signIn.ask { it } }
        while (opened.isEmpty()) delay(5.milliseconds)
        signIn.stop()
        assertNull(answer.await())
        assertNull(LoopbackSignIn({}, 20.milliseconds).ask { it })
        // Nobody waits any more, so the port is free.
        val waiting = async { signIn.ask { it } }
        delay(20.milliseconds)
        waiting.cancel()
        waiting.join()
    }
}
