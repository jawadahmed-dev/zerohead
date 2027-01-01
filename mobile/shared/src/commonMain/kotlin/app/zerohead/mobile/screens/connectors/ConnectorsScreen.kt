package app.zerohead.mobile.screens.connectors

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.Act
import app.zerohead.mobile.desktop.DeskRow
import app.zerohead.mobile.desktop.ListHead
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.desktop.SearchBox
import app.zerohead.mobile.desktop.WithActs
import app.zerohead.mobile.desktop.idOf
import app.zerohead.mobile.desktop.standsBeside
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.startingRule
import app.zerohead.mobile.model.*
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.parts.wider
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*

// The web shows these supported apps while Composio's live catalog is unavailable.
private val featuredApps = listOf(
    ComposioToolkit("gmail", "Gmail", "Read, sort and send email."),
    ComposioToolkit("googlecalendar", "Google Calendar", "Meetings, who is in them, and free times."),
    ComposioToolkit("googledrive", "Google Drive", "Find, read and add files."),
    ComposioToolkit("slack", "Slack", "Read channels and send messages."),
    ComposioToolkit("github", "GitHub", "Issues, pull requests and code."),
    ComposioToolkit("hubspot", "HubSpot", "Contacts, companies and deals."),
    ComposioToolkit("asana", "Asana", "Tasks and projects."),
    ComposioToolkit("outlook", "Outlook", "Email and calendar from Microsoft."),
)

private fun sameApp(toolkit: String, app: String): Boolean = toolkit == app || toolkit == "${app}_mcp"

