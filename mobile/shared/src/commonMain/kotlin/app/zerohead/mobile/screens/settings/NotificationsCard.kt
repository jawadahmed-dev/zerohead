package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.SettingsCard

@Composable
internal fun NotificationsCard() {
    SettingsCard("Notifications on this phone", Lucide.BellOff) {
        Note("Notifications for this phone are not in the app yet.")
    }
}
