package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.DeviceSettingsChanges
import app.zerohead.mobile.data.deviceSettings
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.relativeTime
import app.zerohead.mobile.model.PairedDevice
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here

@Composable
internal fun PairedDevicesCard(here: Here) {
    val devices = rememberLive(here.computer, "paired-devices", DeviceSettingsChanges::connected) { here.computer.deviceSettings.paired() }
    var revoking by remember(here.computer) { mutableStateOf<PairedDevice?>(null) }
    val own = here.phone.stage.signIn.device?.id
    SettingsCard("Paired devices", Lucide.Shield, head = { devices.value?.let { Note("${it.size} total") } }) {
        Loaded(devices, "Loading paired devices…") { current ->
            if (current.isEmpty()) Note("No paired devices.")
            if (current.any { it.connectId != null }) {
                Note("A device that connects through Connect is also refused when you revoke it here. Only Allow, in Remote access, lets it in again.")
            }
            current.forEach { device ->
                Hairline()
                Text(device.name)
                if (own != null && device.connectId == own) Note("This device")
                if (device.connectId != null) Note("Connect")
                Note("Paired ${relativeTime(device.createdAt, here.all.now)} · Last seen ${relativeTime(device.lastSeenAt, here.all.now)}")
                Button("Revoke") { revoking = device }
            }
        }
    }
    revoking?.let { device ->
        val detail = if (device.connectId == null) "This device will have to pair again."
            else if (own == device.connectId) "Revoking also refuses this device on the computer and ends your own session. Only Allow brings it back."
            else "Revoking also refuses this device on the computer. Only Allow brings it back."
        ConfirmSheet("Revoke ${device.name}?", detail, "Confirm revoke", { revoking = null }, calm = true) {
            here.computer.deviceSettings.revoke(device.id)
            revoking = null
            devices.refresh()
        }
    }
}
