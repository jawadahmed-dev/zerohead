package app.zerohead.mobile.desktop

import app.zerohead.mobile.platform.SettingsStore
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppUpdateTest {
    private val store = object : SettingsStore {
        val map = mutableMapOf<String, String?>()
        override fun get(name: String) = map[name]
        override fun set(name: String, value: String?) { map[name] = value }
    }

    @Test fun aLostAnswerCountsAcrossRestarts() {
        val hour = 3_600_000L
        fun start(time: Long) = UpdateAttempts(store).begin("0.42.0", time)
        assertTrue(start(0))
        assertFalse(start(hour - 1))
        assertTrue(start(hour))
        assertTrue(start(2 * hour))
        assertFalse(start(24 * hour - 1))
        assertTrue(start(24 * hour))
    }

    @Test fun oneQuestionAndNotNowSurvivesRestart() {
        val attempts = UpdateAttempts(store)
        assertTrue(attempts.offer("0.42.0", "0.42.0"))
        assertFalse(attempts.begin("0.42.0", 0))
        attempts.later("0.42.0")
        val next = UpdateAttempts(store)
        assertFalse(next.begin("0.42.0", 0))
        assertFalse(next.offer("0.43.0", "0.42.0"))
        assertTrue(next.begin("0.44.0", 0))
    }

    /** One download is about 100 MB. A version that cannot be put in place here is not fetched for ever. */
    @Test fun aVersionThatNeverWorksIsGivenUp() {
        val hour = 3_600_000L
        val downloads = (0L until 30 * 24).count { UpdateAttempts(store).begin("0.42.0", it * hour) }
        assertTrue(downloads <= 10, "$downloads downloads of one version in 30 days")
    }
}
