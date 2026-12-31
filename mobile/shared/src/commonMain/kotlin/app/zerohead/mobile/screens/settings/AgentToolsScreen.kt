package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.agentTools
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.HoldRestart
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.OTHER_PROGRAM
import app.zerohead.mobile.lib.abilityWords
import app.zerohead.mobile.lib.signInAdvice
import app.zerohead.mobile.lib.toolLine
import app.zerohead.mobile.lib.wordsBehind
import app.zerohead.mobile.model.HarnessInfo
import app.zerohead.mobile.model.SettingsHarnessResult
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.delay

@Composable
internal fun AgentToolsScreen(here: Here) {
    Screen(here.onBack) {
        item {
            Say("Agent tools", "Claude Code, Codex and the others run your agents. Only a tool you connect runs them.")
            TextLink("Settings") { here.sections.open(Section.SETTINGS, SettingsRoute("tools")) }
            if (here.companies.isEmpty()) Button("Back to your first bot",
                kind = if (here.all.tools.value.orEmpty().any { it.state == "connected" }) ButtonKind.PRIMARY else ButtonKind.SECONDARY) { here.sections.open(Section.TODAY) }
        }
        live(here.all.tools, "Looking for your agent tools…") { tools ->
            val (other, known) = tools.partition { it.harness == OTHER_PROGRAM && it.state != "connected" }
            known.forEach { tool -> item(tool.harness) { AgentToolRow(here, tool) } }
            other.forEach { tool ->
                item("advanced") {
                    var advanced by rememberSaveable { mutableStateOf(false) }
                    Hairline()
                    Fold("Advanced", advanced, { advanced = it }) { AgentToolRow(here, tool) }
                }
            }
        }
    }
}

