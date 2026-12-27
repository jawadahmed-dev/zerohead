package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.screens.start.ForgetSheet
import app.zerohead.mobile.shell.Here

/** The computer this phone reaches, and the ways to leave it. */
@Composable
internal fun ThisPhoneCard(here: Here) {
    val stage = here.phone.stage
    val paired = stage.signIn.paired
    val connection by here.computer.rpc.state.collectAsStateWithLifecycle()
    val work = rememberWork()
    var leaving by rememberSaveable { mutableStateOf(false) }
    SettingsCard(
        "This phone", Lucide.Smartphone,
        actions = {
            Actions {
                if (!paired) Button("Choose another computer", enabled = !work.busy) { work.run { here.phone.account.leaveComputer() } }
                Button(if (paired) "Forget this computer" else "Sign out", kind = ButtonKind.GHOST, enabled = !work.busy) { leaving = true }
            }
        },
    ) {
        val version = (connection as? ConnectionState.Connected)?.server?.version
        SettingRow(stage.computer.name, if (connection is ConnectionState.Connected) "Connected" + version?.let { ", zerohead $it" }.orEmpty() else "Not connected right now")
        stage.signIn.device?.let {
            SettingRow("Name", it.name)
            SettingRow("Device ID", it.id)
        }
        stage.signIn.email?.let { SettingRow("Signed in as", it) }
        SettingRow("zerohead for phones", here.phone.appVersion)
        work.error?.let { Alert(it) }
    }
    if (leaving) ForgetSheet(here.phone.account, paired) { leaving = false }
}
