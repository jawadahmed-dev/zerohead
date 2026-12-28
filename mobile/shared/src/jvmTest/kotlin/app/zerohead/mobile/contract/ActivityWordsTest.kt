package app.zerohead.mobile.contract

import app.zerohead.mobile.lib.ACTIVITY_WORDS
import app.zerohead.mobile.lib.RUN_ENDED
import app.zerohead.mobile.lib.LINK_WORDS
import app.zerohead.mobile.repo
import kotlin.test.Test
import kotlin.test.assertEquals

/** Tables of words that the web app has too. A new row there has to come here. */
class ActivityWordsTest {
    private fun table(file: String, name: String): String =
        Regex("const $name\\b[^=]*= \\{(.*?)\n\\};", RegexOption.DOT_MATCHES_ALL).find(repo.resolve("web/src/lib/$file").readText())!!.groupValues[1]

    private fun words(file: String, name: String): Map<String, String> =
        Regex("^ {2}\"?([a-z_.]+)\"?: \"([^\"]+)\",$", RegexOption.MULTILINE).findAll(table(file, name)).associate { it.groupValues[1] to it.groupValues[2] }

    @Test
    fun activity() {
        assertEquals(words("activityWords.ts", "WORDS"), ACTIVITY_WORDS)
        assertEquals(words("activityWords.ts", "RUN_ENDED"), RUN_ENDED)
    }

    @Test
    fun graphLinks() {
        val web = Regex("([a-z_]+): \\{ key: \"([^\"]+)\", out: \"([^\"]+)\", in: \"([^\"]+)\" \\}").findAll(table("companyGraph.ts", "LINK_WORDS"))
            .associate { it.groupValues[1] to it.groupValues.drop(2) }
        assertEquals(web, LINK_WORDS.mapValues { (_, words) -> listOf(words.key, words.from, words.to) })
    }
}
