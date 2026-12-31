package app.zerohead.mobile.desktop

import app.zerohead.mobile.platform.SettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppUpdateTest {
    private val store = object : SettingsStore {
        val map = mutableMapOf<String, String?>()
        override fun get(name: String) = map[name]
        override fun set(name: String, value: String?) { map[name] = value }
        override fun forget(prefix: String) { map.keys.removeAll { it.startsWith(prefix) } }
    }

    @Test fun aLostAnswerCountsAcrossRestarts() {
        val hour = 3_600_000L
        fun start(time: Long) = UpdateAttempts(store).tries("0.42.0", time)
        assertTrue(start(0))
        assertFalse(start(hour - 1))
        assertTrue(start(hour))
        assertTrue(start(2 * hour))
        assertFalse(start(24 * hour))
        assertTrue(UpdateAttempts(store).gaveUp("0.42.0"))
        // The next version starts afresh, and nothing is kept of the one before.
        assertTrue(UpdateAttempts(store).tries("0.43.0", 24 * hour))
        assertFalse(UpdateAttempts(store).gaveUp("0.42.0") || UpdateAttempts(store).gaveUp("0.43.0"))
    }

    /** The app asks, and what came is tried. */
    private fun UpdateAttempts.tries(version: String, time: Long) = begin(version, time).also { if (it) count(version, time) }

    /** Switching the computer off while an update waits is the usual case, and no fault of the version. */
    @Test fun oneThatOpenedIsNotAFailedTry() {
        var time = 0L
        repeat(10) {
            val attempts = UpdateAttempts(store)
            assertTrue(attempts.tries("0.42.0", time))
            attempts.takeBack("0.42.0")
            assertFalse(attempts.begin("0.42.0", time + 1), "not again in the same hour, however often it connects")
            assertFalse(attempts.gaveUp("0.42.0"))
            time += 60_000
        }
    }

    /** The app was closed while the new one was tried. The next start goes on at once, and not an hour later. */
    @Test fun closingTheAppInTheMiddleIsNoFailedTry() {
        val attempts = UpdateAttempts(store)
        assertTrue(attempts.tries("0.44.0", 0))
        assertFalse(UpdateAttempts(store).begin("0.44.0", 8_000), "without a word it could have been a crash")
        attempts.takeBack("0.44.0")
        assertTrue(UpdateAttempts(store).begin("0.44.0", 8_000))
    }

    /** 250 MB over a slow line, cut off by the network, the time or the end of the app. It goes on for as long as it takes. */
    @Test fun aDownloadThatWasCutOffIsNotATry() {
        repeat(10) { assertTrue(UpdateAttempts(store).begin("0.42.0", it * 1_000L)) }
        assertTrue(store.map.isEmpty())
        val attempts = UpdateAttempts(store)
        assertTrue(attempts.begin("0.42.0", 0))
        assertFalse(attempts.begin("0.42.0", 1), "not twice in an hour while the app is open")
        repeat(2) { attempts.count("0.42.0", it * 3_600_000L) }
        assertTrue(attempts.isLast("0.42.0") && !attempts.gaveUp("0.42.0"))
    }

    @Test fun oneThatWasPutAsideIsNotTalkedAboutAgain() {
        repeat(3) { assertTrue(UpdateAttempts(store).tries("0.42.0", it * 3_600_000L)) }
        val attempts = UpdateAttempts(store)
        assertTrue(attempts.gaveUp("0.42.0"))
        attempts.later("0.42.0")
        assertFalse(attempts.gaveUp("0.42.0"))
    }

    /** One zerohead in Windows and one in Linux, and the app talks to both. */
    @Test fun theOldestZeroheadIsTheLimit() {
        val day = 24 * 3_600_000L
        val used = UsedServices(store)
        assertEquals(null, used.oldest(0))
        used.saw("here", "0.42.0", 0)
        used.saw("wsl/My Linux", "0.43.0", day)
        assertEquals("0.42.0" to "here", UsedServices(store).run { oldest(day) to oldestId(day) })
        used.saw("here", "0.100.0", 2 * day)
        assertEquals("0.43.0", used.oldest(2 * day))
        // A Linux that is not there any more does not hold the app back for ever.
        used.saw("here", "0.100.0", 40 * day)
        assertEquals("0.100.0", used.oldest(40 * day))
        assertTrue(compareVersions("0.9.10", "0.10.0") < 0 && compareVersions("1.0.0", "0.99.99") > 0 && compareVersions("dev", "0.0.1") < 0)
    }

    /** The app itself removed zerohead from Linux. Until a month is over it takes no update because of that one, and says nothing. */
    @Test fun aZeroheadThatWasRemovedIsNotWaitedFor() {
        val used = UsedServices(store)
        used.saw("here", "0.43.0", 0)
        used.saw("wsl/My Linux", "0.41.0", 0)
        DesktopState.forget(store, "wsl/My Linux")
        assertEquals("0.43.0", UsedServices(store).oldest(1))
    }

    /** The app is one version behind the zerohead it follows. What is given up is that app, and not the next one. */
    @Test fun triesAreCountedForTheAppAndNotForZerohead() {
        val hour = 3_600_000L
        fun attempts() = UpdateAttempts(store)
        assertEquals(null, attempts().before())
        repeat(2) {
            assertTrue(attempts().begin("0.44.0", it * hour))
            attempts().count("0.43.0", it * hour)
        }
        assertEquals("last=0.43.0", attempts().before())
        assertFalse(attempts().begin("0.45.0", 2 * hour - 1), "not twice in an hour, also when zerohead was updated")
        attempts().count("0.43.0", 2 * hour)
        assertEquals("skip=0.43.0", attempts().before())
        assertTrue(attempts().gaveUp("0.43.0") && !attempts().gaveUp("0.44.0"))
        assertTrue(attempts().begin("0.44.0", 3 * hour), "a newer app can be out by now")
        attempts().count("0.44.0", 3 * hour)
        assertEquals(null, attempts().before())
    }

    @Test fun aFullDiskIsAskedAgainAfterADayAndIsNoTry() {
        val day = 24 * 3_600_000L
        val attempts = UpdateAttempts(store)
        assertTrue(attempts.begin("0.42.0", 0))
        attempts.noRoom(0)
        assertFalse(UpdateAttempts(store).begin("0.42.0", day - 1))
        assertTrue(UpdateAttempts(store).begin("0.42.0", day))
        assertEquals(null, attempts.before())
    }

    /** The helper says it in a file, because the app had closed by then. */
    @Test fun oneThatCouldNotBePutInPlaceIsATry() {
        val attempts = UpdateAttempts(store)
        // Somebody installed it by hand since then.
        assertFalse(attempts.notPlaced("0.42.0", "0.42.0", 0) || attempts.notPlaced("rubbish", "0.41.0", 0))
        repeat(3) {
            assertFalse(attempts.gaveUp("0.42.0"))
            assertTrue(attempts.notPlaced("0.42.0", "0.41.0", it * 3_600_000L))
        }
        assertTrue(attempts.gaveUp("0.42.0"))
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

    /** One download is over 100 MB. A version that was fetched and does not work here is not tried for ever. */
    @Test fun aVersionThatNeverWorksIsGivenUp() {
        val hour = 3_600_000L
        val downloads = (0L until 30 * 24).count { UpdateAttempts(store).tries("0.42.0", it * hour) }
        assertTrue(downloads <= 10, "$downloads downloads of one version in 30 days")
    }
}
