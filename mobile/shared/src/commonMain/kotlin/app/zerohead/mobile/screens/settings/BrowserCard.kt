package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import app.zerohead.mobile.data.BrowserSettingsChanges
import app.zerohead.mobile.data.browserSettings
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.JsonObject

private val browserInstructions = """# macOS
brew install --cask google-chrome

# Linux (Debian / Ubuntu)
sudo apt-get update && sudo apt-get install -y chromium-browser

# Windows / WSL
winget install --id Google.Chrome -e"""

@Composable
internal fun BrowserCard(here: Here) {
    val status = rememberLive(here.computer, "browser-status", BrowserSettingsChanges::status) { here.computer.browserSettings.status() }
    SettingsCard("Managed browser", Lucide.Globe, head = {
        if (status.value != null) PlainButton("Re-check", icon = Lucide.RefreshCw, onClick = status::refresh)
    }) {
        Loaded(status, "Checking Chromium setup…") { current ->
            Note("Agents browse with a local Chromium installation inside an isolated profile per company. zerohead never attaches to your personal browser profile.")
            val binary = current.objectAt("binary")
            val name = when (binary?.word("kind")) {
                "chrome" -> "Google Chrome"
                "chromium" -> "Chromium"
                "edge" -> "Microsoft Edge"
                "brave" -> "Brave"
                null -> "Chromium binary"
                else -> "Chromium-based browser"
            }
            SettingRow(name, when (val value = current.word("status")) {
                "ok" -> "Ready"
                "missing" -> "Needs setup"
                "error" -> "Needs attention"
                else -> value.orEmpty()
            })
            current.word("message")?.let { Note(it) }
            if (binary != null) {
                val source = when (binary.word("source")) {
                    "path" -> "System PATH"
                    "configured" -> "Configured path"
                    "known_location" -> "Standard location"
                    else -> null
                }
                Note(listOfNotNull(binary.word("path"), binary.word("version"), source).joinToString(" · "))
            }
            current.words("warnings").forEach { Note(it) }
            if (!current.flag("ready")) {
                val instructions = listOfNotNull(current.word("install_hint")?.trim()?.takeIf(String::isNotEmpty), browserInstructions).joinToString("\n\n")
                Label("Install Chrome, Chromium, Edge, or Brave on the computer, then re-check")
                Text(instructions)
                Actions {
                    CopySetting("Copy instructions", instructions)
                    PlainButton("Re-check", onClick = status::refresh)
                }
            }
            current.objectAt("config")?.let { BrowserRuntimeConfig(here, it, status::refresh) }
            if (here.company.id.isEmpty()) Note("Create or select a company to configure isolated browser profiles, domain rules, and approval policies.")
            else {
                BrowserProfile(here, current, status::refresh)
                BrowserPolicy(here)
            }
        }
    }
}

