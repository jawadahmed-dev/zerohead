package app.zerohead.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What decides whether an update stays (`crates/update/src/desktop.rs`, `probe`). When it fails for a reason
 * that has nothing to do with the update, no app is ever updated again, so it is run here as the updater does.
 */
class CheckTest {
    @Test
    fun theCheckOfAnUpdatePassesWithoutAWindow() {
        val folder = Files.createTempDirectory("check")
        val said = folder.resolve("said").toFile()
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val process = ProcessBuilder(java, "-Dzerohead.version=1.2.3", "-cp", System.getProperty("java.class.path"), "app.zerohead.desktop.MainKt", "--check", "--offscreen", "1.2.3")
            .apply { environment() += mapOf("ZEROHEAD_HOME" to "$folder/data", "ZEROHEAD_APP_HOME" to "$folder") }
            .redirectErrorStream(true).redirectOutput(said).start()
        assertTrue(process.waitFor(120, TimeUnit.SECONDS), "it never ends")
        assertEquals(0, process.exitValue(), said.readText())
        assertEquals("1.2.3", Files.readString(folder.resolve("ready")))
    }
}
