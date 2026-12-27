package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.shell.Here
import kotlin.time.Clock

@Composable
internal fun ConnectionCard(here: Here) {
    val connection by here.computer.rpc.state.collectAsStateWithLifecycle()
    val now = here.all.now
    var last by remember(here.computer) { mutableStateOf<Long?>(null) }
    LaunchedEffect(connection) { if (connection is ConnectionState.Connected) last = Clock.System.now().toEpochMilliseconds() }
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
        last?.let { SettingRow("Last connected", clockTime(it, now)) }
        when (val current = connection) {
            is ConnectionState.Waiting -> Note(current.problem.message)
            is ConnectionState.Blocked -> Note(current.problem.message)
            else -> Unit
        }
        Note("${here.phone.stage.computer.name} through zerohead Connect")
    }
}
