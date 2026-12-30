@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.parts

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.theme.ZeroheadTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArrivingTest {
    /** How many of the rows stood there, picture by picture, and how many pictures were made in all. */
    private fun rows(desk: Boolean, rows: Int, at: Int = 0): List<Int> {
        val seen = mutableListOf<Int>()
        runDesktopComposeUiTest(400, 600) {
            mainClock.autoAdvance = false
            var count by mutableIntStateOf(rows)
            setContent {
                ZeroheadTheme(desk = desk) {
                    val list = rememberLazyListState(at)
                    val arriving = rememberArriving(list)
                    LazyColumn(Modifier.size(400.dp, 600.dp), list) {
                        arriving.some(this) {
                            item { BasicText("Top") }
                            items((1..count).toList(), key = { it }) { BasicText("Row $it", Modifier.height(20.dp)) }
                        }
                    }
                }
            }
            repeat(12) {
                seen += onAllNodes(hasText("Row", substring = true)).fetchSemanticsNodes().size
                mainClock.advanceTimeByFrame()
            }
            // One more that is written now is there at once.
            count++
            repeat(2) { mainClock.advanceTimeByFrame() }
            if (rows < 20 && at == 0) assertEquals(rows + 1, onAllNodes(hasText("Row", substring = true)).fetchSemanticsNodes().size)
        }
        return seen
    }

    @Test
    fun aLongListComesOverAFewPictures() {
        val seen = rows(desk = true, rows = 40)
        assertEquals(2, seen.first(), "$seen")
        assertTrue(seen.zipWithNext().all { (one, next) -> next >= one }, "nothing goes away again: $seen")
        assertTrue(seen.last() >= 28, "all that fit: $seen")
        assertTrue(seen.distinct().size > 4, "a few at a time: $seen")
    }

    @Test
    fun aPhoneAndAListThatIsOpenedFurtherDownDoNotWait() {
        assertTrue(rows(desk = false, rows = 40).first() >= 28)
        assertTrue(rows(desk = true, rows = 40, at = 8).first() >= 28)
    }

    @Test
    fun aShortListIsWhole() {
        assertEquals(12, rows(desk = true, rows = 12).last())
    }
}
