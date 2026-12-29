package app.zerohead.mobile.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.SettingsCard
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** In place of the phone's card (`DesktopNotificationsCard` of the web app, with its words). */
@Composable
internal fun DeskNoticesCard(here: Here) {
    val system = LocalDesk.current?.system ?: return
    val away = LocalPlaces.current?.now?.here == false
    val api = remember(here.computer) { NoticesApi(here.computer) }
    val status = rememberLive(here.computer, "notices/status", { false }, ask = !away && here.levels.hasNoticeControls) { api.status() }
    val work = rememberWork()
    var tested by remember { mutableStateOf(false) }
    val on = status.value?.alerts ?: true
    SettingsCard("Notifications on this computer", if (on && !away) Lucide.Bell else Lucide.BellOff) {
        if (away) return@SettingsCard Note("The other computer tells you itself. This app shows the notifications of the computer it runs on.")
        Note(
            if (on) "zerohead tells you when something needs you, also while its window is closed." else "Off. What needs you is still in your Inbox, and the zerohead icon is marked.",
            color = Zh.colors.textSecondary,
        )
        if (on) Note(
            "You get one when an agent asks for an approval, a run fails, a budget warning or stop happens, spend cannot be recorded, or a subscription window fills. " +
                "Also when an agent asks you a question, a team's task is waiting for you to pick an agent, or a Composio account an agent needs has expired.",
        )
        if (status.value != null) {
            Check("Show notifications", on, { wanted -> tested = false; work.run { status.value = api.setAlerts(wanted) } }, enabled = !work.busy)
            if (on) Actions { OutlineButton("Send a test", enabled = !work.busy) { work.run { api.test(); tested = true } } }
        }
        Trouble(work.error ?: status.error)
        if (tested && on) Alert("Test sent. If you do not see it, allow zerohead in ${system.notificationSettings}.", tone = AlertTone.SUCCESS)
        val login = remember(system) { mutableStateOf(system.startsAtLogin) }
        login.value?.let { starts ->
            Check("Start at login", starts, {
                system.startsAtLogin = it
                login.value = system.startsAtLogin
            })
            Note("It starts without a window and stays in the tray.")
        }
    }
}
