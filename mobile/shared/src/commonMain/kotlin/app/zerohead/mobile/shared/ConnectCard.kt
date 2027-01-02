package app.zerohead.mobile.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.connectors
import app.zerohead.mobile.data.uiBlocks
import app.zerohead.mobile.lib.text
import app.zerohead.mobile.model.ComposioToolkit
import app.zerohead.mobile.model.UiBlock
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.ON_THE_COMPUTER
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.connectors.AppMark
import app.zerohead.mobile.screens.connectors.ComposioSignIn
import app.zerohead.mobile.screens.connectors.rememberConnectorAccess
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** The cards a task can wait for. */
internal val UiBlock.waits get() = status == "active" && (kind == "decision_card" || kind == "connect_app")

/**
 * A bot asks for an app (`plan/73`). Signing in starts nothing: only **Go on** answers the bot, and
 * the computer looks whether the app is connected before it does.
 */
@Composable
internal fun ConnectCard(here: Here, block: UiBlock, old: Boolean) {
    val app = block.payload.text("app").orEmpty()
    val name = block.payload.text("name") ?: app
    val work = rememberWork()
    val granular = rememberConnectorAccess(here)
    var signing by rememberSaveable { mutableStateOf(false) }
    val connector = here.all.connectors.value.orEmpty().firstOrNull { it.enabled && it.composio?.toolkit == app && it.composio.accountStatus == "active" }
    val open = !old && block.status == "active" && block.companyId == here.company.id
    // The owner connects it for this bot, so where apps are given one by one, this bot gets it.
    val goOn: suspend (String) -> Unit = { id ->
        val agent = block.agentId
        if (granular.value != false && agent != null && here.api.connectors.grants(id).none { it.agentId == agent }) {
            here.api.connectors.grant(id, agent, "all", emptySet())
        }
        here.api.uiBlocks.resolve(block.id, "submit")
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        AppMark(app, name, 32.dp, bare = true)
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(if (open && connector == null) "Connect $name" else name, style = Zh.type.strong)
            Note(
                when {
                    block.status == "dismissed" -> "Not connected"
                    !open && block.status == "active" -> "Not answered"
                    !open || connector != null -> "Connected"
                    else -> block.payload.text("reason").orEmpty()
                },
            )
        }
    }
    if (open) {
        if (connector == null && !here.levels.hasRemoteSettings) Note(ON_THE_COMPUTER)
        else Actions {
            if (connector != null) MainButton("Go on", enabled = !work.busy) { work.run { goOn(connector.id) } }
            else MainButton("Connect $name", enabled = !work.busy) { signing = true }
            PlainButton("Not now", enabled = !work.busy) { work.run { here.api.uiBlocks.resolve(block.id, "dismiss") } }
        }
        Trouble(work.error)
    }
    if (signing && open) ComposioSignIn(here, ComposioToolkit(app, name, block.payload.text("reason").orEmpty()), null, { signing = false }, "Go on") { id ->
        signing = false
        work.run { goOn(id) }
    }
}
