package app.zerohead.mobile.screens.connectors

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.Act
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
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.*

@Composable
internal fun ConnectorsScreen(here: Here) {
    val api = here.api.connectors
    val granular = rememberConnectorAccess(here)
    var query by rememberSaveable { mutableStateOf("") }
    val toolkits = rememberLive(here.computer, "composio/apps", { it.name == "composio.changed" }, ask = here.levels.hasApprovedApps) { api.toolkits() }
    var app by remember { mutableStateOf<ComposioToolkit?>(null) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    val shown = rememberAppsShown()
    val changing = rememberWork()
    var removing by remember { mutableStateOf<Connector?>(null) }
    val connectors = here.all.connectors.value.orEmpty()
    val needle = query.trim()
    val connected = connectors.filter { connector -> listOf(connector.name, connector.signIn?.account.orEmpty()).any { it.contains(needle, ignoreCase = true) } }
        .sortedWith(compareBy({ !it.expires() }, { it.name.lowercase() }))
    val available = approvedApps(toolkits.value).filter { toolkit -> connectors.none { it.composio?.toolkit == toolkit.slug || it.signIn?.appId == toolkit.slug } }
    val across = if (Zh.desk) 3 else 2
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
                }) {
                    AppLine(connector.name, connector.stateWords() + who, connector.composio?.toolkit ?: connector.signIn?.appId, opened == connector.id) { here.go(ConnectorRoute(connector.id)) }
                }
            }
            appsToConnect(available, query, shown, across) { app = it }
            item {
                if (toolkits.error != null) Failed("The list of apps could not be loaded.", onRetry = toolkits::refresh)
                if (needle.isNotEmpty() && connected.isEmpty() && available.none { it.matches(query) }) Note(noApp(query))
                PlainButton(if (advanced) "Close Advanced" else "Advanced") { advanced = !advanced }
                if (advanced) {
                    if (here.levels.hasRemoteSettings) {
                        AppLine("Any other MCP server", "With its address, and a key or token if it asks for one.", null) { custom = true }
                        PlainButton("Composio settings") { here.go(SettingsRoute("tools")) }
                    } else Note(ON_THE_COMPUTER)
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
    if (shown.all) AllApps(available, { shown.all = false }) { shown.all = false; app = it }
    app?.let {
        ComposioSignIn(here, it, null, { app = null }) { id -> app = null; here.go(ConnectorRoute(id)) }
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

/**
 * One press does all that is missing, in this order: Composio's program, signing in to Composio,
 * signing in to the app. Each is asked for once, so a step that ends without its result stops here.
 */
@Composable
internal fun ComposioSignIn(here: Here, app: ComposioToolkit, existing: String?, close: () -> Unit, done: String = "Done", finished: (String) -> Unit) {
    val api = here.api.connectors
    val may = here.levels.hasRemoteSettings
    val ready = rememberLive(here.computer, here.key("composio/ready"), { it.name == "composio.changed" }) { api.composioReady() }
    var made by rememberSaveable { mutableStateOf<String?>(null) }
    val accounts = rememberLive(here.computer, here.key("composio/accounts"), ConnectorChanges::list,
        ask = made != null && may, every = if (made != null) 3.seconds else null) { api.accounts() }
    val current = accounts.value?.accounts?.firstOrNull { it.connectorId == made }
    val cli = rememberLive(here.computer, here.key("composio/cli"), { it.name == "composio.changed" },
        ask = may && ready.value == false, every = 3.seconds) { api.composioCli() }
    val phase = cli.value?.phase
    val install = cli.value?.install?.command
    val policy = rememberLive(here.computer, here.key("work/settings"), ProjectChanges::settings) { here.api.projects.settings() }
    val browser = LocalUriHandler.current
    var browserError by remember { mutableStateOf(false) }
    var going by rememberSaveable { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf("") }
    val work = rememberWork { "Could not connect ${app.name}. Try again." }
    val open: (String) -> Unit = { address ->
        try { openConnectorAddress(address, browser::openUri) } catch (_: Exception) { browserError = true }
    }
    val active = made != null && current?.status == "active"
    LaunchedEffect(active) { if (active) here.all.connectors.refresh() }
    LaunchedEffect(going, asked, ready.value, phase, work.busy) {
        if (!going || work.busy) return@LaunchedEffect
        val step = when {
            work.error != null -> ""
            ready.value == true -> "connect"
            phase == "missing" && install != null -> "install"
            phase == "signed_out" -> "login"
            phase == "waiting" -> "open"
            phase == "installing" || phase == null -> return@LaunchedEffect
            phase == "signed_in" -> { ready.refresh(); return@LaunchedEffect }
            else -> ""
        }
        if (step.isEmpty() || step in asked.split(' ')) {
            // Waiting for the browser is no end, and everything else that comes back is.
            if (step != "open") going = false
            return@LaunchedEffect
        }
        asked = "$asked $step"
        work.run {
            when (step) {
                "install" -> api.composioInstall(install.orEmpty())
                "login" -> api.composioLogin()
                "open" -> api.openComposioLogin(open)
                else -> {
                    going = false
                    made = api.composioConnect(app.slug, existing, "", open).id
                    accounts.refresh()
                    here.all.connectors.refresh()
                }
            }
            // Read before the next step is chosen: what was known says the step is still missing.
            if (step != "connect") { cli.value = api.composioCli(); ready.refresh() }
        }
    }
    Sheet("Connect ${app.name}", close, busy = work.busy && ready.value == true, error = work.error,
        out = { PlainButton(if (active) "Close" else "Not now", onClick = close) },
        main = {
            when {
                active -> MainButton(done) { made?.let(finished) }
                may && ready.settled && (ready.value == true || phase in STEPS) -> MainButton(
                    when {
                        made != null || (going && phase == "waiting") -> "Open sign-in again"
                        going -> "One moment…"
                        else -> "Connect ${app.name}"
                    },
                    enabled = !work.busy && (!going || phase == "waiting"),
                ) {
                    browserError = false
                    asked = ""
                    going = true
                }
            }
        },
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            AppMark(app.slug, app.name, 28.dp, bare = true)
            Text(app.description.ifEmpty { app.name })
        }
        when {
            !may -> Note(ON_THE_COMPUTER)
            active -> Alert("${app.name} is connected.", tone = AlertTone.SUCCESS)
            made != null -> Note(when (current?.status) {
                "failed", "expired", "disconnected" -> "The sign-in did not finish. Try again."
                else -> "Waiting for you to sign in to ${app.name}. Come back here when you’re done."
            })
            going && phase == "waiting" -> Note("Sign in to Composio in the browser, or make a free account there. ${app.name} is next.")
            going && (phase == "missing" || phase == "installing") -> Loading("Getting Composio ready. This takes a minute, and only the first time.")
            phase == "unsupported" || phase == "wrong_version" -> {
                Note(cli.value?.error ?: "Composio cannot run on this computer.")
                PlainButton("Composio settings") { close(); here.go(SettingsRoute("tools")) }
            }
            else -> {
                Note(if (policy.value?.outsideCallsNeedApproval == false) "Your bots may use it without asking you, as your company's settings say." else "Your bots ask you before everything they do in it. You can change that later.")
                Note(THROUGH)
                if (ready.value == false && phase != null && phase != "signed_in") Note("The first time, you also sign in to Composio. It’s free.")
                if (phase == "missing" && install != null) {
                    var show by remember { mutableStateOf(false) }
                    PlainButton("Advanced") { show = !show }
                    if (show) {
                        Note("zerohead first installs a small program from Composio on the computer, with this command.")
                        Exact(install)
                    }
                }
            }
        }
        if (!going && phase == "missing") cli.value?.install?.error?.let { Alert(it) }
        if (browserError) Alert("The browser could not open the sign-in. Try again.")
        (ready.error ?: cli.error)?.let { Failed("Could not check Composio.", onRetry = { ready.refresh(); cli.refresh() }) }
        if (accounts.error != null && made != null) Failed("Could not check the account.", onRetry = accounts::refresh)
    }
}

private val STEPS = setOf("missing", "installing", "signed_out", "waiting", "signed_in")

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
