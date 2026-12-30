package app.zerohead.mobile.desktop

import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.platform.TrialNumbers
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking

class MacTrialTest {
    @Test
    fun theServiceCannotInheritTheOldHome() {
        val temp = Files.createTempDirectory("trial")
        try {
            val trial = MacTrial(temp, "https://trial.example")
            val builder = ProcessBuilder("unused")
            val env = builder.environment()
            env.putAll(mapOf("ZEROHEAD_HOME" to "/old", "ZEROHEAD_SERVICE_NAME" to "zerohead", "ZEROHEAD_PORT" to "4747", "ZEROHEAD_SERVICE_FROM_APP" to "1"))
            trial.prepare(builder)
            assertEquals(trial.user.toString(), env["HOME"])
            assertEquals(trial.data.toString(), env["ZEROHEAD_HOME"])
            assertEquals(trial.bin.toString(), env["ZEROHEAD_INSTALL_DIR"])
            assertEquals("zerohead-trial-devices", env["ZEROHEAD_SERVICE_NAME"])
            assertEquals("47937", env["ZEROHEAD_PORT"])
            assertEquals("https://trial.example", env["ZEROHEAD_CONNECT_URL"])
            assertFalse("ZEROHEAD_SERVICE_FROM_APP" in env)
            if (Os.now != Os.WINDOWS) {
                Files.createSymbolicLink(trial.data, temp.resolve("old"))
                assertFailsWith<IllegalStateException> { trial.prepare(builder) }
                Files.delete(trial.data)
            }
        } finally { temp.toFile().deleteRecursively() }
    }

    @Test
    fun firstAndLatestAreOneReadingPerStart() = runBlocking {
        val settings = MemoryPlatform().settings
        var now = 321L
        val first = TrialNumbers(settings, { now }) { "18 MiB" }
        first.ready()
        now = 567L
        first.ready()
        assertEquals("Today: first 321 ms, latest 321 ms. App memory: 18 MiB.", first.line())
        val next = TrialNumbers(settings, { now }) { "25 MiB" }
        next.ready()
        assertEquals("Today: first 321 ms, latest 567 ms. App memory: 25 MiB.", next.line())
    }
}
