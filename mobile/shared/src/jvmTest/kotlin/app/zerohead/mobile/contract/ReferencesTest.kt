package app.zerohead.mobile.contract

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A `::name` of a function inside a composable equals every other `::name` of it, whatever the two
 * captured. So Compose sees no change and keeps the first one, and a button goes on doing what it did
 * when the screen came up: Enter in the search box did nothing, because the box had been empty then. A
 * lambda, `{ name() }`, is made again when something in it changes.
 */
class ReferencesTest {
    private val local = Regex("""^\s+(?:suspend |inline )*fun (?:<[^>]*> )?(\w+)\s*\(""")
    private val top = Regex("""^(?:(?:private|internal|public|actual|expect|suspend|inline|override) )*(fun|class|object|interface|enum class|data class|sealed interface|sealed class|data object|value class)\b""")
    private val reference = Regex("""(?<![\w.)\]])::([a-z]\w*)\b""")

    @Test
    fun noComposableHandsOnAReferenceToAFunctionInsideIt() {
        val files = listOf("src", "../desktopApp/src", "../androidApp/src").flatMap { File(it).walk() }
            .filter { it.extension == "kt" && "Test" !in it.path }
        assertTrue(files.size > 100, "the sources are where this test looks")
        assertEquals(emptyList(), files.flatMap(::found))
    }

    /** `go` takes anything, so only the press itself says that `go(ProjectsRoute)` is no place, and it ends the app. */
    @Test
    fun aPlaceWithArgumentsIsNeverGivenWithoutThem() {
        val files = File("src/commonMain").walk().filter { it.extension == "kt" }.associateWith { it.readText() }
        val routes = files.values.flatMap { Regex("""data class (\w+Route)\(""").findAll(it).map { found -> found.groupValues[1] } }
        assertTrue(routes.size > 20, "$routes")
        val bare = Regex("""\b(?:go|replace|start|open|navigate)\((?:[^()]*, )?(${routes.joinToString("|")})\s*[,)]""")
        assertEquals(emptyList(), files.flatMap { (file, text) -> text.lines().filter(bare::containsMatchIn).map { "${file.name}: ${it.trim()}" } })
    }

    private fun found(file: File): List<String> {
        val lines = file.readLines()
        val found = mutableListOf<String>()
        var composable = false
        var inside = setOf<String>()
        for ((at, line) in lines.withIndex()) {
            if (top.containsMatchIn(line)) {
                composable = "fun" in line.substringBefore('(') && lines.subList(0, at).asReversed().takeWhile { it.startsWith("@") || it.startsWith(" *") || it.startsWith("/**") }.any { it.startsWith("@Composable") }
                inside = emptySet()
            }
            local.find(line)?.let { inside = inside + it.groupValues[1] }
            if (composable) reference.findAll(line).filter { it.groupValues[1] in inside }.forEach { found += "${file.name}:${at + 1} ${it.value}" }
        }
        return found
    }
}
