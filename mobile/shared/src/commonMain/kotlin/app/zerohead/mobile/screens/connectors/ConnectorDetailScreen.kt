package app.zerohead.mobile.screens.connectors

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.Act
import app.zerohead.mobile.desktop.PaneHead
import app.zerohead.mobile.desktop.apart
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.*
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.json.*

@Composable
internal fun ConnectorDetailScreen(here: Here, id: String) {
    val connector = here.all.connectors.value.orEmpty().firstOrNull { it.id == id }
    val canChange = here.levels.hasRemoteSettings
    val api = here.api.connectors
    val work = rememberWork()
    var direct by remember { mutableStateOf<String?>(null) }
    var composio by remember { mutableStateOf(false) }
    var disconnect by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    val catalog = if (connector?.signIn != null) rememberLive(here.computer, here.key("apps/catalog"), ConnectorChanges::signIn) { api.apps() } else null
    val policy = rememberLive(here.computer, here.key("work/settings"), ProjectChanges::settings) { here.api.projects.settings() }
    val account = connector?.signIn
    val toolkit = connector?.composio
    val app = account?.let { found ->
        catalog?.value?.apps?.firstOrNull { it.id == found.appId } ?: SignInApp(found.appId, connector.name, "")
    }
    var tested by remember(id) { mutableStateOf<ConnectorToolList?>(null) }
    val tools = if (toolkit != null) rememberLive(
        here.computer, here.key("composio/tools/$id/${toolkit.version}"), ConnectorChanges::list, ask = canChange,
    ) { api.composioTools(id) } else null
    val discovered = tools?.value?.let { ConnectorToolList(tools = it.tools, skippedTotal = it.skippedTotal, skipped = it.skipped) } ?: tested
    val desk = Zh.desk
    val back = here.onBack
    Screen(if (desk) null else back, "Connectors") {
        if (desk) item("head") {
            PaneHead(
                connector?.name.orEmpty(), back, "Connectors", connector?.let { AnnotatedString(it.stateWords()) },
                listOf(Act("Edit", Lucide.Pencil) { edit = true }, Act("Remove", Lucide.Trash2) { remove = true }).filter { connector != null && canChange },
            )
        }
        live(here.all.connectors, "Loading connector…") {
            if (connector == null) item { Note("This connector is unavailable.") }
            else {
                item {
                    if (!desk) Say(connector.name, connector.stateWords())
                    Actions(Modifier.apart()) {
                        if (app != null) {
                            OutlineButton("Sign in again") { direct = "again" }
                            OutlineButton("Add another account") { direct = "add" }
                        }
                        if (canChange) {
                            if (toolkit != null) {
                                OutlineButton(if (toolkit.accountStatus == "active") "Reconnect" else "Connect account") { composio = true }
                                if (toolkit.accountStatus in listOf("active", "pending", "expired")) PlainButton("Disconnect") { disconnect = true }
                            }
                            OutlineButton(if (connector.enabled) "Turn off" else "Turn on", enabled = !work.busy) {
                                work.run { api.update(id) { put("enabled", !connector.enabled) }; here.all.connectors.refresh() }
                            }
                            if (!desk) {
                                PlainButton("Edit") { edit = true }
                                PlainButton("Remove") { remove = true }
                            }
                        }
                    }
                    if (!canChange) Note(ON_THE_COMPUTER)
                    Trouble(work.error)
                    here.all.connectors.value.orEmpty().filter {
                        it.id != id && (account != null && it.signIn?.appId == account.appId || toolkit != null && it.composio?.toolkit == toolkit.toolkit)
                    }.forEach { other -> TextLink(other.name) { here.go(ConnectorRoute(other.id)) } }
                }
                item { ConnectorAccess(here, connector, discovered?.tools.orEmpty(), policy.value?.agentsUseAllConnectors == true) }
                item {
                    Label("What your bots may do")
                    Facts(whatBotsMay(connector, policy.value?.outsideCallsNeedApproval).map { (label, value) -> Fact(label, value) })
                    if (connector.approval.tools.isNotEmpty()) Note(approvalRule(connector), Modifier.apart(8.dp))
                    dailyCalls(connector)?.let { Note(it, Modifier.apart(8.dp)) }
                    if (toolkit == null && canChange) OutlineButton(if (work.busy) "Checking…" else "Test connection", Modifier.apart(10.dp), enabled = !work.busy) {
                        work.run { tested = api.test(id) }
                    }
                    if (tested?.ok == false) Alert(testFailure(tested?.error, connector.name))
                    if (tools?.error != null) Failed("Could not load tools.", onRetry = tools::refresh)
                    val latest = tools?.value?.latestVersion
                    if (canChange && latest != null && latest != tools.value?.pinnedVersion) OutlineButton("Update version", enabled = !work.busy) {
                        work.run { api.composioVersion(id); here.all.connectors.refresh(); tools.refresh() }
                    }
                    discovered?.let { ConnectorTools(here, connector, it, tested != null, policy.value?.outsideCallsNeedApproval == false) }
                }
                if (toolkit != null) item { ConnectorTriggers(here, connector) }
                item { ConnectorCalls(here, id) }
                item {
                    PlainButton(if (advanced) "Close Advanced" else "Advanced") { advanced = !advanced }
                    if (advanced) Facts(listOf(Fact("Address", connector.url, long = true), Fact("Its tools are named", "x_${connector.slug}_…")))
                }
            }
        }
    }
    if (direct != null && app != null) DirectSignIn(here, app, id.takeIf { direct == "again" }, catalog?.value?.unavailable, { direct = null }) {
        direct = null
        if (it != id) here.go(ConnectorRoute(it))
    }
    if (connector != null && canChange) {
        if (composio && toolkit != null) {
            val detail = rememberLive(here.computer, here.key("composio/catalog/${toolkit.toolkit}"), ConnectorChanges::list) {
                api.toolkits(toolkit.toolkit)
            }
            val selected = detail.value?.firstOrNull { it.slug == toolkit.toolkit }
            if (selected == null) Sheet("Connect ${connector.name}", { composio = false }, out = { PlainButton("Close") { composio = false } }, main = {}) {
                Loaded(detail, "Looking for the app…") { Note("This app is unavailable in the catalog.") }
            } else ComposioSignIn(here, selected, id, { composio = false }) { composio = false }
        }
        if (disconnect) ConfirmSheet("Disconnect ${connector.name}?", "Your bots can no longer use this account.", "Disconnect", { disconnect = false }, calm = true) {
            api.composioDisconnect(id)
            disconnect = false
            here.all.connectors.refresh()
        }
        if (remove) ConfirmSheet(
            "Remove ${connector.name}?",
            "Your bots can no longer use it, and requests that wait for you stop working. The call history stays.",
            "Remove ${connector.name}", { remove = false }, calm = true,
        ) {
            api.delete(id)
            here.all.connectors.refresh()
            remove = false
            here.back()
        }
        if (edit) CustomConnector(here, connector, { edit = false }) {
            edit = false
            here.all.connectors.refresh()
        }
    }
}

