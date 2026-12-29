package app.zerohead.mobile.lib

import kotlin.test.*

class InboxPreviewTest {
    @Test
    fun aQuestionStaysVisibleBelowTheIntroduction() {
        val ask = "Should we launch at $29 or $49?"
        val body = "### Pricing decision\n\nWe compared two launch tiers.\n\n$ask\n\n### Background\n- Competitor A charges $39."
        assertEquals(InboxPreview("We compared two launch tiers. $ask", true), inboxPreview(body, "Pricing decision", true))
        for (title in listOf("Summary", "Pricing decision", "Pricing decision — Q4")) {
            assertEquals(InboxPreview(ask, true), inboxPreview("### $title\n\n$ask", "Pricing decision", true))
        }
        assertEquals(InboxPreview("", false), inboxPreview("**Check launch post.**", "Check launch post", false))
        assertEquals(InboxPreview("Diff", true), inboxPreview("```diff\ndiff --git a/a b/a\n+x\n```", "", false))
    }

    @Test
    fun boilerplateIsNotPartOfTheFirstSentence() {
        for (prefix in listOf("TL;DR: ", "TL; DR: ", "### Summary\n\n**Status:** ", "FYI — ", "Auth fix: ")) {
            assertEquals(InboxPreview("Fixed the auth race.", true), inboxPreview(prefix + "Fixed the auth race.", "Auth fix", false))
        }
        for (lead in listOf("Released v0.15.2 for Linux and macOS.", "Hi! Quick update on launch.",
            "Supports e.g. GitHub, i.e. PRs, vs. manual runs, etc. in CI.", "Context-aware routing passed.")) {
            assertEquals(InboxPreview(lead, true), inboxPreview("$lead Smoke tests passed.", "", false))
        }
    }

    @Test
    fun aLongLeadBreaksBetweenWordsOrWholeCharacters() {
        for ((needs, limit) in listOf(false to 120, true to 180)) {
            val words = inboxPreview("word ".repeat(80), "", needs)
            assertTrue(words.more && words.text.length <= limit + 1 && words.text.endsWith("word…"))
            assertEquals("x" + "🚀".repeat(limit - 1) + "…", inboxPreview("x" + "🚀".repeat(200), "", needs).text)
        }
    }
}
