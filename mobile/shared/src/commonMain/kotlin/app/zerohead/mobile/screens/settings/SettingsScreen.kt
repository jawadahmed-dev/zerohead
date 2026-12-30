package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.desktop.DeskNoticesCard
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.desktop.USE_ELSEWHERE
import app.zerohead.mobile.data.CompanySettingsChanges
import app.zerohead.mobile.data.SettingsChanges
import app.zerohead.mobile.data.SpendingChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.settings
import app.zerohead.mobile.data.usage
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.findSettings
import app.zerohead.mobile.lib.settingsIndex
import app.zerohead.mobile.lib.windowsLeft
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.account.AccountContent
import app.zerohead.mobile.screens.data.YourDataCard
import app.zerohead.mobile.screens.data.hasYourDataCard
import app.zerohead.mobile.screens.data.yourDataIndex
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.flow.first

/** The five parts of Settings, with the names of `contract/settingsIndex.ts`. */
enum class SettingsSection(val label: String, val icon: ImageVector) {
    GENERAL("General", Lucide.SlidersHorizontal),
    COMPANY("Your team’s rules", Lucide.Building2),
    TOOLS("Apps and tools", Lucide.Cpu),
    NOTIFICATIONS("Notifications", Lucide.Bell),
    DEVICES("Account and devices", Lucide.Laptop),
    ;

    val id: String get() = name.lowercase()

    val about: String get() = when (this) {
        GENERAL -> "Theme, run limits, updates and account preferences."
        COMPANY -> "What your team may do alone, and how it works."
        TOOLS -> "Agent tools, browser, project trackers, voice, OpenRouter and Composio."
        NOTIFICATIONS -> "Alerts on this phone and the chat bridge."
        DEVICES -> "Your account, the devices in it, and who can let others in."
    }

    /** The same in the desktop app. */
    val aboutHere: String get() = when (this) {
        NOTIFICATIONS -> "Alerts on this computer and the chat bridge."
        else -> about
    }

    companion object {
        fun of(id: String): SettingsSection = entries.firstOrNull { it.id == id } ?: GENERAL
    }
}

/** [also] are the other settings in the same panel, which a link may lead to. */
private class SettingsItem(val id: String, val also: Set<String> = emptySet(), val draw: @Composable () -> Unit)

