package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.CompanySettingsChanges
import app.zerohead.mobile.data.SettingsChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.settings
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import kotlinx.coroutines.flow.first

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
        TOOLS -> "Agent tools, operator, OpenRouter, browser, project trackers, Composio and voice."
        NOTIFICATIONS -> "Push alerts on this device and the chat bridge."
        DEVICES -> "Connection state, this device, Connect and paired devices."
    }

    companion object {
        fun of(id: String): SettingsSection = entries.firstOrNull { it.id == id } ?: GENERAL
    }
}

private data class SettingsItem(val id: String, val draw: @Composable () -> Unit)

/** What most owners never need. */
@Composable
private fun Advanced(open: Boolean, content: @Composable () -> Unit) {
    var shown by rememberSaveable(open) { mutableStateOf(open) }
    Column {
        PlainButton("Advanced", icon = if (shown) Lucide.ChevronDown else Lucide.ChevronRight) { shown = !shown }
        if (shown) Box(Modifier.padding(top = 8.dp)) { content() }
    }
}

@Composable
fun SettingsScreen(here: Here, first: String, card: String? = null) {
    var open by rememberSaveable(first, card) { mutableStateOf(first) }
    var anchor by rememberSaveable(first, card) { mutableStateOf(card?.removePrefix("#")) }
    val section = SettingsSection.of(open)
    val state = rememberLazyListState()
    val companySettings = rememberLive(here.computer, here.key("company-settings"), CompanySettingsChanges::policies,
        ask = section == SettingsSection.COMPANY && here.company.id.isNotEmpty(),
    ) { here.api.settings.policies() }
    val oldChats = rememberLive(here.computer, "old-chats-link", SettingsChanges::oldChats,
        ask = section == SettingsSection.GENERAL,
    ) { here.computer.settings.hasOldChats() }
    val cards = when (section) {
        SettingsSection.GENERAL -> buildList {
            add(SettingsItem("appearance") { AppearanceCard(here.phone.appearance, views = here.company.id.isNotEmpty()) })
            if (oldChats.value == true) add(SettingsItem("old-chats") { OldChatsLink(here) })
            add(SettingsItem("concurrency") { ConcurrencyCard(here) })
            add(SettingsItem("runs-per-hour") { RunsPerHourCard(here) })
            add(SettingsItem("updates") { UpdatesCard(here) })
            if (here.levels.hasTelemetry) add(SettingsItem("usage-statistics") { TelemetryCard(here) })
        }
        SettingsSection.COMPANY -> if (here.company.id.isEmpty()) emptyList() else listOf(
            SettingsItem("autonomy") { Label("Autonomy and approvals", top = 5.dp) },
            SettingsItem("instructions") { OwnInstructionsCard(here, companySettings) },
            SettingsItem("hiring") { HiringCard(here, companySettings) },
            SettingsItem("company-skills") { CompanySkillsApprovalCard(here, companySettings) },
            SettingsItem("subagent-control") { SubAgentControlCard(here, companySettings) },
            SettingsItem("connectors") { ConnectorsForAgentsCard(here, companySettings) },
            SettingsItem("outside-tools") { OutsideToolsCard(here, companySettings) },
            SettingsItem("handoffs") { HandoffsCard(here) },
            SettingsItem("execution") { Label("Workspaces, models and export", top = 5.dp) },
            SettingsItem("worktrees") { WorkspaceSettingsCard(here, companySettings) },
            SettingsItem("fallback-models") { DefaultFallbackCard(here, companySettings) },
            SettingsItem("company-bundle") { ExportCompanyCard(here) },
        )
        SettingsSection.TOOLS -> listOf(
            SettingsItem("agent-tools") { AgentToolsSummaryCard(here) },
            SettingsItem("openrouter") { OpenRouterCard(here) },
            SettingsItem("browser") { BrowserCard(here) },
            SettingsItem("trackers") { TrackersCard(here) },
            SettingsItem("composio") { ComposioCard(here) },
            SettingsItem("voice") { VoiceCard(here) },
            SettingsItem("operator") { Advanced(open = anchor == "operator") { OperatorCard(here) } },
        )
        SettingsSection.NOTIFICATIONS -> listOf(
            SettingsItem("notifications") { NotificationsCard(here) },
            SettingsItem("chat-bridge") { ChatBridgeCard(here) },
        )
        SettingsSection.DEVICES -> listOf(
            SettingsItem("connection") { ConnectionCard(here) },
            SettingsItem("this-device") { ThisPhoneCard(here) },
            SettingsItem("pair-device") { PairDeviceCard() },
            SettingsItem("remote-access") { RemoteAccessCard(here) },
            SettingsItem("other-computers") { OtherComputersCard() },
            SettingsItem("paired-devices") { PairedDevicesCard(here) },
        )
    }
    val anchoredIndex = cards.indexOfFirst { it.id == anchor }
    var cardHeight by remember(anchor) { mutableIntStateOf(0) }
    // Without a company there is no bar at the bottom to leave by.
    val back = here.onBack ?: if (here.company.id.isEmpty()) ({ here.sections.open(Section.HOME) }) else null
    val backRow = if (back == null) 0 else 1
    LaunchedEffect(section, anchor, anchoredIndex, backRow) {
        if (anchoredIndex >= 0) {
            snapshotFlow { state.layoutInfo.viewportSize.height }.first { it > 0 }
            state.scrollToItem(anchoredIndex + 2 + backRow)
        } else state.scrollToItem(0)
    }
    Screen(back, state = state) {
        item("settings-title") { Say("Settings", section.about(here.company.name)) }
        item("settings-tabs") {
            val sections = SettingsSection.entries.filter { it != SettingsSection.COMPANY || here.company.id.isNotEmpty() }
            Tabs(sections.map { Option(it, it.label) to it.icon }, section, { next -> open = next.id; anchor = null },
                Modifier.padding(top = 14.dp, bottom = 2.dp))
        }
        if (section == SettingsSection.COMPANY && cards.isEmpty()) {
            item {
                Note("Company policies apply once you create a company. Your install-wide tools, notifications and devices stay available here.")
                TextLink("Back to General") { open = "general"; anchor = null }
                TextLink("Create a company") { here.sections.open(Section.HOME) }
            }
        }
        cards.forEach { cardItem ->
            item(cardItem.id) {
                key(here.company.id) {
                    val measure = if (cardItem.id == anchor) Modifier.onSizeChanged { cardHeight = it.height } else Modifier
                    Box(measure.padding(top = 16.dp)) { cardItem.draw() }
                }
            }
        }
        if (anchoredIndex >= 0) {
            // Keep the target at the top even while cards beneath it are loading.
            item("card-anchor-space") {
                val tail = (state.layoutInfo.viewportSize.height - cardHeight).coerceAtLeast(0)
                Spacer(Modifier.height(with(LocalDensity.current) { tail.toDp() }))
            }
        }
    }
}
