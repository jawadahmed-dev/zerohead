package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.ON_THE_COMPUTER
import app.zerohead.mobile.parts.SettingsCard

@Composable
internal fun OtherComputersCard() {
    SettingsCard("Other computers", Lucide.Monitor) {
        Note("Add another zerohead computer with a pairing code to switch between computers in this window without signing out.")
        Note(ON_THE_COMPUTER)
    }
}
