@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performMouseInput
import app.zerohead.mobile.screens.TestPhone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class GraphDeskTest {
    private fun TestPhone.open() {
        see("need you")
        press("More")
        press("Graph")
        see("Graph of Acme Robotics")
        see("memory")
    }

    private fun TestPhone.map() = ui.onNode(hasContentDescription("Graph of Acme Robotics", substring = true))
    private fun TestPhone.spoken() = map().fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    @Test
    fun theMapFillsTheWindow() {
        everyWindow("graph", KNOWLEDGE) { open() }
        everyWindow("graph-picked", KNOWLEDGE) {
            open()
            type("Search the graph", "Prices")
            see("1 match")
            press("Prices for the notebook")
            see("Open page")
            see("Links to  2")
        }
    }

    @Test
    fun theWheelZoomsAndADragMoves() = openDesk(KNOWLEDGE) {
        open()
        see("100%")
        map().performMouseInput { moveTo(center); scroll(-2f) }
        gone("100%")
        press("Fit everything")
        see("100%")
        map().performMouseInput { moveTo(Offset(20f, 20f)); press(); moveTo(Offset(90f, 60f)); moveTo(Offset(140f, 90f)); release() }
        assertFalse(has("Close"), "a drag picks nothing")
        press("Zoom in")
        see("125%")
    }

    @Test
    fun theKeyboardGoesFromOneToTheNext() = openDesk(KNOWLEDGE) { at ->
        open()
        // A press beside everything gives the map the keyboard.
        map().performMouseInput { click(Offset(6f, 6f)) }
        val first = spoken()
        assertTrue(first!!.startsWith("Company Acme Robotics"), first)
        for (way in listOf(Key.DirectionRight, Key.DirectionLeft, Key.DirectionDown, Key.DirectionUp)) if (spoken() == first) key(at, way)
        assertNotEquals(first, spoken())
        key(at, Key.Enter)
        see("One step")
        key(at, Key.Escape)
        gone("One step")
        key(at, Key.Minus)
        see("80%")
        key(at, Key.Zero)
        see("100%")
    }

    @Test
    fun everythingIsAlsoAList() = openDesk(KNOWLEDGE) {
        open()
        press("Show as a list")
        press("Mara Voss")
        see("Mentioned in  1")
        picture("graph-list")
        check("the list")
        press("Filters")
        see("Filters and key")
        picture("graph-filters")
        check("the filters")
        assertEquals(0, count("Mentioned in  1"))
    }
}
