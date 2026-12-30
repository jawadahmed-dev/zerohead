package app.zerohead.mobile.desktop

import androidx.compose.ui.input.key.Key
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.word
import app.zerohead.mobile.screens.zoneAnswers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TimeZoneDeskTest {
    private val answers = SETTINGS_DESK + zoneAnswers

    @Test fun general() = everyWindow("zone-window", answers) {
        see("need you")
        press("Settings")
        see("Automatic, Kuala Lumpur (UTC+8)")
    }

    @Test fun picker() = everyWindow("zone-window-picker", answers) {
        see("need you")
        press("Settings")
        press("Change time zone")
        see("Search time zones")
        see("Abidjan")
    }

    @Test fun aChoiceWithTheKeyboard() = openDesk(answers) { at ->
        see("need you")
        press("Settings")
        press("Change time zone")
        type("Search time zones", "kathmandu")
        key(at, Key.Enter)
        assertTrue(enabled("Save"))
        key(at, Key.Enter, control = true)
        assertEquals("Asia/Kathmandu", sent("instance.update_settings").word("time_zone"))
    }

    @Test fun windowsTellsLinuxOnConnectionAndWhenTheZoneChanges() {
        val zone = MutableStateFlow("Asia/Kuala_Lumpur")
        val system = object : DeskSystem by DeskSystem.None { override val timeZones = zone }
        val computerInLinux = TableComputer(answers)
        val linux = Place("wsl/Ubuntu", "Ubuntu", "Linux on this computer") { computerInLinux.again() }
        openDesk(answers, system = system, more = listOf(linux), chosen = mapOf("zerohead.computer" to linux.id)) {
            fun reports() = computerInLinux.params("instance.update_settings").map { it.word("desktop_time_zone") }
            waitFor("the first report") { reports() == listOf("Asia/Kuala_Lumpur") }
            zone.value = "Asia/Tokyo"
            waitFor("the new zone") { reports() == listOf("Asia/Kuala_Lumpur", "Asia/Tokyo") }
            computerInLinux.stop()
            computerInLinux.start()
            waitFor("the same zone on reconnect") { reports().size == 3 }
            assertEquals("Asia/Tokyo", reports().last())
        }
    }
}
