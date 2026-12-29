package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.deviceSettings
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.Loaded
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.SettingsCard
import app.zerohead.mobile.parts.Switch
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.shell.Here

/** What this computer shows when something needs the owner (`DesktopNotificationsCard`). zerohead keeps the choice for this app. */
@Composable
internal fun ThisComputerNotices(here: Here) {
    val ours = LocalPlaces.current?.now?.here == true
    if (!ours || !here.levels.hasNoticeControls) {
        SettingsCard("Notifications on this computer", Lucide.BellOff) {
            Note(
                if (!ours) "This computer shows only what the zerohead on it says. Open that one to change it."
                else "Update zerohead on this computer to choose its notifications here.",
            )
        }
        return
    }
    val api = here.computer.deviceSettings
    // The app connects by itself, and nothing tells when.
    val status = rememberLive(here.computer, "notices", { false }) { api.notices() }
    val work = rememberWork()
    var sent by remember { mutableStateOf(false) }
    val on = status.value?.alerts != false
    SettingsCard("Notifications on this computer", if (on) Lucide.Bell else Lucide.BellOff) {
        Loaded(status, "Loading this setting.") {
            Text(
                if (on) "zerohead tells you when something needs you, also while its window is closed."
                else "Off. What needs you is still in your Inbox, and the zerohead icon is marked.",
            )
            if (on) Note(
                "You get one when an agent asks for an approval, a run fails, a budget warning or stop happens, spend cannot be recorded, " +
                    "or a subscription window fills. Also when an agent asks you a question, a team’s task is waiting for you to pick an agent, " +
                    "or an account an agent needs has expired.",
            )
            Switch("Show notifications", on, { next ->
                sent = false
                work.run { status.value = api.showNotices(next) }
            }, enabled = !work.busy)
            if (on) OutlineButton("Send a test", enabled = !work.busy) {
                sent = false
                work.run {
                    api.testNotice()
                    sent = true
                }
            }
            Trouble(work.error)
            if (sent && on) Alert("Test sent. If you do not see it, allow zerohead in the notification settings of this computer.", tone = AlertTone.SUCCESS)
        }
    }
}
