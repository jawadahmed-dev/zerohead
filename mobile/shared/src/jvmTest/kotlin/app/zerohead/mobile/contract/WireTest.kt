package app.zerohead.mobile.contract

import app.zerohead.mobile.data.Levels
import app.zerohead.mobile.repo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Methods, events and levels by the names the computer has. It reads the sources, so no list is kept. */
class WireTest {
    private val sources = repo.resolve("mobile/shared/src/commonMain/kotlin/app/zerohead/mobile")

    private fun texts(folder: String) = sources.resolve(folder).walk().filter { it.extension == "kt" }.associate { it.name to it.readText() }

    private fun String.names(pattern: String) = Regex(pattern).findAll(this).map { it.groupValues[1] }.toSet()

    @Test
    fun everyModelHasAContract() {
        val models = texts("model").values.flatMap { it.names("@Serializable\\s+data class (\\w+)") }.toSet()
        assertTrue(models.size > 40, "found only $models")
        val checked = repo.resolve("mobile/shared/src/jvmTest").walk().filter { it.extension == "kt" }.flatMap { it.readText().names("(\\w+)\\.serializer\\(\\)") }.toSet()
        assertEquals(emptySet(), models - checked, "in no contract")
    }

    @Test
    fun everyMethodExistsAndIsOfItsKind() {
        val methods = wireType("Methods")
        val mutating = repo.resolve("contract/methodKinds.ts").readText().substringAfter("MUTATING_METHODS").substringBefore("]);")
        val all = texts("data").values.joinToString("\n")
        val reads = all.names("\\bread\\(\"([a-z_]+\\.[a-z_]+)\"")
        val changes = all.names("\\bchange\\(\"([a-z_]+\\.[a-z_]+)\"")
        assertTrue(reads.size > 20 && changes.size > 10, "found only $reads and $changes")
        for (method in reads + changes) assertTrue("\"$method\"" in methods, "$method is not a method")
        for (method in all.names("\\bcall\\(\"([a-z_]+\\.[a-z_]+)\"")) assertTrue("\"$method\"" in methods, "$method is not a method")
        for (method in reads) assertTrue("\"$method\"" !in mutating, "$method changes something")
        for (method in changes) assertTrue("\"$method\"" in mutating, "$method only reads")
        // A method is named in `data/` only, so nothing is asked that is not checked here.
        for ((file, text) in texts("screens") + texts("shell")) assertEquals(emptySet(), text.names("\\b(?:read|change|call)\\(\"([a-z_]+\\.[a-z_]+)\""), file)
    }

    @Test
    fun everyEventExists() {
        val known = wireType("Event").names("\"event\": \"([a-z_.]+)\"") + wireType("InstallEvent").names("\"event\": \"([a-z_.]+)\"")
        val changes = texts("data").mapNotNull { (file, text) -> Regex("object \\w+Changes[\\s\\S]*?\n\\}").findAll(text).joinToString("") { it.value }.ifEmpty { null }?.let { file to it } }
        assertTrue(changes.size > 8, "found only ${changes.map { it.first }}")
        for ((file, text) in changes) {
            for (event in text.names("\"([a-z_]+\\.[a-z_]+)\"")) assertTrue(event in known, "$event in $file is not an event")
            for (start in text.names("startsWith\\(\"([a-z_.]+)\"")) assertTrue(known.any { it.startsWith(start) }, "no event of $file starts with $start")
        }
    }

    @Test
    fun theLevelsAreTheWebs() {
        val web = Regex("export const (\\w+_API_LEVEL) = (\\d+)").findAll(repo.resolve("contract/apiLevels.ts").readText()).associate { it.groupValues[1] to it.groupValues[2].toInt() }
        val here = Regex("const val (\\w+_API_LEVEL) = (\\d+)").findAll(sources.resolve("data/Levels.kt").readText()).associate { it.groupValues[1] to it.groupValues[2].toInt() }
        assertTrue(here.size >= 2, "found only $here")
        for ((name, level) in here) assertEquals(web[name], level, name)
        assertTrue(Levels(79).hasBotCharacter && !Levels(79).hasRemoteSettings && Levels(80).hasRemoteSettings)
    }
}
