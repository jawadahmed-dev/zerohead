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
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.model.PairedDevice
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here

@Composable
internal fun PairedDevicesCard(here: Here) {
    val devices = rememberLive(here.computer, "paired-devices", DeviceSettingsChanges::connected) { here.computer.deviceSettings.paired() }
    var revoking by remember(here.computer) { mutableStateOf<PairedDevice?>(null) }
    val own = here.phone.stage.signIn.device?.id
    SettingsCard("Paired devices", Lucide.Smartphone) {
        Loaded(devices, "Loading paired devices…") { current ->
            if (current.isEmpty()) Note("No paired devices.")
            current.forEach { device ->
                Hairline()
                Text(device.name)
                if (own != null && device.connectId == own) Note("This device")
                Note("Paired ${clockTime(device.createdAt, here.all.now)}")
                Note("Last seen ${device.lastSeenAt?.let { clockTime(it, here.all.now) } ?: "Never"}")
                Button("Revoke") { revoking = device }
            }
        }
    }
    revoking?.let { device ->
        val detail = if (device.connectId == null) "This device will have to pair again."
            else "This also refuses the device in Remote access. Allow it there to let it connect again."
        ConfirmSheet("Revoke ${device.name}?", detail, "Confirm revoke", { revoking = null }, calm = true) {
            here.computer.deviceSettings.revoke(device.id)
            revoking = null
            devices.refresh()
        }
    }
}
