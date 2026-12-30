package app.zerohead.mobile.character

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every picture draws the whole window, so what the app needs at rest is how often this clock asks for one. */
@OptIn(ExperimentalCoroutinesApi::class)
class CharacterClockTest {
    /** A screen with 60 pictures a second that counts the ones it was asked for. */
    private class Screen(private val test: TestScope, private val from: Long) : MonotonicFrameClock {
        var pictures = 0
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            delay(16 - test.currentTime % 16)
            pictures++
            return onFrame((from + test.currentTime) * 1_000_000)
        }
    }

    private fun actors(vararg moods: Mood) = moods.map { Actor().apply { mood = it; seen = true } }

    /** [test] is given what counts the pictures of so many milliseconds. */
    private fun watching(clock: CharacterClock, from: Long = 0, test: suspend ((Long) -> Int) -> Unit) = runTest {
        val screen = Screen(this, from)
        val running = launch(screen) { clock.run() }
        test { milliseconds ->
            val before = screen.pictures
            advanceTimeBy(milliseconds)
            screen.pictures - before
        }
        running.cancelAndJoin()
    }

    private fun between(least: Int, most: Int, now: Int, what: String) = assertTrue(now in least..most, "$what: $now pictures")

    @Test
    fun aWindowAtRestIsHardlyEverDrawn() {
        val clock = CharacterClock(Dispatchers.Default, saving = true)
        clock.actors += actors(Mood.NEEDS, Mood.IDLE, Mood.SLEEP, Mood.FAILED, Mood.DONE)
        watching(clock) { count ->
            between(100, 400, count(6_000), "they move when they come")
            val _ = count(14_000)
            // Three turns of three seconds, and all of them in the same pictures.
            between(200, 420, count(60_000), "a minute at rest")
            clock.watched = false
            val _ = count(3_000)
            assertEquals(0, count(600_000), "nobody works in the window")
            clock.watched = true
            between(60, 140, count(20_000), "they move again")
        }
    }

    @Test
    fun whoeverWorksMovesAndANewMoodIsSeenAtOnce() {
        val clock = CharacterClock(Dispatchers.Default, saving = true)
        val one = actors(Mood.NEEDS).single()
        clock.actors += one
        watching(clock) { count ->
            val _ = count(30_000)
            assertEquals(0, count(5_000), "between two turns")
            one.mood = Mood.WRITE
            clock.wake()
            between(200, 330, count(10_000), "it works")
            clock.watched = false
            between(80, 130, count(10_000), "it works beside another window")
        }
    }

    @Test
    fun aPhoneMovesThemAsBefore() {
        val clock = CharacterClock(Dispatchers.Default)
        clock.actors += actors(Mood.NEEDS)
        watching(clock) { count ->
            val _ = count(30_000)
            between(200, 330, count(10_000), "a phone")
        }
    }

    @Test
    fun itGoesOnWhenTheClockBeginsAgain() {
        val clock = CharacterClock(Dispatchers.Default, saving = true)
        clock.actors += actors(Mood.WRITE)
        watching(clock, from = 99_995_000) { count ->
            val _ = count(6_000)
            between(200, 330, count(10_000), "after 28 hours")
        }
    }
}
