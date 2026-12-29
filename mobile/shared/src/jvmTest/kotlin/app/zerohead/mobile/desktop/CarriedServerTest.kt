package app.zerohead.mobile.desktop

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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

class CarriedServerTest {
    private val asked = mutableListOf<List<String>>()
    private val opened = mutableListOf<String>()

    private fun server(os: Os = Os.WINDOWS, vararg answers: Commands.Printed?): CarriedServer {
        val left = answers.toMutableList()
        return CarriedServer(Path.of("/app/zerohead"), os, { command, _ -> asked += command; left.removeFirst() }) { opened += it }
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
