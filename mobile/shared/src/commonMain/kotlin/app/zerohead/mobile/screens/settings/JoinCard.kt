package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.SettingsCard
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.shell.Here

/** For a phone that signed in the old way, or was paired with a code. What it has works until it is approved. */
@Composable
internal fun JoinCard(here: Here) {
    val work = rememberWork { it.accountTrouble() }
    SettingsCard("Your account", Lucide.User, actions = {
        Button("Get this phone approved", enabled = !work.busy, busy = work.busy) { work.run { here.phone.account.joinTheList() } }
    }) {
        Note("This phone is signed in the old way. Get it approved on a device you already have, once. Then it stays signed in, it can let others in if you want, and a stolen password opens nothing. Until then everything works as before.")
        here.phone.account.notice?.let { Alert(it, tone = AlertTone.WARNING) }
        work.error?.let { Alert(it) }
    }
}
