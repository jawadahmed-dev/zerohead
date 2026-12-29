package app.zerohead.mobile.lib

import kotlin.test.Test
import kotlin.test.assertEquals

class DictationTest {
    @Test
    fun theCaretFollowsTheSpokenWordsBeforeAnyExtraSpace() {
        assertEquals("Hello world" to 11, insertDictation("", 0, 0, "  Hello world  "))
        for (before in listOf("Already written", "Already written ")) {
            assertEquals("Already written more context" to 28, insertDictation(before, before.length, before.length, "more context"))
        }
        assertEquals("Hello brave World" to 11, insertDictation("HelloWorld", 5, 5, "brave"))
        assertEquals("Hello world" to 5, insertDictation("world", 0, 0, "Hello"))
        assertEquals("Say bar baz now" to 11, insertDictation("Say foo now", 4, 7, "bar baz"))
        assertEquals("Say bar now" to 7, insertDictation("Say foo now", 7, 4, "bar"))
        assertEquals("Keep me" to 4, insertDictation("Keep me", 4, 2, "  \n  "))
    }

    @Test
    fun punctuationAndNewlinesStayAgainstTheWords() {
        assertEquals("Hello world." to 11, insertDictation("Hello.", 5, 5, "world"))
        assertEquals("Hello, world!" to 13, insertDictation("Hello", 5, 5, ", world!"))
        assertEquals("(note)" to 5, insertDictation("()", 1, 1, "note"))
        assertEquals("[item]" to 5, insertDictation("[]", 1, 1, "item"))
        assertEquals("First line\ninserted Second line" to 19, insertDictation("First line\nSecond line", 11, 11, "inserted"))
    }
}