@Composable
private fun ConnectorTools(here: Here, connector: Connector, result: ConnectorToolList, verified: Boolean, freely: Boolean) {
    val api = here.api.connectors
    val work = rememberWork()
    var descriptions by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("") }
    val canChange = here.levels.hasRemoteSettings
    val disabled = connector.disabledTools.toSet()
    val names = result.tools.mapTo(mutableSetOf()) { it.name }
    val matches = result.tools.filter { it.name.contains(filter.trim(), true) || it.description.contains(filter.trim(), true) }
    val update: (Set<String>) -> Unit = { next ->
        work.run {
            api.update(connector.id) { put("disabled_tools", JsonArray(next.sorted().map(::JsonPrimitive))) }
            here.all.connectors.refresh()
        }
    }
    Label("Tools")
    if (verified && result.ok) Note("Connected. ${result.tools.size} tools found.")
    if (result.skippedTotal > 0) {
        val named = result.skipped.joinToString(", ") { "${it.name.take(80)} (${it.reason.replace('_', ' ')})" }
        val rest = result.skippedTotal - result.skipped.size
        Note("${result.skippedTotal} ${if (result.skippedTotal == 1) "tool is" else "tools are"} not passed on, because zerohead only takes plain names of a sensible size" +
            (if (named.isEmpty()) "." else ": $named" + (if (rest > 0) " and $rest more." else ".")))
    }
    if (result.tools.isEmpty()) return
    Input(filter, { filter = it }, "Search tools", Modifier.apart(10.dp), placeholder = "Search tools")
    Check("Show descriptions", descriptions, { descriptions = it })
    if (disabled.any { it in names }) Note("${names.count { it !in disabled }} of ${names.size} tools can be used.")
    if (freely) Note("No tool asks you first while “Ask me before outside tool calls” is off in Settings.")
    if (canChange) Actions {
        OutlineButton("Enable all", enabled = !work.busy && names.any { it in disabled }) { update(disabled - names) }
        OutlineButton("Disable all", enabled = !work.busy && names.any { it !in disabled }) { update(disabled + names) }
        if (connector.approval.type != "always") PlainButton("Require approval for every tool", enabled = !work.busy) {
            work.run {
                api.update(connector.id) { putJsonObject("approval") { put("type", "always") } }
                here.all.connectors.refresh()
            }
        }
    }
    Trouble(work.error)
    for (readOnly in listOf(true, false)) {
        val group = matches.filter { it.readOnly == readOnly }.sortedBy { it.name }
        if (group.isNotEmpty()) Label(if (readOnly) "Read" else "Write")
        if (Zh.desk) group.forEach { tool ->
            val on = tool.name !in disabled
            androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), Arrangement.spacedBy(18.dp), androidx.compose.ui.Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                    Text(tool.name, style = Zh.type.button, color = if (on) Zh.colors.text else Zh.colors.textMuted)
                    if (descriptions) Note(tool.description.take(500).ifBlank { "No description." })
                }
                Check("Use", on, { update(if (it) disabled - tool.name else disabled + tool.name) }, enabled = canChange && !work.busy, said = "Use ${tool.name}")
                Check("Ask me first", !freely && connector.approval.asks(tool.name), { ask ->
                    work.run { api.approval(connector.id, tool.name, ask); here.all.connectors.refresh() }
                }, enabled = canChange && !work.busy && on && !freely, said = "${tool.name} needs my approval")
            }
            Hairline()
        } else group.forEach { tool ->
            Card {
                Text(tool.name)
                if (descriptions) Note(tool.description.take(500).ifBlank { "No description." })
                Switch("Use ${tool.name}", tool.name !in disabled, {
                    update(if (it) disabled - tool.name else disabled + tool.name)
                }, enabled = canChange && !work.busy)
                Check("Needs my approval", !freely && connector.approval.asks(tool.name), { ask ->
                    work.run { api.approval(connector.id, tool.name, ask); here.all.connectors.refresh() }
                }, enabled = canChange && !work.busy && tool.name !in disabled && !freely)
            }
        }
    }
}