@Composable
private fun AgentToolRow(here: Here, info: HarnessInfo) {
    var answer by remember(info) { mutableStateOf<SettingsHarnessResult?>(null) }
    val current = answer?.harness ?: info
    val api = here.computer.agentTools
    val work = rememberWork()
    val installing = current.install?.run?.state == "running"
    val present = current.state != "not_installed"
    val connected = current.state == "connected"
    val lostAfterInstall = !present && current.install?.run?.state == "succeeded"
    var details by rememberSaveable { mutableStateOf(false) }
    var inspectModels by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var path by remember { mutableStateOf("") }
    var behind by remember { mutableStateOf("") }
    HoldRestart { !present && (path.isNotBlank() || behind.isNotBlank()) }
    val other = current.harness == OTHER_PROGRAM
    val uri = LocalUriHandler.current
    val run = current.install?.run
    val showDetails = details || other && !present || installing || run?.state == "failed" || lostAfterInstall
    val act: (suspend () -> SettingsHarnessResult) -> Unit = { call ->
        work.run { answer = call(); here.all.tools.refresh() }
    }
    LaunchedEffect(info.harness) {
        if (present && current.check == null) act { api.check(info.harness) }
    }
    LaunchedEffect(installing) {
        while (installing) {
            delay(1000)
            here.all.tools.refresh()
        }
    }
    Hairline()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(if (current.harness == "claude_code") Lucide.Bot else Lucide.TerminalSquare, size = 17.dp)
        Column(Modifier.weight(1f)) {
            Text(current.label, style = Zh.type.cardTitle)
            Note(if (other && !present) "A program that is not on this list" else toolLine(current))
        }
        if (!installing) when {
            connected -> PlainButton("Disconnect", Modifier.semantics { contentDescription = "Disconnect ${current.label}" },
                enabled = !work.busy) { confirm = "disconnect" }
            present -> Button(if (work.busy) "Connecting…" else "Connect", Modifier.semantics { contentDescription = "Connect ${current.label}" },
                kind = ButtonKind.PRIMARY, enabled = !work.busy) { act { api.connect(current.harness) } }
            current.install?.supported == true && !lostAfterInstall ->
                Button(if (run?.state == "failed") "Try again" else "Install", Modifier.semantics { contentDescription = "Install ${current.label}" },
                    enabled = !work.busy) { confirm = "install" }
        }
    }
    if (connected) ToolSignIn(here.computer, current) { here.all.tools.refresh() }
    // What it needs and cannot do is said before it is chosen. After that it is under Details.
    if (!connected || showDetails) current.notes.forEach { Note(it) }
    if (!other || present) PlainButton(if (showDetails) "Hide details" else "Details", icon = if (showDetails) Lucide.ChevronDown else Lucide.ChevronRight) { details = !showDetails }
    answer?.notice?.let { Note(it) }
    Trouble(work.error)
    if (showDetails) {
        if (present) {
            current.path?.let { SettingRow("Where it is", it) }
            SettingRow("Version", current.version ?: if (work.busy) "Looking…" else "Not checked")
            SettingRow("Sign-in", when (current.check?.signIn) {
                "signed_in" -> "Signed in"
                "not_signed_in" -> "Not signed in"
                "unknown" -> "Not known"
                else -> "Not checked"
            })
            abilityWords(current)?.let { Note(it) }
            current.check?.problem?.let { Note(it) }
            if (!connected) signInAdvice(current)?.let { Note(it) }
            if (current.check?.signIn == "unknown") current.check.note?.let { Note(it) }
        }
        if (current.missing) Note("The program is no longer where zerohead found it. Agents that use ${current.label} cannot start a run. Install it again, or disconnect it and connect it from its new place.")
        if (connected) {
            val file = current.settingsFile
            Note(if (file == null) "zerohead adds nothing to ${current.label}'s own settings. It gives ${current.label} its tools for each run."
                else "zerohead added one entry, zerohead, to $file. It holds no secret. While ${current.label} is connected, zerohead puts it back before each run. Disconnect removes it and nothing else.")
        }
        if (!present) {
            current.install?.takeIf { !it.supported && !other }?.let { install ->
                Note("zerohead cannot install ${current.label} on this computer. Follow the vendor's steps, then connect it here.")
                if (install.vendorUrl.startsWith("https://")) TextLink("The vendor's steps") { uri.openUri(install.vendorUrl) }
            }
            val connect: () -> Unit = {
                if (path.isNotBlank()) act { api.connect(current.harness, path.trim(), if (other) wordsBehind(behind) else null) }
            }
            Field(if (other) "Where is the program? Give its full path. It has to speak the Agent Client Protocol." else "Installed somewhere else? Give its full path.") {
                Input(path, { path = it }, "Full path", placeholder = "/home/you/bin/${current.program.ifEmpty { "my-agent" }}", enabled = !work.busy, onGo = connect)
            }
            if (other) Field("What stands behind the path, if anything. Its maker says what.") {
                Input(behind, { behind = it }, "Behind the path", placeholder = "acp", enabled = !work.busy, onGo = connect)
            }
            Button("Connect", enabled = !work.busy && path.isNotBlank(), onClick = connect)
        }
        run?.let {
            Note(when (it.state) {
                "running" -> "Installing ${current.label}…"
                "succeeded" -> "The installer of ${current.label} finished."
                else -> "The install of ${current.label} failed."
            })
            it.error?.let { reason -> Note(reason) }
            if (it.output.isNotEmpty()) Text(it.output.joinToString("\n"))
        }
        if (present) PlainButton("Check again", enabled = !work.busy) { act { api.check(current.harness) } }
        if (present) {
            PlainButton(if (inspectModels) "Hide models" else "Models") { inspectModels = !inspectModels }
            if (inspectModels) ToolModels(here, current.harness)
        }
    }
    if (confirm == "disconnect") {
        ConfirmSheet("Disconnect ${current.label}?",
            "Agents that use ${current.label} will start no new run until you connect it again. A run that is going finishes.",
            "Disconnect ${current.label}", { confirm = null }, calm = true,
        ) {
            answer = api.disconnect(current.harness)
            here.all.tools.refresh()
            confirm = null
        }
    }
    val install = current.install
    if (confirm == "install" && install?.supported == true) {
        Sheet("Install ${current.label}?", { confirm = null }, busy = work.busy, error = work.error,
            out = { PlainButton("Cancel") { confirm = null } },
            main = {
                MainButton("Install it", enabled = !work.busy) {
                    work.run {
                        answer = api.install(current.harness, install.command)
                        here.all.tools.refresh()
                        confirm = null
                    }
                }
            },
        ) {
            var command by remember { mutableStateOf(false) }
            Text("zerohead downloads ${current.label} with its maker's own installer and installs it on this computer, for you only. zerohead does not check that installer.")
            if (install.vendorUrl.startsWith("https://")) TextLink("The maker's page") { uri.openUri(install.vendorUrl) }
            Fold("What will be run", command, { command = it }) {
                Text(install.command, style = Zh.type.code)
                CopySetting("Copy command", install.command)
            }
        }
    }
}

@Composable
private fun ToolModels(here: Here, id: String) {
    val models = rememberLive(here.computer, "tool-models/$id", { false }) { here.computer.agentTools.models(id) }
    val work = rememberWork()
    var older by rememberSaveable { mutableStateOf(false) }
    Loaded(models, "Loading models…") { catalogs ->
        val catalog = catalogs.firstOrNull { it.harness == id }
        if (catalog == null || catalog.models.isEmpty()) Note("No models are listed.")
        else {
            catalog.accountNote?.let { Note(it) }
            catalog.problem?.let { Note(it) }
            catalog.models.filter { older || !it.secondary }.forEach { model -> Text(model.label) }
            if (catalog.models.any { it.secondary }) PlainButton(if (older) "Hide older models" else "Show older models") { older = !older }
        }
        Button("Refresh models", enabled = !work.busy) {
            work.run { models.value = here.computer.agentTools.models(id, refresh = true) }
        }
        Trouble(work.error)
    }
}
