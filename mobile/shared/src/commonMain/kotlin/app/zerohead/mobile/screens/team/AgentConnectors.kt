package app.zerohead.mobile.screens.team

import androidx.compose.runtime.*
import app.zerohead.mobile.data.*
import app.zerohead.mobile.lib.relativeTime
import app.zerohead.mobile.lib.setting
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.AgentConnectorCalls
import app.zerohead.mobile.model.WorkSettings
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.connectors.ConnectorRoute
import app.zerohead.mobile.screens.connectors.ConnectorsRoute
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.*

@Composable
internal fun AgentConnectors(here: Here, agent: Agent, defaults: WorkSettings?) {
    val grants = rememberLive(here.computer, here.key("agent/${agent.id}/grants"), AgentChanges::grants) { here.api.agents.connectorGrants(agent.id) }
    val calls = rememberLive(here.computer, here.key("agent/${agent.id}/calls"), AgentChanges::calls) { here.api.agents.connectorCalls(agent.id) }
    var older by remember(agent.id) { mutableStateOf<List<AgentConnectorCalls>>(emptyList()) }
    val work = rememberWork()
    val apps = here.all.connectors.value.orEmpty()
    val fromCompany = agent.useAllConnectors == null
    val effectiveAll = agent.useAllConnectors ?: defaults?.agentsUseAllConnectors ?: false
    Card {
        Text("Connectors")
        Loaded(grants) { items ->
            when {
                agent.archivedAt != null -> Note("This agent may use no connector.")
                defaults?.granularConnectorAccess == false -> {
                    Note("All enabled connectors and enabled tools are available to this agent.")
                    TextLink("Enable granular control in Settings") { here.go(SettingsRoute("tools")) }
                }
                items.isEmpty() -> {
                    Note(if (effectiveAll) "This agent may use every enabled connector${if (fromCompany) " (company setting)" else ""}."
                         else "This agent may use no connector.")
                    TextLink("Connectors") { here.go(ConnectorsRoute) }
                }
                else -> {
                    items.forEach { grant ->
                        val name = apps.find { it.id == grant.connectorId }?.name ?: "Connector ${grant.connectorId.take(8)}"
                        val scope = grant.scope as? JsonObject
                        val tools = (scope?.get("tools") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                        ListRow(name, if (scope?.setting("type") == "tools") tools.joinToString(", ") else "All tools",
                            { here.go(ConnectorRoute(grant.connectorId)) }, noteLines = Int.MAX_VALUE)
                    }
                    if (effectiveAll) Note("Every other enabled connector is also usable${if (fromCompany) " (company setting)" else ""}.")
                }
            }
        }
        Hairline()
        Text("Its calls")
        Loaded(calls, "Loading calls…") { page ->
            val all = (listOf(page) + older).flatMap { it.calls }.distinctBy { it.id }
            if (all.isEmpty()) Note("No calls yet. Every call an agent makes to an outside tool, allowed or not, is listed here.")
            all.forEach { call ->
                Hairline()
                val duration = if (call.durationMs < 1000) "${call.durationMs} ms" else "${call.durationMs / 100 / 10.0} s"
                Note("${call.status.replace('_', ' ')} · ${relativeTime(call.startedAt, here.all.now)} · $duration")
                if (call.approved) Badge("ran on your approval")
                Text(call.exposedName)
                if (call.argumentsSummary.isNotBlank()) Note("Arguments: ${call.argumentsSummary.take(1000)}")
                call.resultSummary?.takeIf(String::isNotBlank)?.let { Note("Result: ${it.take(1000)}") }
                call.detail?.takeIf(String::isNotBlank)?.let { Note(it.take(1000)) }
                call.approvalId?.let { TextLink("See the approval") { here.go(ApprovalRoute(it)) } }
            }
            val before = (older.lastOrNull() ?: page).nextBefore
            if (before != null) OutlineButton(if (work.busy) "Loading…" else "Show older calls", enabled = !work.busy) {
                work.run { older = older + here.api.agents.connectorCalls(agent.id, before) }
            }
            Trouble(work.error)
        }
    }
}
