@file:OptIn(ExperimentalTestApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package app.zerohead.mobile.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.lib.chartData
import app.zerohead.mobile.lib.chartNumber
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.shared.Chart
import app.zerohead.mobile.theme.LookChoice
import app.zerohead.mobile.theme.ZeroheadTheme
import app.zerohead.mobile.theme.Zh
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class ChartTest {
    private fun sample(shape: String) = Json.parseToJsonElement(
        if (shape == "ring") """{"title":"Where orders came from","shape":"ring","unit":"number",
            "labels":["Search","Email","Friends","Shop","Print","Post","Events","Other"],
            "series":[{"name":"Orders","values":[38,17,12,10,8,7,5,3]}]}"""
        else """{"title":"Weekly sales","shape":"$shape","unit":"money","currency":"USD",
            "labels":["Mon","Tue","Wed","Thu","Fri","Sat","Sun"],"x_axis":"Day","y_axis":"Sales",
            "series":[{"name":"Store","values":[15,24,null,31,12,25,38]},
            {"name":"Online","values":[9,-10,14,5,18,22,8]}],"footnote":"After returns"}""",
    ).jsonObject

    @Test
    fun fiveShapesInBothLooks() {
        for (width in listOf(320, 1100)) for (look in LookChoice.entries) for (dark in listOf(false, true)) {
            for (shape in listOf("line", "area", "bar", "stacked_bar", "ring")) {
                val name = "chart-$shape-$look-${if (dark) "dark" else "light"}-$width"
                onPhone(width = width, height = if (shape == "ring") 740 else 620, density = 1f, content = {
                    ZeroheadTheme(dark, look, still = true, desk = width > 600) {
                        Column(Modifier.fillMaxSize().background(Zh.colors.page).verticalScroll(rememberScrollState()).padding(12.dp)) { Raised { Chart(sample(shape)) } }
                    }
                }) {
                    see("Show as a table")
                    picture(name)
                    if (width == 320) check(name)
                }
            }
        }
    }

    @Test
    fun pointByMouseKeyboardAndTouchAndEveryRowByName() = onPhone(width = 320, content = {
        Themed(TestLook.LIGHT) { Raised { Chart(sample("line")) } }
    }) {
        val plot = ui.onNode(hasContentDescription("Weekly sales.", substring = true))
        fun spoken() = plot.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        plot.performMouseInput { moveTo(Offset(width - 2f, center.y)) }
        assertEquals("Sun. Store: $38.00, Online: $8.00", spoken())
        plot.requestFocus()
        plot.assertIsFocused()
        val root = checkNotNull(plot.fetchSemanticsNode().root)
        main {
            assertTrue(root.sendKeyEvent(KeyEvent(Key.DirectionLeft, KeyEventType.KeyDown)))
            val _ = root.sendKeyEvent(KeyEvent(Key.DirectionLeft, KeyEventType.KeyUp))
        }
        ui.waitForIdle()
        assertEquals("Sat. Store: $25.00, Online: $22.00", spoken())
        plot.performTouchInput { click(Offset(2f, center.y)) }
        assertEquals("Mon. Store: $15.00, Online: $9.00", spoken())
        press("Show as a table")
        assertTrue(left("Online") in 0f..280f)
        see("Wed. Store: —, Online: $14.00")
        see("Sun. Store: $38.00, Online: $8.00")
        picture("chart-table")
        press("Show chart")
        see("Mon")
    }

    @Test
    fun denseBarsCanBeReachedOnAPhone() = onPhone(width = 320, content = {
        Themed(TestLook.DARK) {
            val sample = sample("bar")
            val series = sample.getValue("series").toString().removeSurrounding("[", "]")
            val payload = Json.parseToJsonElement("""{"shape":"bar","labels":${sample["labels"]},"unit":"number","series":[$series,$series,$series]}""").jsonObject
            Raised { Chart(payload) }
        }
    }) {
        val plot = ui.onNode(hasContentDescription("Chart. Use the arrow", substring = true))
        plot.performTouchInput { click(Offset(5f, center.y)) }
        see("Mon")
        val root = checkNotNull(plot.fetchSemanticsNode().root)
        repeat(6) {
            main {
                assertTrue(root.sendKeyEvent(KeyEvent(Key.DirectionRight, KeyEventType.KeyDown)))
                val _ = root.sendKeyEvent(KeyEvent(Key.DirectionRight, KeyEventType.KeyUp))
            }
            ui.waitForIdle()
        }
        see("Sun")
        picture("chart-dense-bars")
    }

    @Test
    fun sixLongNamesAndTwoHundredLabelsFit() {
        val labels = (1..200).joinToString(",") { "\"Week $it of the year\"" }
        val values = (1..200).joinToString(",")
        val lines = (1..6).joinToString(",") { """{"name":"All new orders from store number $it","values":[$values]}""" }
        val payload = Json.parseToJsonElement("""{"shape":"line","labels":[$labels],"unit":"number","series":[$lines]}""").jsonObject
        onPhone(width = 320, height = 950, fontScale = 1.6f, content = {
            Themed(TestLook.DARK) { Column(Modifier.verticalScroll(rememberScrollState())) { Raised { Chart(payload) } } }
        }) {
            see("All new orders from store number 6")
            check("six long names")
            press("Show as a table")
            see("Week 200 of the year")
            see("All new orders from store number 6: 200")
        }
    }

    @Test
    fun roundedStepsCoverBothHalvesOfStacksAndZero() {
        val data = chartData(sample("stacked_bar"))!!
        assertEquals(-1.0, data.points[1][1])
        assertEquals(null, data.points[0][2])
        assertTrue(data.axis.low <= -1 && data.axis.high >= 4.7)
        assertTrue((0..data.axis.intervals).map { data.tick(it) }.contains("0"))
        assertEquals(0.0, chartData(sample("bar"))!!.axis.fraction(-2.0).toDouble())
    }

    @Test
    fun extremeValuesAndGapsHaveFiniteDistinctTicks() {
        for (values in listOf("null", "0", "5", "4,4,4", "0.01,0.0100000000001", "5e-324", "-1e308,1e308", "1e308")) {
            val labels = values.split(',').joinToString(",") { "\"A\"" }
            for (shape in listOf("line", "bar", "stacked_bar")) {
                val series = (1..6).joinToString(",") { """{"name":"Line $it","values":[$values]}""" }
                val payload = """{"shape":"$shape","labels":[$labels],"unit":"number","series":[$series]}"""
                val data = chartData(Json.parseToJsonElement(payload).jsonObject)!!
                val axis = data.axis
                assertTrue(axis.low.isFinite() && axis.high.isFinite() && axis.high > axis.low, payload)
                assertTrue(axis.intervals in 1..6)
                if (data.bars) assertTrue(axis.low <= 0 && axis.high >= 0)
                assertEquals(axis.intervals + 1, (0..axis.intervals).map { data.tick(it) }.distinct().size)
                assertEquals(values == "null", data.empty)
            }
        }
    }

    @Test
    fun exactDigitsAndCurrencyAreKept() {
        assertEquals("-$1,204.50", chartNumber("-1204.5", "USD"))
        assertEquals("EUR 0.001", chartNumber("0.001", "EUR"))
        assertEquals("12.5%", chartNumber("12.50", "percent"))
        assertEquals("9,007,199,254,740,993", chartNumber("9007199254740993", "number"))
    }
}
