package app.zerohead.desktop

import app.zerohead.mobile.desktop.DesktopProduct
import app.zerohead.mobile.desktop.Os
import java.awt.Color
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is around the window: the start at login, the links and the one window. */
class AroundTheWindowTest {
    private val home: Path = Files.createTempDirectory("zh")
    private val program = "/opt/my \"own\" \$apps/100%/zerohead"

    private fun entry(os: Os, config: Path? = null) = LoginEntry(program, os, home, config) { error("reg was run") }

    @Test
    fun linuxGetsAnEntryAndLosesItAgain() {
        for ((config, folder) in listOf(null to home.resolve(".config"), home.resolve("cfg") to home.resolve("cfg"))) {
            val login = entry(Os.LINUX, config)
            val file = folder.resolve("autostart/${DesktopProduct.ID}.desktop")
            assertFalse(login.on)
            login.set(true)
            assertTrue(login.on)
            val said = Files.readAllLines(file)
            assertEquals("[Desktop Entry]", said.first())
            // The value is unescaped once as a string of the file and once as a word in quotes.
            assertTrue("""Exec="/opt/my \\"own\\" \\${'$'}apps/100%%/zerohead" --hidden""" in said, said.joinToString("\n"))
            login.set(false)
            assertFalse(Files.exists(file))
            assertFalse(login.on)
            login.set(false)
        }
    }

    @Test
    fun aMacGetsAnAgentAndLosesItAgain() {
        val login = LoginEntry("/Applications/A & B.app/Contents/MacOS/zerohead", Os.MAC, home, null) { error("reg was run") }
        val file = home.resolve("Library/LaunchAgents/${DesktopProduct.ID}.plist")
        login.set(true)
        val said = Files.readString(file)
        assertTrue("<string>/Applications/A &amp; B.app/Contents/MacOS/zerohead</string><string>--hidden</string>" in said, said)
        assertTrue("<key>RunAtLoad</key><true/>" in said)
        login.set(false)
        assertFalse(login.on || Files.exists(file))
    }

    @Test
    fun windowsKeepsItInItsRegistry() {
        val asked = mutableListOf<List<String>>()
        var there = false
        val login = LoginEntry("""C:\Users\Ana Maria\zerohead.exe""", Os.WINDOWS, home, null) { said ->
            asked += said
            when (said.first()) {
                "add" -> there = true
                "delete" -> there = false
            }
            if (said.first() == "query" && !there) 1 else 0
        }
        assertFalse(login.on)
        login.set(true)
        assertTrue(login.on)
        val add = asked.single { it.first() == "add" }
        assertEquals("""HKCU\Software\Microsoft\Windows\CurrentVersion\Run""", add[1])
        assertEquals("""\"C:\Users\Ana Maria\zerohead.exe\" --hidden""", add[add.indexOf("/d") + 1])
        login.set(false)
        assertFalse(login.on)
        assertTrue(asked.all { DesktopProduct.ID in it })
        assertNull(login.file)
    }

    /** On a real Windows, with its own `reg` and a name nobody else has. The value is what Windows will run. */
    @Test
    fun aRealRegistryTakesIt() {
        if (Os.now != Os.WINDOWS) return
        val login = LoginEntry("""C:\Users\Ana Maria\zerohead.exe""")
        try {
            login.set(true)
            assertTrue(login.on)
            val said = ProcessBuilder("reg", "query", """HKCU\Software\Microsoft\Windows\CurrentVersion\Run""", "/v", DesktopProduct.ID).start().inputStream.bufferedReader().readText()
            assertTrue(""""C:\Users\Ana Maria\zerohead.exe" --hidden""" in said, said)
        } finally {
            login.set(false)
        }
        assertFalse(login.on)
    }

    @Test
    fun aLinkOpensItsPlaceAndAStrangeOneNothing() {
        val scheme = "${DesktopProduct.SCHEME}://"
        assertEquals("/tasks/01jx-9_a", linkOf(listOf("${scheme}tasks/01jx-9_a")))
        assertEquals("/tasks/t1", linkOf(listOf("--hidden", "${scheme.uppercase()}tasks/t1/")))
        assertEquals("/chats/a1/ch1", linkOf(listOf("--open", "/chats/a1/ch1")))
        assertEquals("/", linkOf(listOf(scheme)))
        for (strange in listOf(
            "tasks/../../etc/passwd", "tasks/t1?token=x", "tasks/t1#x", "tasks//t1", "/tasks/t1", "settings/tools", "pay/now", "tasks/%2e%2e", "tasks/a b",
            "tasks/a/b/c", "file:///etc/passwd", "tasks/" + "x".repeat(400), "tasks/t1\nx",
        )) assertNull(linkOf(listOf(scheme + strange)), strange)
        for (args in listOf(emptyList(), listOf("--open"), listOf("--open", "tasks/t1"), listOf("--open", "//evil.example/x"), listOf("https://zerohead.app/tasks/t1"), listOf("tasks/t1"))) assertNull(linkOf(args), "$args")
    }

    @Test
    fun aSecondStartTellsTheFirstOne() {
        val folder = Files.createTempDirectory("zh")
        val first = assertNotNull(OneWindow.take(folder))
        val told = LinkedBlockingQueue<String>()
        first.listen { told += it ?: "nothing" }
        assertNull(OneWindow.take(folder, "/tasks/t1"))
        assertEquals("/tasks/t1", told.poll(10, TimeUnit.SECONDS))
        assertNull(OneWindow.take(folder))
        assertEquals("nothing", told.poll(10, TimeUnit.SECONDS))
        first.close()
        assertNotNull(OneWindow.take(folder)).close()
    }

    @Test
    fun theIconHasADotOnlyWhenSomethingNeedsTheOwner() {
        fun corner(needs: Boolean) = SystemDesk.picture(needs).resolutionVariants.map { it as BufferedImage }.map { Color(it.getRGB(it.width - it.width / 4, it.width / 4), true) }
        val marked = corner(true)
        assertTrue(marked.all { it == Color(0xff, 0x6b, 0x2c) }, "$marked")
        assertNotEquals(marked, corner(false))
    }
}
