package app.zerohead.mobile.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Beside
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.Spinner
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.Problem
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.delay

/** [waiting] says why, and offers to try at once. */
internal class Notice(val text: String, val waiting: Boolean)

private const val OLD_DATA = "Cached data may be out of date."

/** What to say while the computer is not there. A short interruption says nothing. */
@Composable
internal fun rememberNotice(connection: ConnectionState): Notice? {
    var shown by remember { mutableStateOf<Notice?>(null) }
    LaunchedEffect(connection) {
        when (connection) {
            is ConnectionState.Connected -> shown = null
            is ConnectionState.Waiting -> {
                if (connection.problem == Problem.NETWORK && shown == null) delay(1_500)
                shown = Notice("${connection.problem.title}. ${connection.problem.message} $OLD_DATA", waiting = true)
            }
            else -> if (shown == null) {
                delay(3_000)
                shown = Notice("Reconnecting to zerohead… $OLD_DATA", waiting = false)
            }
        }
    }
    return shown
}

/** Said over a screen. Each screen draws it, so it is kept outside of them. */
@Composable
internal fun Notices(notice: Notice?, onRetry: () -> Unit) {
    if (notice == null) return
    Column(Modifier.background(Zh.colors.hover).semantics { liveRegion = LiveRegionMode.Polite }) {
        Beside(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.padding(end = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (notice.waiting) Icon(Lucide.WifiOff, size = 16.dp, color = Zh.colors.textSecondary) else Spinner(color = Zh.colors.textSecondary)
                Text(notice.text, Modifier.weight(1f, fill = false), Zh.type.small.copy(fontSize = 12.5.sp))
            }
            if (notice.waiting) Button("Reconnect", icon = Lucide.RefreshCw, onClick = onRetry)
        }
        Hairline(Modifier.fillMaxWidth())
    }
}