@Composable
private fun BrowserRuntimeConfig(here: Here, current: JsonObject, refresh: () -> Unit) {
    val work = rememberWork()
    val enabled = here.levels.hasRemoteSettings
    val oldBinary = current.word("binary_path").orEmpty()
    val oldPages = current.word("max_concurrent_pages").orEmpty()
    val oldIdle = current.word("idle_shutdown_secs").orEmpty()
    var path by remember(oldBinary) { mutableStateOf(oldBinary) }
    var pages by remember(oldPages) { mutableStateOf(oldPages) }
    var idle by remember(oldIdle) { mutableStateOf(oldIdle) }
    var notice by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val dirty = path.trim() != oldBinary || pages.trim() != oldPages || idle.trim() != oldIdle
    app.zerohead.mobile.desktop.HoldRestart { dirty }
    val changed: () -> Unit = { notice = null; problem = null }
    Hairline()
    Label("Runtime on the computer")
    if (!enabled) Note(ON_THE_COMPUTER)
    Field("Chromium binary path", hint = "Leave empty to auto-discover Chrome, Chromium, Edge, or Brave on the computer.") {
        Input(path, { path = it; changed() }, "Chromium binary path", placeholder = "Auto-discover", enabled = enabled && !work.busy)
    }
    Field("Concurrent page cap", hint = "Maximum open tabs across managed sessions (1–32).") {
        Input(pages, { pages = it; changed() }, "Concurrent page cap", enabled = enabled && !work.busy, options = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    Field("Idle shutdown (seconds)", hint = "Close Chromium after inactivity (30–86,400 seconds).") {
        Input(idle, { idle = it; changed() }, "Idle shutdown (seconds)", enabled = enabled && !work.busy, options = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    if (enabled) Button(if (work.busy) "Saving…" else "Save runtime settings", enabled = dirty && !work.busy) {
        changed()
        val pageCap = runLimitValue(pages, 1, 32)
        val seconds = runLimitValue(idle, 30, 86_400)
        if (pageCap == null) problem = "Concurrent page cap must be a whole number between 1 and 32."
        else if (seconds == null) problem = "Idle shutdown timeout must be a whole number between 30 and 86,400 seconds."
        else work.run {
            here.computer.browserSettings.save(path.trim(), pageCap, seconds)
            notice = "Browser runtime settings saved."
            refresh()
        }
    }
    notice?.let { Note(it) }
    Trouble(problem)
    Trouble(work.error)
}

@Composable
private fun BrowserProfile(here: Here, status: JsonObject, refresh: () -> Unit) {
    var confirm by remember(here.company.id) { mutableStateOf(false) }
    var notice by remember(here.company.id) { mutableStateOf<String?>(null) }
    val profile = status.objects("profiles").firstOrNull { it.word("company_id") == here.company.id }
    val active = status.objects("active_sessions").any { it.word("company_id") == here.company.id && it.flag("running") }
    Hairline()
    SettingRow("Isolated company profile", if (active) "Active" else if (profile != null) "Created" else "Not created yet")
    if (profile == null) Note("Created automatically under this company's data folder the first time an agent opens a page.")
    else profile.word("profile_dir")?.let { Note(it) }
    if (here.levels.hasRemoteSettings) Button("Reset profile", enabled = profile != null, icon = Lucide.RotateCcw) { notice = null; confirm = true }
    else Note("Resetting a browser profile is only available on the computer running zerohead.")
    notice?.let { Note(it) }
    if (confirm && here.levels.hasRemoteSettings) ConfirmSheet("Reset this company's browser profile?",
        "Cookies, logins, and local site storage for this company will be removed, and any active browser session will stop.",
        "Confirm reset profile", { confirm = false }, calm = true,
    ) {
        val removed = here.api.browserSettings.reset()
        notice = if (removed) "Company browser profile reset. Cookies and site data were cleared." else "No saved browser profile existed for this company."
        confirm = false
        refresh()
    }
}

private val policyModes = listOf(
    Triple("consequential_writes", "Consequential writes (default)", "Asks before form submissions, downloads, uploads, script execution, or storage writes."),
    Triple("all_writes", "All writes", "Asks before any click, typing, form input, or mutating browser action."),
    Triple("off", "Off", "Agents act without write approvals. Scheme, SSRF, and domain rules still apply."),
)

@Composable
private fun BrowserPolicy(here: Here) {
    val policy = rememberLive(here.computer, here.key("browser-policy"), { false }) { here.api.browserSettings.policy() }
    val work = rememberWork()
    var notice by remember(here.company.id) { mutableStateOf<String?>(null) }
    Hairline()
    Label("Company security and approval policy")
    Note("Applies to every agent in this company with managed browser access enabled. Enable access per agent on each agent's page.")
    Loaded(policy, "Loading company browser policy…") { current ->
        val savedApproval = current.word("approval_policy") ?: "consequential_writes"
        val savedLocalhost = current.flag("allow_localhost")
        val savedAllowed = current.words("allowed_domains")
        val savedBlocked = current.words("blocked_domains")
        var approval by remember(current) { mutableStateOf(savedApproval) }
        var localhost by remember(current) { mutableStateOf(savedLocalhost) }
        var allowed by remember(current) { mutableStateOf(savedAllowed.joinToString("\n")) }
        var blocked by remember(current) { mutableStateOf(savedBlocked.joinToString("\n")) }
        val dirty = approval != savedApproval || localhost != savedLocalhost ||
            browserDomains(allowed) != savedAllowed || browserDomains(blocked) != savedBlocked
        Label("Write approval policy")
        policyModes.forEach { (id, title, detail) ->
            Choice(title, detail, approval == id, !work.busy) { approval = id; notice = null }
        }
        Field("Domain allowlist", hint = "One domain per line (for example, example.com or *.docs.example.com). Leave empty to permit any public domain.") {
            Input(allowed, { allowed = it; notice = null }, "Domain allowlist", rows = 3, enabled = !work.busy)
        }
        Field("Domain blocklist", hint = "One domain per line. Blocklist always takes precedence over the allowlist.") {
            Input(blocked, { blocked = it; notice = null }, "Domain blocklist", rows = 3, enabled = !work.busy)
        }
        Check("Allow localhost dev previews", localhost, { localhost = it; notice = null }, enabled = !work.busy,
            hint = "Permits loopback addresses for local web development. Private LAN and cloud metadata IPs remain blocked.")
        if (localhost) Note("Loopback access is enabled for this company: browser-enabled agents can reach local dev servers bound to localhost on the computer. Private LAN and cloud metadata addresses remain blocked.")
        app.zerohead.mobile.desktop.HoldRestart { dirty }
        Button(if (work.busy) "Saving…" else "Save policy", enabled = dirty && !work.busy) {
            work.run {
                policy.value = here.api.browserSettings.savePolicy(approval, localhost, browserDomains(allowed), browserDomains(blocked))
                notice = "Company browser policy saved."
            }
        }
        notice?.let { Note(it) }
        Trouble(work.error)
    }
}