@Composable
private fun ConnectorAccess(here: Here, connector: Connector, tools: List<ConnectorToolInfo>, everyone: Boolean) {
    val api = here.api.connectors
    val granular = rememberConnectorAccess(here)
    val grants = rememberLive(here.computer, here.key("connectors/grants/${connector.id}"), ConnectorChanges::grants,
        ask = granular.value == true) { api.grants(connector.id) }
    var agent by remember { mutableStateOf<Agent?>(null) }
    Label("Who may use it")
    Loaded(granular, "Loading access…") { enabled ->
        if (!enabled) {
            Note("All your bots.")
            PlainButton("Choose for each bot") { here.go(SettingsRoute("company")) }
        } else Loaded(grants, "Loading grants…") { list ->
            if (here.all.agentList.isEmpty()) Note("No bots yet.")
            here.all.agentList.forEach { bot ->
                val grant = list.firstOrNull { it.agentId == bot.id }
                val all = bot.useAllConnectors ?: everyone
                ListRow(bot.name, when (grant?.scope?.type) {
                    "connector" -> "All enabled tools"
                    "tools" -> "${grant.scope.tools.size} selected tools"
                    else -> if (!all) "No access" else "All enabled tools, because ${if (bot.useAllConnectors == null) "every bot" else "it"} may use every connector"
                }, if (here.levels.hasRemoteSettings) ({ agent = bot }) else null)
            }
        }
    }
    agent?.let { bot ->
        val previous = grants.value.orEmpty().firstOrNull { it.agentId == bot.id }?.scope
        var scope by remember(bot.id) { mutableStateOf(previous?.type ?: "none") }
        var selected by remember(bot.id) { mutableStateOf(previous?.tools.orEmpty().toSet()) }
        val work = rememberWork()
        Sheet("Access for ${bot.name}", { agent = null }, busy = work.busy, error = work.error,
            out = { PlainButton("Cancel", enabled = !work.busy) { agent = null } },
            main = {
                MainButton("Save access", enabled = !work.busy && (scope != "tools" || selected.isNotEmpty())) {
                    work.run { api.grant(connector.id, bot.id, scope, selected); grants.refresh(); agent = null }
                }
            },
        ) {
            if (bot.useAllConnectors ?: everyone) Note("${bot.name} may use every connector. With selected tools it may use only those here. No access changes nothing until you turn off “Uses every connector” on its page.")
            Select("Access", listOf(Option("none", "No access"), Option("connector", "All enabled tools"), Option("tools", "Selected tools")), scope, { scope = it }, enabled = !work.busy)
            if (scope == "tools") {
                val choices = (tools.map { it.name } + selected).distinct().filterNot { it in connector.disabledTools && it !in selected }
                if (choices.isEmpty()) Note("Test the connection to see its tools.")
                val reading = tools.filter { it.readOnly && it.name in choices }.map { it.name }.toSet()
                if (choices.size > 1) Actions {
                    PlainButton("Select all", enabled = !work.busy) { selected = choices.toSet() }
                    if (reading.isNotEmpty()) PlainButton("Only those that read", enabled = !work.busy) { selected = reading }
                    PlainButton("Select none", enabled = !work.busy) { selected = emptySet() }
                }
                var filter by remember(bot.id) { mutableStateOf("") }
                if (choices.size > 12) Input(filter, { filter = it }, "Search tools", placeholder = "Search tools")
                choices.filter { it.contains(filter.trim(), true) }.forEach { tool ->
                    Check(tool, tool in selected, { checked -> selected = if (checked) selected + tool else selected - tool }, enabled = !work.busy)
                }
            }
        }
    }
}

