package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.SettingRow
import app.zerohead.mobile.parts.SettingsCard
import app.zerohead.mobile.parts.Tabs
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.screens.start.ForgetSheet
import app.zerohead.mobile.shell.Here

/** The five parts of Settings, with the names of `web/src/lib/settings.ts`. */
enum class SettingsSection(val label: String, val icon: ImageVector) {
    GENERAL("General", Lucide.SlidersHorizontal),
    COMPANY("Company", Lucide.Building2),
    TOOLS("Tools & integrations", Lucide.Cpu),
    NOTIFICATIONS("Notifications & bridge", Lucide.Bell),
    DEVICES("Devices & remote", Lucide.Laptop),
    ;

    val id: String get() = name.lowercase()

    fun about(company: String): String = when (this) {
        GENERAL -> "Theme, run limits, updates and account preferences."
        COMPANY -> "Policies, defaults and bundles for $company."
        TOOLS -> "Agent tools, browser, project trackers, voice, OpenRouter and Composio."
        NOTIFICATIONS -> "Push alerts on this device and the chat bridge."
        DEVICES -> "Connection state, this device, Connect and paired devices."
    }

    companion object {
        fun of(id: String): SettingsSection = entries.firstOrNull { it.id == id } ?: GENERAL
    }
}

@Composable
fun SettingsScreen(here: Here, first: String) {
    // By its name, which every phone can keep.
    var open by rememberSaveable(first) { mutableStateOf(first) }
    val section = SettingsSection.of(open)
    Screen(here.onBack) {
        item { Say("Settings", section.about(here.company.name)) }
        item { Tabs(SettingsSection.entries.map { Option(it, it.label) to it.icon }, section, { open = it.id }, Modifier.padding(top = 14.dp).fillMaxWidth()) }
        // Each section's cards are here, one file for each card.
        item(key = section) {
            Column(Modifier.padding(top = 16.dp), Arrangement.spacedBy(16.dp)) {
                when (section) {
                    SettingsSection.GENERAL -> {
                        AppearanceCard(here.phone.appearance)
                        OnTheWeb("Run limits, updates and old chats")
                    }
                    SettingsSection.COMPANY -> OnTheWeb("The company's policies, approvals, workspaces, fallback models and export")
                    SettingsSection.TOOLS -> OnTheWeb("Agent tools, the operator, OpenRouter, the browser, project trackers, Composio and voice")
                    SettingsSection.NOTIFICATIONS -> OnTheWeb("Push alerts and the chat bridge")
                    SettingsSection.DEVICES -> {
                        ThisPhoneCard(here)
                        OnTheWeb("Pairing a device, remote access and the paired devices")
                    }
                }
            }
        }
    }
}

/** What a section does not have here yet. */
@Composable
private fun OnTheWeb(what: String) =
    Note("$what are not in the phone app yet. They are in zerohead on your computer, and at connect.zerohead.app in the browser.")

/** The computer this phone reaches, and the ways to leave it. */
@Composable
private fun ThisPhoneCard(here: Here) {
    val stage = here.phone.stage
    val paired = stage.signIn.paired
    val connection by here.computer.rpc.state.collectAsStateWithLifecycle()
    val work = rememberWork()
    var leaving by rememberSaveable { mutableStateOf(false) }
    SettingsCard(
        "This phone", Lucide.Smartphone,
        actions = {
            Actions {
                if (!paired) Button("Choose another computer", enabled = !work.busy) { work.run { here.phone.account.leaveComputer() } }
                Button(if (paired) "Forget this computer" else "Sign out", kind = ButtonKind.GHOST, enabled = !work.busy) { leaving = true }
            }
        },
    ) {
        val version = (connection as? ConnectionState.Connected)?.server?.version
        SettingRow(stage.computer.name, if (connection is ConnectionState.Connected) "Connected" + version?.let { ", zerohead $it" }.orEmpty() else "Not connected right now")
        stage.signIn.email?.let { SettingRow("Signed in as", it) }
        SettingRow("zerohead for phones", here.phone.appVersion)
        work.error?.let { Alert(it) }
    }
    if (leaving) ForgetSheet(here.phone.account, paired) { leaving = false }
}