/** What **Account and devices** took the place of. Links and the search still name them. */
private val OLD_DEVICE_CARDS = setOf("connection", "this-device", "pair-device", "remote-access", "other-computers", "paired-devices")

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
    val usage = rememberLive(here.computer, "usage/windows", SpendingChanges::windows) { here.computer.usage.windows() }
    val left = windowsLeft(usage.value.orEmpty(), here.all.now)
    var search by rememberSaveable { mutableStateOf("") }
    val desk = Zh.desk
    val yourData = hasYourDataCard()
    var rail by remember { mutableStateOf(desk) }
    val localSignIn = LocalPlaces.current?.takeIf { it.localOnly }?.manage
    val cards = when (section) {
        SettingsSection.GENERAL -> buildList {
            add(SettingsItem("appearance") {
                here.phone.platform.trialNumbers?.let { numbers ->
                    val line by produceState("Measuring app memory…", numbers) { value = numbers.line() }
                    Note(line)
                }
                AppearanceCard(here.phone.appearance)
            })
            if (here.levels.hasTimeZone) add(SettingsItem("time-zone") { SettingLines { TimeZoneCard(here) } })
            if (oldChats.value == true) add(SettingsItem("old-chats") { OldChatsLink(here) })
            add(SettingsItem("concurrency", setOf("runs-per-hour", "time-limit", "continue-by-itself")) {
                SettingLines {
                    ConcurrencyCard(here)
                    RunsPerHourCard(here)
                    if (here.levels.hasTimeLimit) {
                        RunMinutesCard(here)
                        ContinueByItselfCard(here)
                    }
                }
            })
            add(SettingsItem("updates") { UpdatesCard(here) })
            if (here.levels.hasTelemetry) add(SettingsItem("usage-statistics") { TelemetryCard(here) })
            if (yourData) add(SettingsItem("your-data") { YourDataCard(here) })
        }
        SettingsSection.COMPANY -> if (here.company.id.isEmpty()) emptyList() else listOf(
            SettingsItem("autonomy") { SettingsLabel("What they may do alone") },
            SettingsItem("outside-tools", setOf("hiring", "instructions", "company-skills", "subagent-control", "connectors")) { TeamRules(here, companySettings) },
            SettingsItem("handoffs") { HandoffsCard(here) },
            SettingsItem("execution") { SettingsLabel("How they work") },
            SettingsItem("worktrees") { WorkspaceSettingsCard(here, companySettings) },
            SettingsItem("fallback-models") { DefaultFallbackCard(here, companySettings) },
            SettingsItem("company-bundle") { ExportCompanyCard(here) },
        )
        SettingsSection.TOOLS -> listOfNotNull(
            SettingsItem("subscriptions") { SubscriptionsCard(here, left) }.takeIf { left.isNotEmpty() },
            SettingsItem("agent-tools") { AgentToolsSummaryCard(here) },
            SettingsItem("openrouter") { OpenRouterCard(here) },
            SettingsItem("browser") { BrowserCard(here) },
            SettingsItem("trackers") { TrackersCard(here) },
            SettingsItem("composio") { ComposioCard(here) },
            SettingsItem("voice") { VoiceCard(here) },
            SettingsItem("operator") { Advanced(open = anchor == "operator") { OperatorCard(here) } },
        )
        SettingsSection.NOTIFICATIONS -> listOf(
            SettingsItem("notifications") { if (desk) DeskNoticesCard(here) else NotificationsCard(here) },
            SettingsItem("chat-bridge") { ChatBridgeCard(here) },
        )
        SettingsSection.DEVICES -> here.phone.account.member?.let { member ->
            listOf(SettingsItem("account", OLD_DEVICE_CARDS) { AccountContent(here.phone.account, here.phone.platform, member) })
        } ?: if (localSignIn != null) listOf(
            SettingsItem("account", OLD_DEVICE_CARDS) {
                SettingsCard(USE_ELSEWHERE, Lucide.Laptop) {
                    Note("A free account lets you open zerohead from your phone or another computer. Your agents and their work stay on this computer.")
                    PlainButton("Sign in or create an account", onClick = localSignIn)
                }
            },
            SettingsItem("connection") { ConnectionCard(here) },
            SettingsItem("remote-access") { RemoteAccessCard(here, linkedOnly = true) },
        ) else listOfNotNull(
            SettingsItem("account") { JoinCard(here) }.takeIf { !desk },
            SettingsItem("connection") { ConnectionCard(here) },
            SettingsItem("this-device") { ThisPhoneCard(here) }.takeIf { !desk },
            // The desktop app has no pairing codes, and its sidebar switches between computers.
            SettingsItem("pair-device") { PairDeviceCard() }.takeIf { !desk },
            SettingsItem("remote-access") { RemoteAccessCard(here) },
            SettingsItem("other-computers") { OtherComputersCard() }.takeIf { !desk },
            SettingsItem("paired-devices") { PairedDevicesCard(here) },
        )
    }
    val visible = SettingsSection.entries.filter { it != SettingsSection.COMPANY || here.company.id.isNotEmpty() }
    val found = if (search.isBlank()) null else findSettings(search, visible.associate { it.id to it.label }, buildSet {
        if (!here.levels.hasTelemetry) add("usage-statistics")
        if (!here.levels.hasTimeZone) add("time-zone")
        if (left.isEmpty()) add("subscriptions")
        if (here.phone.account.member != null || localSignIn != null) addAll(OLD_DEVICE_CARDS)
        if (desk) {
            addAll(listOf("this-device", "pair-device", "other-computers"))
            if (here.phone.account.member == null && localSignIn == null) add("account")
        }
    }, if (yourData) settingsIndex + yourDataIndex else settingsIndex)
    val anchoredIndex = if (found != null) -1 else cards.indexOfFirst { it.id == anchor || anchor in it.also }
    var cardHeight by remember(anchor) { mutableIntStateOf(0) }
    // Without a company there is no bar at the bottom to leave by.
    val back = here.onBack ?: if (here.company.id.isEmpty()) ({ here.sections.open(Section.TODAY) }) else null
    val backRow = if (back == null) 0 else 1
    LaunchedEffect(section, anchor, anchoredIndex, backRow) {
        if (anchoredIndex >= 0) {
            snapshotFlow { state.layoutInfo.viewportSize.height }.first { it > 0 }
            state.scrollToItem(anchoredIndex + if (rail) 1 else 2 + backRow)
        } else state.scrollToItem(0)
    }
    val label: (String, String) -> String = { card, name -> if (desk && card == "notifications") "Notifications on this computer" else name }
    val choose: (SettingsSection) -> Unit = { next -> open = next.id; anchor = null; search = "" }
    val draw: @Composable () -> Unit = { Screen(if (rail) null else back, state = state) {
        if (!rail) item("settings-title") {
            Say("Settings")
            Input(search, { search = it }, "Search settings", Modifier.padding(top = 12.dp), placeholder = "Search settings")
        }
        if (found != null) {
            item("settings-found") {
                Note(if (found.isEmpty()) "No setting matches “${search.trim()}”." else "${found.size} ${if (found.size == 1) "setting" else "settings"}", Modifier.padding(vertical = 14.dp))
                if (found.isNotEmpty()) ListCard {
                    found.forEachIndexed { at, entry ->
                        ListRow(label(entry.card, entry.label), SettingsSection.of(entry.section).label, {
                            open = entry.section
                            anchor = entry.card
                            search = ""
                        }, line = at < found.lastIndex)
                    }
                }
            }
            return@Screen
        }
        item("settings-tabs") {
            if (!rail) Tabs(visible.map { Option(it, it.label) to it.icon }, section, choose, Modifier.padding(top = 14.dp, bottom = 2.dp))
            SettingsLabel(section.label, Modifier.padding(top = if (rail) 0.dp else 14.dp))
            Note(if (desk) section.aboutHere else section.about, color = Zh.colors.textSecondary)
        }
        if (section == SettingsSection.COMPANY && cards.isEmpty()) {
            item {
                Note("Company policies apply once you create a company. Your install-wide tools, notifications and devices stay available here.")
                TextLink("Back to General") { open = "general"; anchor = null }
                TextLink("Create a company") { here.sections.open(Section.TODAY) }
            }
        }
        cards.forEach { cardItem ->
            item(cardItem.id) {
                key(here.company.id) {
                    val measure = if (cardItem.id == anchor || anchor in cardItem.also) Modifier.onSizeChanged { cardHeight = it.height } else Modifier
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
    } }
    if (!desk) draw()
    else BoxWithConstraints(Modifier.fillMaxSize()) {
        // Decided here and used above, so a resize draws it once more.
        val room = maxWidth >= 760.dp
        SideEffect { rail = room }
        if (!room) draw() else Row(Modifier.fillMaxSize()) {
            Rail(visible, section.takeIf { found == null }, search, { search = it }, back, choose)
            Box(Modifier.width(1.dp).fillMaxHeight().background(Zh.colors.line))
            Box(Modifier.weight(1f)) { draw() }
        }
    }
}

/** The parts of Settings beside what is in them. The search is over all of them. */
@Composable
private fun Rail(sections: List<SettingsSection>, now: SettingsSection?, search: String, onSearch: (String) -> Unit, back: (() -> Unit)?, open: (SettingsSection) -> Unit) = Column(
    Modifier.width(236.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 14.dp, top = 24.dp, bottom = 20.dp), Arrangement.spacedBy(4.dp),
) {
    if (back != null) BackLink(onBack = back)
    Text("Settings", Modifier.padding(start = 8.dp, bottom = 8.dp).semantics { heading() }, Zh.type.ticketTitle)
    Input(search, onSearch, "Search settings", Modifier.padding(bottom = 10.dp), placeholder = "Search settings")
    Column(Modifier.selectableGroup(), Arrangement.spacedBy(2.dp)) {
        for (section in sections) {
            val on = section == now
            val ink = if (on) Zh.colors.text else Zh.colors.textSecondary
            Row(
                Modifier.fillMaxWidth().clip(ControlShape).background(if (on) Zh.colors.current else androidx.compose.ui.graphics.Color.Transparent)
                    .pointerHoverIcon(PointerIcon.Hand).selectable(on, role = Role.Tab) { open(section) }.heightIn(min = 38.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                Icon(section.icon, size = 16.dp, color = if (on) ink else Zh.colors.textMuted)
                Text(section.label, Modifier.weight(1f), Zh.type.button.copy(fontWeight = FontWeight(if (on) 600 else 400)), ink)
            }
        }
    }
}

@Composable
private fun SettingsLabel(text: String, modifier: Modifier = Modifier) = Text(text, modifier.semantics { heading() }, Zh.type.slip)
