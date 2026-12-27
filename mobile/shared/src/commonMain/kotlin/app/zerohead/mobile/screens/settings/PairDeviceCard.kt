package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.ON_THE_COMPUTER
import app.zerohead.mobile.parts.SettingsCard

@Composable
internal fun PairDeviceCard() {
    SettingsCard("Pair a device", Lucide.Smartphone) {
        Note("To reach this computer from another device, open Pair a device on that computer.")
        Note(ON_THE_COMPUTER)
    }
}
