package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.InstallChanges
import app.zerohead.mobile.data.install
import app.zerohead.mobile.data.integrations
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here

@Composable
internal fun OpenRouterCard(here: Here) {
    val status = rememberLive(here.computer, "settings-openrouter", InstallChanges::openRouter) { here.computer.install.openRouter() }
    val work = rememberWork()
    val key = remember(here.computer) { TextFieldState() }
    var replacing by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val saved = status.value?.key?.set
    SettingsCard("OpenRouter", Lucide.Route, head = { Note(if (saved == null) "Checking…" else if (saved) "Set" else "Not set") }) {
        Note("Run Pi and OpenCode agents on models from OpenRouter with one key. zerohead seals the key on the computer, passes it only in each run's environment, and never writes it to your tool folders.")
        Loaded(status, "Checking OpenRouter…") { current ->
            current.verifiedAt?.let { Note("Last verified ${clockTime(it, here.all.now)}.") }
            current.error?.let { Alert(it, tone = AlertTone.WARNING) }
            Trouble(work.error)
            notice?.let { Note(it) }
            if (!here.levels.hasRemoteSettings) Note(ON_THE_COMPUTER)
            else if (!current.key.set || replacing) {
                val save: () -> Unit = {
                    if (key.text.isNotBlank() && !work.busy) {
                        val typed = key.text.toString().trim()
                        key.edit { replace(0, length, "") }
                        work.run {
                            notice = null
                            status.value = here.computer.integrations.saveOpenRouter(typed)
                            replacing = false
                            notice = "Key saved. OpenRouter accepted it."
                        }
                    }
                }
                Field("OpenRouter key", hint = "Typed once. Checked with OpenRouter, then sealed on the computer and never shown again.") {
                    PasswordInput(key, "OpenRouter key", enabled = !work.busy, onGo = save)
                }
                Actions {
                    Button(if (work.busy) "Checking…" else "Save and test key", icon = Lucide.KeyRound, enabled = !work.busy && key.text.isNotBlank(), onClick = save)
                    if (replacing) PlainButton("Cancel", enabled = !work.busy) { key.edit { replace(0, length, "") }; replacing = false }
                }
            } else Actions {
                Button("Test key", enabled = !work.busy) {
                    work.run {
                        notice = null
                        val (accepted, checked) = here.computer.integrations.testOpenRouter()
                        status.value = checked
                        if (accepted) notice = "OpenRouter accepted the key."
                        else if (checked.error == null) error("OpenRouter refused the saved key.")
                    }
                }
                Button("Replace key", enabled = !work.busy) { notice = null; replacing = true }
                PlainButton("Remove key", enabled = !work.busy) { remove = true }
            }
            val tools = here.all.tools.value
            if (here.levels.hasRemoteSettings && tools != null && tools.none { it.harness in setOf("pi", "opencode") && it.state == "connected" }) {
                TextLink("Connect Pi or OpenCode in Agent tools") { here.go(AgentToolsRoute) }
                Note("Connect a tool to run agents on OpenRouter.")
            }
            Note("If you saved an OpenRouter key inside OpenCode itself, OpenCode uses that key first.")
        }
    }
    if (remove && here.levels.hasRemoteSettings) ConfirmSheet("Remove the OpenRouter key?",
        "Agents using OpenRouter will wait until you add a key again.", "Remove key", { remove = false }, calm = true,
    ) {
        status.value = here.computer.integrations.removeOpenRouter()
        remove = false
        replacing = false
        notice = "OpenRouter key removed."
    }
}