@Composable
private fun ConnectorCalls(here: Here, id: String) {
    val api = here.api.connectors
    val log = rememberLive(here.computer, here.key("connectors/calls/$id"), ConnectorChanges::calls) { api.calls(id) }
    Label("What your bots did with it")
    Loaded(log, "Loading calls…") { first ->
        var calls by remember(first) { mutableStateOf(first.calls) }
        var older by remember(first) { mutableStateOf(first.older) }
        var viewing by remember { mutableStateOf<ConnectorCall?>(null) }
        val work = rememberWork()
        if (calls.isEmpty()) Note("No calls yet. Every call a bot makes, allowed or not, is listed here.")
        calls.forEach { call ->
            ListRow(call.exposedName, "${here.all.nameOf(call.agentId)} · ${callStatus(call)} · ${agoWords(call.startedAt, here.all.now)}", { viewing = call })
        }
        older?.let { next ->
            PlainButton("Load older calls", enabled = !work.busy) {
                work.run {
                    val page = api.calls(id, next)
                    calls = (calls + page.calls).distinctBy { it.id }
                    older = page.older
                }
            }
        }
        Trouble(work.error)
        viewing?.let { call ->
            Sheet(call.exposedName, { viewing = null }, out = { PlainButton("Close") { viewing = null } }, main = {}) {
                Text(callStatus(call))
                Note("${here.all.nameOf(call.agentId)} · ${clockTime(call.startedAt, here.all.now)} · ${tookWords(call.durationMs)}")
                call.detail?.let { Note(it) }
                if (call.argumentsSummary.isNotBlank()) { Label("Arguments"); Exact(call.argumentsSummary) }
                call.resultSummary?.let { Label("Result"); Exact(it) }
                call.approvalId?.let { approval -> TextLink("See the approval") { viewing = null; here.go(ApprovalRoute(approval)) } }
            }
        }
    }
}
