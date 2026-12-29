package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.shell.Here

@Composable
internal fun ConnectionCard(here: Here) {
    val connection by here.computer.rpc.state.collectAsStateWithLifecycle()
    val now = here.all.now
    val words = when (val current = connection) {
        is ConnectionState.Connected -> "Connected"
        ConnectionState.Connecting -> "Connecting"
        is ConnectionState.Waiting -> current.problem.title
        is ConnectionState.Blocked -> current.problem.title
    }
    SettingsCard("Connection", Lucide.Wifi, head = {
        Button("Reconnect", icon = Lucide.RefreshCw, enabled = connection != ConnectionState.Connecting) { here.computer.rpc.reconnectNow() }
    }) {
        SettingRow("Status", words)
        here.computer.server?.version?.let { SettingRow("Server version", "v$it") }
        (connection as? ConnectionState.Connected)?.connectedAt?.let { SettingRow("Last connected", clockTime(it, now)) }
        when (val current = connection) {
            is ConnectionState.Waiting -> Note(current.problem.message)
            is ConnectionState.Blocked -> Note(current.problem.message)
            else -> Unit
        }
        val name = here.phone.stage.computer.name
        Note(if (LocalPlaces.current?.now?.here == true) "$name, not through the internet" else "$name through zerohead Connect")
    }
}
