package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.SettingsCard
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.shell.Here

@Composable
internal fun AgentToolsSummaryCard(here: Here) {
    val tools = here.all.tools.value
    val count = tools.orEmpty().count { it.state == "connected" }
    SettingsCard("Agent tools", Lucide.Bot, head = { TextLink("Open the list") { here.go(AgentToolsRoute) } }) {
        Note(when {
            tools == null -> "Claude Code, Codex, Cursor, OpenCode, Pi and Antigravity run your agents once you connect them."
            count == 0 -> "No agent tool is connected, so no agent runs. Connect the ones you use."
            else -> "$count of ${tools.size} agent tools are connected. Only a connected tool runs agents."
        })
    }
}