@Composable
internal fun ConnectorsScreen(here: Here) {
    val api = here.api.connectors
    val catalog = rememberLive(here.computer, here.key("apps/catalog"), { ConnectorChanges.signIn(it) || ConnectorChanges.list(it) }) { api.apps() }
    val granular = rememberConnectorAccess(here)
    val ready = rememberLive(here.computer, here.key("composio/ready"), { it.name == "composio.changed" }) { api.composioReady() }
    var query by rememberSaveable { mutableStateOf("") }
    var requested by remember { mutableStateOf("") }
    LaunchedEffect(query) { delay(250); requested = query.trim() }
    val toolkits = rememberLive(
        here.computer, here.key("composio/apps/$requested"), { it.name == "composio.changed" }, ask = ready.value == true && here.levels.hasRemoteSettings,
    ) { api.toolkits(requested) }
    var app by remember { mutableStateOf<SignInApp?>(null) }
    var composio by remember { mutableStateOf<ComposioToolkit?>(null) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    val importing = rememberWork()
    val changing = rememberWork()
    var removing by remember { mutableStateOf<Connector?>(null) }
    val apps = catalog.value?.apps.orEmpty()
    val connectors = here.all.connectors.value.orEmpty()
    val needle = query.trim()
    fun matches(vararg words: String) = words.any { it.contains(needle, ignoreCase = true) }
    val connected = connectors.filter { matches(it.name, it.signIn?.account.orEmpty()) }
        .sortedWith(compareBy({ !it.expires() }, { it.name.lowercase() }))
    val available = apps.filter { candidate ->
        connectors.none { it.signIn?.appId == candidate.id } &&
            matches(candidate.name, candidate.summary, *candidate.can.toTypedArray())
    }
    val fallbacks = featuredApps.filter { matches(it.name, it.description) } +
        apps.filter { it.id in setOf("linear", "notion", "clickup") && matches(it.name) }.map { ComposioToolkit(it.id, it.name) }
    val listed = (toolkits.value ?: fallbacks).filter { toolkit -> connectors.none { it.composio?.toolkit == toolkit.slug } }
    val other = listed.filter { toolkit -> toolkit.needsKey || apps.any { sameApp(toolkit.slug, it.id) } }
    val through = listed - other.toSet()
    val accounts = rememberLive(here.computer, here.key("composio/accounts"), ConnectorChanges::list,
        ask = ready.value == true && connectors.any { it.composio != null } && here.levels.hasRemoteSettings) { api.accounts() }
    val opened = here.standsBeside().idOf<ConnectorRoute> { it.id }
    Screen(here.onBack) {
        item {
            if (Zh.desk) ListHead("Connectors", "The apps your bots can use.", search = { SearchBox(query, { query = it }, "Search apps") })
            else {
                Say("Connectors", "The apps your bots can use.")
                Input(query, { query = it }, "Search apps", placeholder = "Search apps")
            }
            Trouble(changing.error)
        }
        live(here.all.connectors, "Loading your apps…") {
            if (connected.isNotEmpty()) item { Label("Connected") }
            items(connected, key = { "connector/${it.id}" }) { connector ->
                val who = if (granular.value == false && connector.enabled) "\nWho may use it: All your bots" else ""
                WithActs(connector.name, buildList {
                    add(Act("Open", Lucide.ChevronRight) { here.go(ConnectorRoute(connector.id)) })
                    if (here.levels.hasRemoteSettings) {
                        add(Act(if (connector.enabled) "Turn off" else "Turn on", Lucide.Plug, enabled = !changing.busy) {
                            changing.run { api.update(connector.id) { put("enabled", !connector.enabled) }; here.all.connectors.refresh() }
                        })
                        add(Act("Remove", Lucide.Trash2) { removing = connector })
                    }
                }) { AppLine(connector.name, connector.stateWords() + who, opened == connector.id) { here.go(ConnectorRoute(connector.id)) } }
            }
            item {
                if (connectors.any { it.composio != null }) accounts.value?.let {
                    Note(when (it.callsThisMonth) {
                        0 -> "No Composio calls this month"
                        1 -> "1 Composio call this month"
                        else -> "${it.callsThisMonth} Composio calls this month"
                    })
                }
                Label("Connect an app")
                if (!catalog.settled) Loading("Loading your apps…")
                catalog.error?.let { Failed("The apps zerohead signs in to by itself could not be loaded.", onRetry = catalog::refresh) }
            }
            items(available, key = { "app/${it.id}" }) { candidate ->
                val waiting = if (candidate.waiting?.state == "waiting") "\nWaiting for you to sign in" else ""
                AppLine(candidate.name, candidate.summary + waiting) { app = candidate }
            }
            items(through, key = { "composio/${it.slug}" }) { toolkit ->
                AppLine(toolkit.name, "${toolkit.description.take(120)}\nIts data passes through Composio, another company.") { composio = toolkit }
            }
            item {
                if (ready.value == true && here.levels.hasRemoteSettings && !toolkits.settled) Note("Looking for more apps…")
                if (toolkits.error != null) Failed("The apps that go through Composio could not be loaded.", onRetry = toolkits::refresh)
                if (needle.isNotEmpty() && available.isEmpty() && through.isEmpty() && connected.isEmpty()) {
                    Note(if (other.isEmpty()) "No app matches “$needle”." else "What matches “$needle” is under Advanced.")
                }
                PlainButton(if (advanced) "Close Advanced" else "Advanced") { advanced = !advanced }
            }
            if (advanced) {
                items(other, key = { "advanced/${it.slug}" }) { toolkit ->
                    AppLine(toolkit.name, "Its data passes through Composio, another company.") { composio = toolkit }
                }
                item {
                    if (here.levels.hasRemoteSettings) {
                        AppLine("Any other MCP server", "With its address, and a key or token if it asks for one.") { custom = true }
                        if (ready.value == true) PlainButton("Import from Composio", enabled = !importing.busy) {
                            importing.run { api.composioImport(); here.all.connectors.refresh() }
                        }
                        PlainButton("Composio settings") { here.go(SettingsRoute("tools")) }
                    } else Note(ON_THE_COMPUTER)
                    Trouble(importing.error)
                }
            }
        }
    }
    removing?.let { connector ->
        ConfirmSheet(
            "Remove ${connector.name}?",
            "Your bots can no longer use it, and requests that wait for you stop working. The call history stays.",
            "Remove ${connector.name}", { removing = null }, calm = true,
        ) {
            api.delete(connector.id)
            here.all.connectors.refresh()
            removing = null
        }
    }
    app?.let { candidate ->
        DirectSignIn(here, candidate, null, catalog.value?.unavailable, { app = null }) {
            app = null
            here.go(ConnectorRoute(it))
        }
    }
    composio?.let {
        ComposioSignIn(here, it, null, { composio = null }) { id -> composio = null; here.go(ConnectorRoute(id)) }
    }
    if (custom) CustomConnector(here, null, { custom = false }) { id ->
        custom = false
        here.all.connectors.refresh()
        here.go(ConnectorRoute(id))
    }
}

internal fun Connector.expires() = signIn?.needsSignIn == true || composio?.accountStatus == "expired"

internal fun Connector.stateWords(): String = when {
    signIn?.needsSignIn == true -> "Signed out. Your bots cannot use it."
    composio?.accountStatus == "expired" -> "Signed out of Composio. Open it to sign in again."
    !enabled -> "Off. No bot can use it."
    signIn?.account != null -> "Connected as ${signIn.account.take(60)}"
    signIn != null -> "Connected"
    composio?.accountStatus == "active" -> "Connected through Composio"
    composio?.accountStatus == "pending" -> "Waiting for you to sign in, through Composio"
    composio?.accountStatus == "failed" -> "Sign-in was not finished, through Composio. Open it to start again."
    composio != null -> "Not connected, through Composio"
    else -> "Added by hand"
}

@Composable
internal fun rememberConnectorAccess(here: Here) =
    rememberLive(here.computer, here.key("connectors/access"), ConnectorChanges::settings) { here.api.connectors.granular() }

@Composable
private fun AppLine(title: String, note: String, on: Boolean = false, open: () -> Unit) {
    val letter = @Composable {
        Box(Modifier.size(34.dp).background(Zh.colors.raised, CircleShape), contentAlignment = Alignment.Center) {
            Text(title.firstOrNull()?.uppercase().orEmpty(), style = Zh.type.small)
        }
    }
    if (Zh.desk) DeskRow(AnnotatedString(title), open, Modifier.wider(10.dp), note = note, noteLines = Int.MAX_VALUE, on = on, alone = false, line = false, leading = letter)
    else ListRow(title, note, open, noteLines = Int.MAX_VALUE, leading = letter, trailing = { Chevron() })
}

@Composable
internal fun DirectSignIn(here: Here, app: SignInApp, connector: String?, unavailable: String?, close: () -> Unit, finished: (String) -> Unit) {
    val api = here.api.connectors
    var attempt by rememberSaveable { mutableStateOf(app.waiting?.takeIf { it.connectorId == connector }?.id) }
    var initial by remember { mutableStateOf<AppSignIn?>(null) }
    var opened by rememberSaveable { mutableStateOf(false) }
    var browserError by remember { mutableStateOf(false) }
    val work = rememberWork { "zerohead could not start the sign-in. Try again." }
    val browser = LocalUriHandler.current
    val status = attempt?.let { id ->
        rememberLive(here.computer, here.key("apps/sign-in/$id"), ConnectorChanges::signIn, every = 2.seconds) { api.signIn(id) }
    }
    val current = status?.value ?: initial
    val policy = rememberLive(here.computer, here.key("work/settings"), ProjectChanges::settings) { here.api.projects.settings() }
    val local = LocalPlaces.current?.now?.here == true
    val ready = unavailable == null && (local || current?.onlyOnComputer != true)
    LaunchedEffect(current?.state) {
        if (current?.state == "connected") here.all.connectors.refresh()
    }
    val launch: (String) -> Unit = { address ->
        try {
            openConnectorAddress(address, browser::openUri)
            opened = true
        } catch (_: Exception) {
            browserError = true
        }
    }
    Sheet(
        if (connector == null) "Sign in to ${app.name}" else "Sign in to ${app.name} again",
        close, busy = work.busy, error = work.error,
        out = {
            PlainButton("Close", enabled = !work.busy, onClick = close)
            if (current?.state == "waiting") PlainButton("Cancel sign-in", enabled = !work.busy) {
                work.run { initial = api.cancelSignIn(current.id); status?.refresh() }
            }
        },
        main = {
            if (current?.state == "connected") {
                MainButton("Done") { (current.connectorId ?: connector)?.let(finished) ?: close() }
            } else if (ready) {
                val waiting = current?.state == "waiting" || (current == null && attempt != null)
                MainButton(
                    when {
                        opened && waiting -> "Open sign-in again"
                        current != null && !waiting -> "Try again"
                        else -> "Sign in to ${app.name}"
                    },
                    enabled = !work.busy,
                ) {
                    browserError = false
                    work.run {
                        val id = attempt
                        val response = if (waiting && id != null) api.resumeSignIn(id, local, launch) else api.startSignIn(app.id, connector, local, launch)
                        initial = response
                        attempt = response.id
                        status?.refresh()
                    }
                }
            }
        },
    ) {
        Text(app.summary)
        if (app.can.isNotEmpty()) Label("What your bots will be able to do")
        app.can.forEach { Text("• $it") }
        app.note?.let { Note(it) }
        when (current?.state) {
            "connected" -> {
                Alert("${app.name} is connected.", tone = AlertTone.SUCCESS)
                val made = here.all.connectors.value.orEmpty().firstOrNull { it.id == current.connectorId }
                if (made != null && policy.settled) Note(startingRule(made, policy.value?.outsideCallsNeedApproval))
            }
            "waiting" -> if (opened) Note("Waiting for you to sign in. Come back here when you’re done.")
            "refused" -> Note("Sign-in was refused.")
            "ended" -> Note("This sign-in has ended.")
            "failed" -> Note("The sign-in could not be completed.")
        }
        if (!local && current?.onlyOnComputer == true) Note(ON_THE_COMPUTER)
        unavailable?.let { Note(it) }
        if (browserError) Alert("The browser could not open the sign-in. Try again.")
        if (status?.error != null && current?.state != "connected") Failed("Could not check the sign-in.", onRetry = status::refresh)
    }
}

@Composable
internal fun ComposioSignIn(here: Here, app: ComposioToolkit, existing: String?, close: () -> Unit, finished: (String) -> Unit) {
    val api = here.api.connectors
    val ready = rememberLive(here.computer, here.key("composio/ready"), { it.name == "composio.changed" }) { api.composioReady() }
    var made by rememberSaveable { mutableStateOf<String?>(null) }
    val accounts = rememberLive(here.computer, here.key("composio/accounts"), ConnectorChanges::list,
        ask = made != null && here.levels.hasRemoteSettings, every = if (made != null) 3.seconds else null) { api.accounts() }
    val current = accounts.value?.accounts?.firstOrNull { it.connectorId == made }
    val cli = rememberLive(here.computer, here.key("composio/cli"), { it.name == "composio.changed" },
        ask = here.levels.hasRemoteSettings && ready.value == false, every = 3.seconds) { api.composioCli() }
    val toolkit = rememberLive(here.computer, here.key("composio/catalog/${app.slug}"), ConnectorChanges::list,
        ask = ready.value == true && here.levels.hasRemoteSettings) {
        api.toolkits(app.slug)
    }
    val resolved = toolkit.value.orEmpty().firstOrNull { it.slug == app.slug } ?: app
    val cliPhase = cli.value?.phase
    val install = cli.value?.install?.command
    LaunchedEffect(cliPhase) { if (cliPhase == "signed_in") ready.refresh() }
    val browser = LocalUriHandler.current
    var browserError by remember { mutableStateOf(false) }
    val secret = remember { TextFieldState() }
    val work = rememberWork { "Could not connect ${app.name}. Try again." }
    LaunchedEffect(current?.status) {
        if (current?.status == "active") here.all.connectors.refresh()
    }
    Sheet("Connect ${app.name} through Composio", close, busy = work.busy, error = work.error,
        out = { PlainButton("Close", enabled = !work.busy, onClick = close) },
        main = {
            when {
                current?.status == "active" && made != null -> MainButton("Done") { made?.let(finished) }
                ready.value == false && here.levels.hasRemoteSettings && cliPhase == "missing" && install != null ->
                    MainButton("Install it", enabled = !work.busy) {
                        work.run { api.composioInstall(install); cli.refresh(); ready.refresh() }
                    }
                ready.value == false && here.levels.hasRemoteSettings && cliPhase == "signed_out" ->
                    MainButton("Continue", enabled = !work.busy) {
                        work.run { api.composioLogin(); cli.refresh(); ready.refresh() }
                    }
                ready.value == false && here.levels.hasRemoteSettings && cliPhase == "waiting" ->
                    MainButton("Sign in to Composio", enabled = !work.busy) {
                        work.run { api.openComposioLogin { openConnectorAddress(it, browser::openUri) }; cli.refresh(); ready.refresh() }
                    }
                ready.value == true && here.levels.hasRemoteSettings -> MainButton(
                    if (made == null) "Connect ${app.name}" else "Sign in again",
                    enabled = !work.busy && (!resolved.needsKey || secret.text.isNotBlank()),
                ) {
                    val value = secret.text.toString()
                    secret.edit { replace(0, length, "") }
                    browserError = false
                    work.run {
                        val connected = api.composioConnect(resolved.slug, made ?: existing, value) { address ->
                            try { openConnectorAddress(address, browser::openUri) }
                            catch (_: Exception) { browserError = true }
                        }
                        made = connected.id
                        accounts.refresh()
                        here.all.connectors.refresh()
                    }
                }
            }
        },
    ) {
        Text("Its data passes through Composio, another company.")
        if (!here.levels.hasRemoteSettings) Note(ON_THE_COMPUTER)
        else if (ready.value == false) when (cliPhase) {
            "installing" -> Loading("Installing…")
            "missing" -> {
                Note("First, a small program from Composio is installed on the computer that runs zerohead.")
                install?.let { command ->
                    var show by remember { mutableStateOf(false) }
                    PlainButton("Advanced") { show = !show }
                    if (show) Exact(command)
                }
                if (install == null) PlainButton("Set up Composio") { close(); here.go(SettingsRoute("tools")) }
            }
            "signed_out", "waiting" -> Note("First, sign in to Composio or make an account there. ${app.name} is next.")
            null -> if (cli.error == null) Loading("Checking Composio…") else Failed("Could not check Composio.", onRetry = cli::refresh)
            else -> PlainButton("Set up Composio") { close(); here.go(SettingsRoute("tools")) }
        }
        else if (!ready.settled) Loading("Checking Composio…")
        ready.error?.let { Failed("Could not check Composio.", onRetry = ready::refresh) }
        if (ready.value == true && resolved.needsKey && current?.status != "active") {
            Label("Advanced")
            Field("API key") { PasswordInput(secret, "API key") {} }
        }
        if (made != null) Note(when (current?.status) {
            "active" -> "${app.name} is connected."
            "failed", "expired", "disconnected" -> "The sign-in did not finish. Try again."
            else -> "Waiting for you to sign in. Come back here when you’re done."
        })
        if (browserError) Alert("The browser could not open the sign-in. Try again.")
        if (accounts.error != null && made != null) Failed("Could not check the account.", onRetry = accounts::refresh)
    }
}

private fun openConnectorAddress(address: String, open: (String) -> Unit) {
    require(address.startsWith("https://", ignoreCase = true)) { "This sign-in could not be opened." }
    open(address)
}

internal fun parseConnectorHeaders(text: String): JsonObject = buildJsonObject {
    text.lineSequence().filter { it.isNotBlank() }.forEach { line ->
        val at = line.indexOf(':')
        require(at > 0) { "Write each header as a name and value." }
        val name = line.substring(0, at).trim()
        require(name.isNotEmpty()) { "A header name is missing." }
        put(name, line.substring(at + 1).trim())
    }
}

@Composable
internal fun CustomConnector(here: Here, connector: Connector?, close: () -> Unit, saved: (String) -> Unit) {
    val api = here.api.connectors
    var name by rememberSaveable { mutableStateOf(connector?.name.orEmpty()) }
    var slug by rememberSaveable { mutableStateOf("") }
    var address by remember { mutableStateOf(connector?.url.orEmpty()) }
    var auth by rememberSaveable { mutableStateOf(connector?.auth?.type ?: "none") }
    var header by rememberSaveable { mutableStateOf(connector?.auth?.name.orEmpty()) }
    var headers by remember { mutableStateOf(connector?.headers?.entries?.joinToString("\n") { "${it.key}: ${it.value}" }.orEmpty()) }
    var approval by rememberSaveable { mutableStateOf("always") }
    val secret = remember { TextFieldState() }
    val work = rememberWork { "Could not save the connector. Check the details and try again." }
    val presets = rememberLive(here.computer, "connector/presets", { false }, ask = connector == null) { api.presets() }
    var presetId by rememberSaveable { mutableStateOf("") }
    var presetServer by rememberSaveable { mutableStateOf("") }
    val preset = presets.value?.firstOrNull { it.id == presetId }
    val advanced = connector?.preset == null && connector?.signIn == null && connector?.composio == null
    Sheet(
        if (connector == null) "Any other MCP server" else "Edit connector",
        close, busy = work.busy, error = work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = close) },
        main = {
            MainButton(if (connector == null) "Add connector" else "Save", enabled = !work.busy && (preset != null || name.isNotBlank() && (!advanced || address.isNotBlank()))) {
                val value = secret.text.toString()
                secret.edit { replace(0, length, "") }
                work.run {
                    val spec = ConnectorAuth(auth, header.takeIf { auth == "header" }?.trim())
                    if (connector == null && preset != null) {
                        saved(api.addPreset(preset.id, presetServer, value).id)
                    } else if (connector == null) {
                        saved(api.custom(name.trim(), slug.trim(), address.trim(), spec, value.takeUnless { auth == "none" }.orEmpty(), parseConnectorHeaders(headers), approval).id)
                    } else {
                        api.update(connector.id) {
                            put("name", name.trim())
                            if (advanced) {
                                put("url", address.trim())
                                put("auth", connectorAuth(spec))
                                put("headers", parseConnectorHeaders(headers))
                                if (value.isNotEmpty() && auth != "none") put("credential", value)
                            }
                        }
                        saved(connector.id)
                    }
                }
            }
        },
    ) {
        if (connector == null && presets.value.orEmpty().isNotEmpty()) {
            Select("Connector type", listOf(Option("", "Custom server")) + presets.value.orEmpty().map { Option(it.id, it.name) }, presetId, {
                presetId = it
                presetServer = ""
                secret.edit { replace(0, length, "") }
            }, enabled = !work.busy)
        }
        if (preset != null) {
            Note(preset.statusNote)
            if (preset.servers.size > 1) {
                val choices = listOf(Option("", "Default server")) + preset.servers.map { Option(it.slug, it.name) }
                Select("Server", choices, presetServer, { presetServer = it }, enabled = !work.busy)
            }
            if (preset.auth.type != "none") Field("Credential", hint = preset.credential) {
                PasswordInput(secret, "Credential", enabled = !work.busy) {}
            }
            return@Sheet
        }
        Field("Name") { Input(name, { name = it }, "Name", enabled = !work.busy) }
        if (advanced) {
            if (connector == null) Field("Slug") { Input(slug, { slug = it }, "Slug", enabled = !work.busy) }
            Field("Server address") { Input(address, { address = it }, "Server address", enabled = !work.busy) }
            Select("Authentication", listOf(Option("none", "None"), Option("bearer", "Bearer token"), Option("header", "Header")), auth, { auth = it }, enabled = !work.busy)
            if (auth == "header") Field("Header name") { Input(header, { header = it }, "Header name", enabled = !work.busy) }
            if (auth != "none") Field("Credential", hint = if (connector?.credentialSet == true) "Set. Enter a new value to replace it." else null) {
                PasswordInput(secret, "Credential", enabled = !work.busy) {}
            }
            Field("Extra headers", hint = "One name and value per line.") { Input(headers, { headers = it }, "Extra headers", rows = 3, enabled = !work.busy) }
        }
        if (connector == null) Select("Outside tool calls", listOf(Option("always", "Always ask for approval"), Option("never", "Never ask for approval")), approval, { approval = it }, enabled = !work.busy)
    }
}
