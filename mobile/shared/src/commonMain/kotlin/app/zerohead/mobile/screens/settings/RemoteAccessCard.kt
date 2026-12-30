package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.DeviceSettingsChanges
import app.zerohead.mobile.data.deviceSettings
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.relativeTime
import app.zerohead.mobile.model.RemoteDevice
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here

private val relayWords = mapOf(
    "not_linked" to ("Not linked" to "This computer is not linked to Connect."),
    "connecting" to ("Connecting" to "Connecting to the service."),
    "online" to ("Online" to "Connected. Your linked devices can reach the computer."),
    "offline" to ("Offline" to "The service cannot be reached. This computer keeps trying."),
    "replaced" to ("Replaced" to "Another connection took the computer's place at the service. Restart zerohead on the computer to connect again."),
    "unlinked" to ("Unlinked" to "The service no longer knows the computer. Link it again on the computer."),
    "failed" to ("Failed" to "The link could not start."),
)

@Composable
internal fun NeedsAccount(words: String) {
    Note(words)
    val places = LocalPlaces.current ?: return
    places.manage?.let { PlainButton(if (places.localOnly) "Sign in or create an account" else "Account and devices", onClick = it) }
}

@Composable
internal fun RemoteAccessCard(here: Here, linkedOnly: Boolean = false) {
    val status = rememberLive(here.computer, "remote-access", DeviceSettingsChanges::connected) { here.computer.deviceSettings.status() }
    if (linkedOnly && status.value?.linked != true) return
    val work = rememberWork()
    val thisDevice = here.phone.stage.signIn.device?.id
    var removing by remember(here.computer) { mutableStateOf<RemoteDevice?>(null) }
    var refusing by remember(here.computer) { mutableStateOf<RemoteDevice?>(null) }
    SettingsCard("Remote access", Lucide.Globe) {
        Loaded(status, "Looking at remote access…") { current ->
            if (!current.linked) {
                Note("This computer is not linked to zerohead Connect, so it cannot be reached from outside this network. Linking starts on the computer.")
                return@Loaded
            }
            val (label, sentence) = relayWords[current.relay] ?: (current.relay to "")
            SettingRow("Account", current.account?.let { "${it.name} · ${it.email}" } ?: "—")
            SettingRow("Service", current.serviceUrl ?: "—")
            SettingRow("Relay", label)
            SettingRow("Computer ID", current.computerId ?: "—")
            val retry = current.retryAt?.minus(here.all.now)?.takeIf { it > 0 }?.let { " Next try in ${(it + 999) / 1000}s." }.orEmpty()
            Note((if (current.relay == "online") sentence else current.detail ?: sentence) + retry)
            Label("Devices that connect through Connect")
            if (current.devices.isEmpty()) Note("No other device has opened this computer.")
            current.devices.forEach { device ->
                Hairline()
                Text(device.name)
                if (device.connectId == thisDevice) Note("This device")
                if (device.refused) Note("Refused")
                val sessions = when (device.sessions) {
                    0 -> "no open session"
                    1 -> "1 open session"
                    else -> "${device.sessions} open sessions"
                }
                Note("Last seen ${relativeTime(device.lastSeenAt, here.all.now)} · $sessions")
                Actions {
                    if (device.refused) Button("Allow", enabled = !work.busy) {
                        work.run { here.computer.deviceSettings.allow(device.connectId); status.refresh() }
                    } else Button("Refuse", enabled = !work.busy) {
                        if (device.connectId == thisDevice) refusing = device
                        else work.run { here.computer.deviceSettings.refuse(device.connectId); status.refresh() }
                    }
                    PlainButton("Remove", enabled = !work.busy) { removing = device }
                }
            }
            var unlink by remember { mutableStateOf(false) }
            PlainButton("Unlink the computer", icon = Lucide.Link2Off) { unlink = !unlink }
            if (unlink) {
                Note("To unlink the computer, run this on it:")
                Text("zerohead disconnect")
                CopySetting("Copy unlink command", "zerohead disconnect")
            }
            Trouble(work.error)
        }
    }
    refusing?.let { device ->
        ConfirmSheet("Refuse ${device.name}?",
            "This is the device you are using. Refusing it ends your session on the computer. Allow it again from another device or on the computer.",
            "Refuse and end my session", { refusing = null }, calm = true,
        ) {
            here.computer.deviceSettings.refuse(device.connectId)
            refusing = null
            status.refresh()
        }
    }
    removing?.let { device ->
        val own = if (thisDevice == device.connectId) "This is the device you are using: removing it ends your session. " else ""
        ConfirmSheet("Remove ${device.name}?",
            "${own}Removing keeps this device out and, if it was paired with a code, deletes it at the service. To use it again, sign in and get it approved.",
            "Remove for good", { removing = null }, calm = true,
        ) {
            here.computer.deviceSettings.remove(device.connectId)
            removing = null
            status.refresh()
        }
    }
}
