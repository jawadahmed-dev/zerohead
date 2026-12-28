package app.zerohead.mobile.lib

import app.zerohead.mobile.model.UsageWindow
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/** The cases of `web/src/lib/subscriptions.test.ts`. */
class SubscriptionsTest {
    private fun at(text: String) = Instant.parse("$text:00Z").toEpochMilliseconds()
    private val now = at("2026-01-14T10:00")
    private val today = at("2026-01-14T14:00")
    private val friday = at("2026-01-16T09:00")
    private fun window(used: Double, resets: Long?, adapter: String = "claude_code") = UsageWindow(adapter, "$used", used, resets, now - 60_000)
    private fun left(vararg windows: UsageWindow) = windowsLeft(windows.toList(), now, TimeZone.UTC)

    @Test
    fun everyRunningWindowTheOneThatEndsFirstInFront() {
        assertEquals(
            listOf(
                SubscriptionLeft("claude_code", "Claude", listOf(WindowLeft(95, "14:00"), WindowLeft(28, "Friday"))),
                SubscriptionLeft("codex", "ChatGPT", listOf(WindowLeft(90, "14:00"))),
            ),
            left(window(10.0, today, "codex"), window(71.2, friday), window(5.0, today)),
        )
    }

    @Test
    fun nothingIsMadeUp() {
        assertEquals(emptyList(), left(window(100.0, now), window(99.0, null), window(30.0, now - 1)))
    }

    @Test
    fun neverMoreThanIsThere() {
        assertEquals(listOf(0, 0, 0, 100, 100), listOf(99.5, 100.0, 130.0, 0.0, -4.0).map { left(window(it, today))[0].windows[0].left })
    }
}
