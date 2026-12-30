package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import app.zerohead.mobile.data.ComposioSettingsChanges
import app.zerohead.mobile.data.composioSettings
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import kotlinx.coroutines.delay

@Composable
internal fun ComposioCard(here: Here) {
    val api = here.computer.composioSettings
    val cli = rememberLive(here.computer, "composio-cli", ComposioSettingsChanges::status) { api.cli() }
    val data = rememberLive(here.computer, "composio-status", ComposioSettingsChanges::status) { api.status() }
    val work = rememberWork()
    val mayChange = here.levels.hasRemoteSettings
    val uri = LocalUriHandler.current
    val secret = remember(here.computer) { TextFieldState() }
    var showKey by remember { mutableStateOf(false) }
    var replacing by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val status = data.value
    val current = cli.value
    val phase = current?.word("phase")
    val offered = current?.flag("offered") == true
    val keySet = status?.objectAt("key")?.flag("set") == true
    val act: (suspend () -> Unit) -> Unit = { call -> work.run { notice = null; call() } }
    val installer = current?.objectAt("install")
    val command = installer?.word("command")
    val installing = phase == "installing" || installer?.word("state") == "running"
    LaunchedEffect(phase, installing) {
        while (phase == "waiting" || installing) {
            delay(2000)
            cli.refresh()
        }
    }
    SettingsCard("Composio", Lucide.Plug, head = {
        Note(when {
            phase == "signed_in" -> "Signed in"
            keySet -> "Set"
            current != null || status != null -> "Not set"
            else -> "Checking…"
        })
    }) {
        Note(if (offered) "Connect Gmail, Slack and other apps by signing in to Composio on the computer. zerohead runs Composio's CLI on the computer."
            else "Connect Gmail, Google Calendar, Slack, GitHub, Linear, Notion and other apps through your own Composio project. zerohead seals your project key on the computer and never sends it back to the app.")
        cli.error?.let { Trouble(it); PlainButton("Try again", onClick = cli::refresh) }
        if (current != null && offered) {
            if (phase == "signed_in") Note("Signed in as ${current.word("email") ?: "your Composio account"}.")
            if (phase == "waiting") Note("Waiting for you to sign in…")
            if (phase == "wrong_version") Note("Composio needs version ${current.word("needed_version").orEmpty()} on the computer.")
            current.word("consumer_notice")?.let { Note(it) }
            current.word("error")?.let { Alert(it) }
            if (phase == "missing" && command != null) Text(command)
            installer?.word("error")?.let { Alert(it) }
            if (installing) Note("Installing…")
            val output = installer?.words("output").orEmpty()
            if (output.isNotEmpty()) Text(output.joinToString("\n"))
            if (mayChange) Actions {
                if (phase == "missing" && command != null) Button("Install", enabled = !work.busy && installer.word("state") != "running") { confirm = "install" }
                if (phase == "signed_out" || phase == "wrong_version") Button("Sign in", enabled = !work.busy && phase != "wrong_version") {
                    act { cli.value = api.login() }
                }
                if (phase == "waiting") current.word("login_url")?.takeIf { it.startsWith("https://") }?.let { url ->
                    TextLink("Open the sign-in page") { uri.openUri(url) }
                }
                if (phase == "signed_in" || phase == "waiting") PlainButton(if (phase == "waiting") "Cancel" else "Sign out", enabled = !work.busy) {
                    act { cli.value = api.logout() }
                }
            }
        } else if (current != null) Note("On Windows, Composio uses a project key.")
        status?.millis("verified_at")?.let { Note("Last verified ${clockTime(it, here.all.now)}.") }
        status?.word("error")?.let { Alert(it) }
        data.error?.let { Trouble(it); PlainButton("Try again", onClick = data::refresh) }
        Trouble(work.error)
        notice?.let { Note(it) }
        if (offered && !keySet && !replacing && !showKey) {
            Hairline()
            Note("CLI sign-in connects one account per app for tools. Triggers and multiple accounts for the same app need a Composio project API key.")
            if (mayChange) PlainButton("Use a project key instead") { showKey = true }
        }
        if (!mayChange) Note(ON_THE_COMPUTER)
        if (mayChange && status != null && (!offered || keySet || showKey)) {
            if (!keySet || replacing) {
                val save: () -> Unit = {
                    if (secret.text.isNotBlank() && !work.busy) {
                        val key = secret.text.toString().trim()
                        secret.edit { replace(0, length, "") }
                        act {
                            data.value = api.saveKey(key)
                            replacing = false
                            notice = "Key saved and verified with Composio."
                            cli.refresh()
                        }
                    }
                }
                Field("Composio API key", hint = "Open your Composio project, then Settings, API Keys. The project key starts with ak_. zerohead verifies it once and seals it on the computer.") {
                    PasswordInput(secret, "Composio API key", enabled = !work.busy, onGo = save)
                }
                Actions {
                    Button(if (work.busy) "Checking…" else "Save and test key", icon = Lucide.KeyRound, enabled = !work.busy && secret.text.isNotBlank(), onClick = save)
                    if (replacing) PlainButton("Cancel", enabled = !work.busy) { secret.edit { replace(0, length, "") }; replacing = false }
                }
            } else Actions {
                Button("Test key", enabled = !work.busy) {
                    act {
                        val result = api.testKey()
                        result.objectAt("status")?.let { data.value = it }
                        if (result.flag("ok")) notice = "Key is working."
                        else error(result.objectAt("status")?.word("error") ?: "Composio rejected the saved key.")
                    }
                }
                Button("Import from Composio", enabled = !work.busy) {
                    act {
                        val result = api.importAccounts(here.company.id)
                        val imported = result.objects("imported")
                        val expired = result.words("expired")
                        val skipped = result.number("skipped") ?: 0
                        val suffix = if (skipped > 0) " ($skipped skipped)" else ""
                        notice = when {
                            imported.isNotEmpty() -> "Imported ${imported.size}: ${imported.mapNotNull { it.word("name") }.joinToString(", ")}$suffix."
                            expired.isNotEmpty() -> "Marked ${expired.size} vanished or revoked account(s) expired$suffix."
                            skipped > 0 -> "No new active accounts imported$suffix."
                            else -> "No new active accounts found in your Composio project."
                        }
                    }
                }
                Button("Replace key", enabled = !work.busy) { notice = null; replacing = true }
                PlainButton("Remove key", enabled = !work.busy) { confirm = "remove" }
            }
        }
        status?.objectAt("triggers")?.takeIf { keySet }?.let { triggers ->
            Hairline()
            if (!triggers.flag("linked")) {
                NeedsAccount("To receive events from Composio, add this computer to a free zerohead account.")
                if (mayChange && triggers.flag("on")) PlainButton("Turn off triggers", enabled = !work.busy) { confirm = "triggers" }
            } else if (triggers.flag("on")) {
                Note("Triggers are on. Composio sends events, such as a new email, to zerohead Connect, which keeps them encrypted for the computer until it takes them.")
                if (mayChange) PlainButton("Turn off triggers", enabled = !work.busy) { confirm = "triggers" }
            } else {
                Note("Triggers are off. Turned on, Composio sends events, such as a new email, to zerohead Connect, which keeps them encrypted for the computer. Add triggers on each app's page.")
                if (mayChange) Button("Turn on triggers", enabled = !work.busy) { act { data.value = api.triggers(true) } }
                TextLink("Link it in Settings → Remote access") { here.go(SettingsRoute("devices", "remote-access")) }
            }
        }
    }
    if (mayChange) when (confirm) {
        "install" -> if (command != null) Sheet("Install Composio?", { confirm = null }, busy = work.busy, error = work.error,
            out = { PlainButton("Cancel", enabled = !work.busy) { confirm = null } },
            main = { MainButton("Install", enabled = !work.busy) { act { cli.value = api.install(command); confirm = null } } },
        ) { Text(command) }
        "remove" -> ConfirmSheet("Remove the Composio key?",
            "Agents will not be able to run Composio tools until you save a key again.", "Confirm remove", { confirm = null }, calm = true,
        ) {
            data.value = api.removeKey(); cli.refresh(); confirm = null; notice = "Composio key removed."
        }
        "triggers" -> ConfirmSheet("Turn off triggers?",
            "Composio stops sending events to the computer, and events waiting at zerohead Connect are dropped. Your triggers stay, and work again when you turn triggers back on.",
            "Turn them off", { confirm = null }, calm = true,
        ) { data.value = api.triggers(false); confirm = null }
    }
}
