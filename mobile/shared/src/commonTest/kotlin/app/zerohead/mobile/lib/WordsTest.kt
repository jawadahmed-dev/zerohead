package app.zerohead.mobile.lib

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

class WordsTest {
    private val now = 1_796_040_000_000

    @Test
    fun timesInWords() {
        assertEquals("12:00", clockTime(now, now, TimeZone.UTC))
        assertEquals("29 Nov 12:00", clockTime(now - 86_400_000, now, TimeZone.UTC))
        assertEquals("Just started", shortDuration(now - 59_000, now))
        assertEquals("1 h 5 min", shortDuration(now - 65 * 60_000, now))
        assertEquals("1 minute ago", agoWords(now - 60_000, now))
        assertEquals("2 days ago", agoWords(now - 2 * 86_400_000, now))
        assertEquals("1 December", utcDay(utcMonthStart(now, 1)))
        assertEquals("1 January", utcDay(utcMonthStart(now, 2)))
    }

    @Test
    fun whyARunFailed() {
        assertEquals("rate limited", errorFirst("exited with code 1: \n  rate limited\nmore"))
        assertEquals("The tool went away.", errorFirst("the tool  went away"))
        assertEquals("", errorFirst(null))
        assertEquals("Ada, Bo and Cy", nameList(listOf("Ada", "Bo", "Cy")))
    }

    /** As `plainLine` of the web, with its cases. */
    @Test
    fun markdownAsOnePlainLine() {
        assertEquals("Nordic Parts is cheapest, at 12.40 each. See the list.", plainLine("**Nordic Parts** is _cheapest_, at `12.40` each. See [the list](https://acme.example/a_(b))."))
        assertEquals("Done Prices compared Letter sent Next: wait order", plainLine("## Done\r\n\n- **Prices** compared\n- [x] Letter sent\n\n---\n1. Next: ~~wait~~ order"))
        assertEquals("Who, Price Nordic, 12.40", plainLine("| Who | Price |\n|---|---|\n| **Nordic** | 12.40 |"))
        assertEquals("Changed __init__.py and snake_case_name, 2 * 3 * 4.", plainLine("Changed `__init__.py` and snake_case_name, 2 * 3 * 4."))
        assertEquals("Run this: ls **/*.ts Then stop.", plainLine("Run this:\n```sh\nls **/*.ts\n```\nThen **stop**."))
        assertEquals("", plainLine(""))
    }

    @Test
    fun anInboxPreviewHasNoMarks() {
        assertEquals("Blue is two weeks faster, and cheaper.", inboxPreview("# Colour\n\n- Blue is **two weeks** faster,\n- and *cheaper*.\n\nMore below.", "Colour", false).text)
        assertEquals("Code snippet", inboxPreview("```\nls\n```", "Look", false).text)
    }
}
