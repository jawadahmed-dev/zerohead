package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.zerohead.mobile.data.notificationWords
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.SettingsCard
import app.zerohead.mobile.parts.Switch
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.platform.rememberAskToNotify
import app.zerohead.mobile.shell.Here
import kotlinx.coroutines.CancellationException

private const val TITLE = "Notifications on this phone"

/** The same choices as the web app's card. The words differ where a phone is not a browser. */
@Composable
internal fun NotificationsCard(here: Here) {
    val notifications = here.phone.account.notifications
    if (notifications == null) {
        SettingsCard(TITLE, Lucide.BellOff) { Note("Notifications for this phone are not in the app yet.") }
        return
    }
    val signIn = here.phone.stage.signIn
    val ask = rememberAskToNotify()
    val work = rememberWork { it.notificationWords() }
    var on by remember { mutableStateOf<Boolean?>(null) }
    var live by remember { mutableStateOf<Boolean?>(null) }
    var allowed by remember { mutableStateOf(notifications.phone.allowed) }
    var notice by remember { mutableStateOf<String?>(null) }
    // Changed in the phone's settings while this was in the background.
    LifecycleResumeEffect(notifications) {
        allowed = notifications.phone.allowed
        onPauseOrDispose { }
    }
    LaunchedEffect(notifications, signIn) {
        on = notifications.isOn(signIn)
        // The computer keeps the choice of the live status.
        if (on == true) live = try {
            notifications.repeat(signIn, here.computer)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }
    val blocked = on == true && !allowed

    SettingsCard(TITLE, if (on != true) Lucide.Bell else if (blocked) Lucide.BellOff else Lucide.BellRing) {
        Text(
            when {
                on == null -> "Checking this phone…"
                blocked -> "Blocked in this phone’s settings. Allow notifications for zerohead there."
                on == true -> "On for this phone."
                else -> "Off on this phone."
            },
        )
        Note(
            "You get one when an agent asks for an approval, a run fails, a budget warning or stop happens, spend cannot be recorded, " +
                "or a subscription window fills. Also when an agent asks you a question, a team’s task is waiting for you to pick an agent, " +
                "or a Composio account an agent needs has expired.",
        )
        Note("They are encrypted on your computer and only this app can read them. Google delivers them.")
        Trouble(work.error)
        notice?.let { Alert(it, tone = AlertTone.SUCCESS) }
        if (on != null) Actions {
            if (on == false) MainButton(if (work.busy) "Turning on…" else "Turn on notifications", enabled = !work.busy) {
                notice = null
                work.run {
                    if (!ask()) {
                        allowed = notifications.phone.allowed
                        notice = "No permission was given, so notifications stay off."
                        return@run
                    }
                    live = notifications.turnOn(signIn, here.computer)
                    allowed = notifications.phone.allowed
                    on = true
                    notice = "Notifications are on for this phone."
                }
            }
            if (on == true) {
                if (!blocked) OutlineButton("Send a test", enabled = !work.busy) {
                    notice = null
                    work.run {
                        notifications.sendTest(here.computer)
                        notice = "Test sent. It can take a few seconds to arrive."
                    }
                }
                PlainButton("Turn off", enabled = !work.busy) {
                    notice = null
                    work.run {
                        val told = notifications.turnOff(signIn, here.computer)
                        on = false
                        notice = if (told) "Notifications are off for this phone."
                        else "Notifications are off for this phone. The computer could not be reached, so it was not told. It stops when it finds nothing to deliver to."
                    }
                }
            }
            if (!allowed) OutlineButton("Open phone settings") { notifications.phone.openSettings() }
        }
        val status = live
        if (on == true && status != null) Switch(
            "Live status", status, { next ->
                notice = null
                work.run {
                    val saved = notifications.setLive(here.computer, next)
                    live = saved
                    notice = if (saved) "Live status is on for this phone." else "Live status is off for this phone."
                }
            },
            note = if (status) "One quiet notification stays and updates as the agents work, and closes when they are quiet. Alerts arrive either way."
            else "Off. Alerts still arrive.",
            enabled = !work.busy,
        )
    }
}
