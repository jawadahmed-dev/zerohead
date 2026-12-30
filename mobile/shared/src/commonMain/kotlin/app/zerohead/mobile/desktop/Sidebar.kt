package app.zerohead.mobile.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.data.SpendingChanges
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.usage
import app.zerohead.mobile.data.words
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.AgentLine
import app.zerohead.mobile.lib.agentsByTeam
import app.zerohead.mobile.lib.budgetStatus
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.teamPath
import app.zerohead.mobile.lib.windowsLeft
import app.zerohead.mobile.lib.BudgetLevel
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.parts.BudgetBar
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.InputShape
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.MenuLine
import app.zerohead.mobile.parts.NeedsDisc
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.RoleTag
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.chats.ChatRoute
import app.zerohead.mobile.screens.chats.NewBotSheet
import app.zerohead.mobile.screens.home.SetupSheet
import app.zerohead.mobile.screens.search.CaptureRoute
import app.zerohead.mobile.screens.search.SearchRoute
import app.zerohead.mobile.screens.spending.UsageRoute
import app.zerohead.mobile.screens.tasks.NewTaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.screens.team.TeamRoute
import app.zerohead.mobile.shell.CompanyItems
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.RenameCompany
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh

/** The computers this app can show, for the switcher. */
internal val LocalPlaces = compositionLocalOf<Places?> { null }

/** Tools an agent answers with in a chat. The other two only run (`canChat`). */
private fun canChat(agent: Agent) = agent.adapter != "http" && agent.adapter != "process"

private fun needsWords(n: Int) = "$n ${if (n == 1) "thing needs" else "things need"} you"

/**
 * The left of the window (`.side`): the company with search, a note and a new task, the places, the
 * team with what each does now, and at the foot what is left of the money, More and Settings.
 */
@Composable
internal fun Sidebar(here: Here) = Column(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 12.dp)) {
    val sections = here.sections
    val some = here.company.id.isNotEmpty()
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), Arrangement.spacedBy(1.dp), Alignment.CenterVertically) {
        CompanyName(here, Modifier.weight(1f))
        if (some) {
            val ink = Zh.colors.text
            IconButton(Lucide.Search, "Search workspace", color = ink, size = 18.dp, key = Shortcut.SEARCH) { here.go(SearchRoute) }
            IconButton(Lucide.NotebookPen, "Capture", color = ink, size = 18.dp, key = Shortcut.CAPTURE) { here.go(CaptureRoute) }
            IconButton(Lucide.Plus, "New task", color = ink, size = 18.dp, key = Shortcut.NEW_TASK) { here.go(NewTaskRoute()) }
        }
    }
    LocalPlaces.current?.let { ComputerRow(it) }
    if (some) {
        val needs = here.all.result?.needs?.size ?: 0
        for (section in listOf(Section.TODAY, Section.TASKS, Section.LIBRARY)) {
            NavItem(section.icon, section.label, sections.now == section, if (section == Section.TODAY) needs else 0) { go(here, section) }
        }
        TeamList(here, Modifier.weight(1f))
        Foot(here)
    } else Box(Modifier.weight(1f))
    More(here)
    NavItem(Lucide.Settings, "Settings", sections.now == Section.SETTINGS) { go(here, Section.SETTINGS) }
}

/** Pressing the section that is open goes back to its first screen. */
private fun go(here: Here, section: Section) {
    if (here.sections.now == section) here.nav.popBackStack(section.first, inclusive = false) else here.sections.open(section)
}

@Composable
private fun CompanyName(here: Here, modifier: Modifier) {
    var open by remember { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.press(enabled = here.companies.isNotEmpty()) { open = true }.semantics(mergeDescendants = true) { contentDescription = "Switch company, now ${here.company.name}" }
                .heightIn(min = 40.dp).padding(start = 10.dp, end = 4.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            // A long name has a second line, beside the buttons.
            Text(here.company.name, Modifier.weight(1f, fill = false), Zh.type.cardTitle.copy(fontSize = 18.sp, lineHeight = 20.sp), maxLines = 2)
            if (here.companies.isNotEmpty()) Icon(Lucide.ChevronsUpDown, size = 14.dp, color = Zh.colors.textMuted)
        }
        if (open) Menu("Companies", { open = false }, end = false, minWidth = 220.dp) { CompanyItems(here, { renaming = true }) { open = false } }
    }
    if (renaming) RenameCompany(here) { renaming = false }
}

/** Which computer this is. It is drawn only where there is another one to go to. */
@Composable
private fun ComputerRow(places: Places) {
    val now = places.now ?: return
    if (places.all.size < 2 && places.manage == null) return
    var open by remember { mutableStateOf(false) }
    val colors = Zh.colors
    Box(Modifier.padding(bottom = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().press { open = true }.semantics(mergeDescendants = true) { contentDescription = "Switch computer, now ${now.name}" }
                .heightIn(min = 28.dp).padding(horizontal = 10.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            Icon(Lucide.Monitor, size = 14.dp, color = colors.textMuted)
            Text(now.name, Modifier.weight(1f), Zh.type.small, colors.textSecondary, maxLines = 1)
            Icon(Lucide.ChevronsUpDown, size = 14.dp, color = colors.textMuted)
        }
        if (open) Menu("Computers", { open = false }, end = false, minWidth = 212.dp) {
            for (place in places.all) MenuItem(place.name, { open = false; places.show(place) }, current = place.id == now.id, check = true, note = place.note)
            places.manage?.let {
                MenuLine()
                MenuItem("Account and devices", { open = false; it() }, Lucide.Settings2)
            }
        }
    }
}

@Composable
private fun NavItem(icon: ImageVector, text: String, on: Boolean, needs: Int = 0, onClick: () -> Unit) {
    val colors = Zh.colors
    Row(
        Modifier.fillMaxWidth().padding(bottom = 1.dp).clip(ControlShape).background(if (on) colors.current else Color.Transparent)
            .pointerHoverIcon(PointerIcon.Hand).selectable(on, role = Role.Tab, onClick = onClick)
            .semantics(mergeDescendants = true) { if (needs > 0) contentDescription = "$text, ${needsWords(needs)}" }
            .heightIn(min = 40.dp).padding(horizontal = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Icon(icon, size = 19.dp, color = colors.text)
        Text(text, Modifier.weight(1f), Zh.type.body.copy(lineHeight = 19.sp, fontWeight = FontWeight(if (on) 650 else 500)), colors.text, maxLines = 1)
        if (needs > 0) NeedsDisc(needs)
    }
}

@Composable
private fun TeamList(here: Here, modifier: Modifier) = Column(modifier) {
    val all = here.all
    val teams = all.teams.value.orEmpty()
    val bots = all.bots.value?.bots.orEmpty().associateBy { it.agentId }
    val groups = agentsByTeam(all.agentList, teams)
    val work = rememberWork()
    var adding by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 14.dp, bottom = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(
            "Team", Modifier.press(label = "Teams and settings") { here.sections.start(Section.TEAM, TeamRoute) }.semantics { heading() }.padding(vertical = 5.dp),
            Zh.type.cardTitle.copy(fontSize = 15.sp), Zh.colors.textSecondary,
        )
        IconButton(Lucide.Plus, "Add a teammate", size = 18.dp) { adding = true }
    }
    Trouble(work.error, Modifier.padding(horizontal = 12.dp))
    if (all.agentList.isEmpty()) Note(if (all.agents.settled) "Nobody here yet." else "Loading…", Modifier.padding(horizontal = 12.dp))
    val list = rememberLazyListState()
    val drag = rememberTeamDrag(here, groups, work)
    val keys = LocalDesk.current?.keys
    drag?.AtTheEnds(list)
    drag?.Question()
    Box(Modifier.weight(1f).clipToBounds().takesTeammates(drag)) {
        LazyColumn(Modifier.fillMaxSize(), list) {
            for (group in groups) {
                group.team?.let { team ->
                    item("team/${team.id}") {
                        Text(teamPath(team, teams), (drag?.name(team) ?: Modifier).padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 2.dp).semantics { heading() }, Zh.type.small.copy(fontSize = 11.5.sp, fontWeight = FontWeight(500)), Zh.colors.textMuted, maxLines = 1)
                    }
                }
                for (agent in group.agents) item(agent.id) {
                    val bot = bots[agent.id]
                    // The threads belong to it, so they are carried with it and a line to drop at stands under them.
                    Column(drag?.row(agent, keys) ?: Modifier) {
                        TeammateRow(agent, bot, all.lines[agent.id], all.needsOf[agent.id] ?: 0, here.showing(agent, bot)) {
                            if (!canChat(agent)) here.sections.start(Section.TEAM, AgentRoute(agent.id))
                            else work.run { here.sections.start(Section.TEAM, ChatRoute(bot?.taskId ?: here.api.chats.open(agent.id).taskId, agent.name)) }
                        }
                        if (bot != null) SideThreads(here, bot)
                    }
                }
            }
        }
        Bar(list)
        drag?.InHand(this) { TeammateRow(it, bots[it.id], all.lines[it.id], all.needsOf[it.id] ?: 0, false) {} }
    }
    if (adding) NewTeammate(here) { adding = false }
}

/** Its own page or one of its chats is open. */
@Composable
private fun Here.showing(agent: Agent, bot: BotRow?): Boolean {
    val at = nowShowing() ?: return false
    // A thread that is open has a row of its own.
    return at == agent.id || at == bot?.taskId
}

@Composable
private fun NewTeammate(here: Here, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var what by rememberSaveable { mutableStateOf("") }
    NewBotSheet(here, name, { name = it }, what, { what = it }, close)
}

@Composable
private fun TeammateRow(agent: Agent, bot: BotRow?, line: AgentLine?, waits: Int, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = Zh.colors
    val tag = if (bot?.lead == true) "Lead" else agent.title.trim()
    val new = bot?.unread ?: 0
    val words = listOfNotNull(
        agent.name, tag.ifEmpty { null }, line?.text, if (waits > 0) needsWords(waits) else if (new > 0) "$new new" else null,
    ).joinToString(", ")
    Row(
        modifier.fillMaxWidth().clip(InputShape).background(if (on) colors.current else Color.Transparent).pointerHoverIcon(PointerIcon.Hand)
            .selectable(on, role = Role.Tab, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = words }
            .heightIn(min = 54.dp).padding(start = 10.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        AgentFace(agent.id, agent.name, ring = line?.ring, size = 38.dp)
        Column(Modifier.weight(1f)) {
            NameAndTag(agent.name, tag, lead = bot?.lead == true)
            // The task's title is cut to fit, never what the agent does beside it.
            if (line != null && line.more.isNotEmpty()) Row {
                Text(line.text.dropLast(line.more.length), Modifier.weight(1f, fill = false), Zh.type.small, colors.textSecondary, maxLines = 1)
                Text(line.more, style = Zh.type.small, color = colors.textSecondary, maxLines = 1)
            } else Text(line?.short.orEmpty(), style = Zh.type.small, color = colors.textSecondary, maxLines = 1)
        }
        if (waits > 0) NeedsDisc(waits)
        else if (new > 0) Text("${if (new > 99) "99+" else "$new"} new", style = Zh.type.small.copy(fontWeight = FontWeight(650)), color = colors.textSecondary)
    }
}

/** The role stands beside the name when all of it fits, and is left out otherwise. The lead's always shows. */
@Composable
private fun NameAndTag(name: String, tag: String, lead: Boolean) = Layout({
    Text(name, style = Zh.type.strong.copy(lineHeight = 20.sp), maxLines = 1)
    if (tag.isNotEmpty()) RoleTag(tag)
}) { parts, constraints ->
    val gap = 8.dp.roundToPx()
    val most = constraints.maxWidth
    val role = parts.getOrNull(1)
    val wanted = role?.maxIntrinsicWidth(Constraints.Infinity) ?: 0
    val whole = parts[0].maxIntrinsicWidth(Constraints.Infinity)
    val fits = role != null && (lead || whole + gap + wanted <= most)
    val one = parts[0].measure(Constraints(maxWidth = if (fits) (most - gap - wanted).coerceAtLeast(0) else most))
    val two = if (fits) role.measure(Constraints(maxWidth = wanted)) else null
    val height = maxOf(one.height, two?.height ?: 0)
    layout(most, height) {
        one.placeRelative(0, (height - one.height) / 2)
        two?.placeRelative(one.width + gap, (height - two.height) / 2)
    }
}

/** What is left of each subscription, what this month cost, and the first steps while some are left. */
@Composable
private fun ColumnScope.Foot(here: Here) {
    val all = here.all
    val usage = rememberLive(here.computer, "usage/windows", SpendingChanges::windows) { here.computer.usage.windows() }
    val used = all.agentList.map { it.adapter }.toSet()
    for (tool in windowsLeft(usage.value.orEmpty().filter { it.adapter in used }, all.now)) {
        // The one that ends first is the one that matters now.
        val part = tool.windows.first()
        FootLine("${tool.name}, until ${part.until}", if (part.left > 0) "${part.left}% left" else "Used up", part.left, "${tool.name} left") { here.sections.open(Section.SPENDING, UsageRoute) }
    }
    all.month?.let { month ->
        val budget = all.budgets.value?.budgets?.firstOrNull { it.scope == "company" }
        val status = budget?.let { budgetStatus(it, month.countedE7) }
        val sum = if (month.hasUnpriced && month.countedE7 == 0L) "Unpriced" else money(month.countedE7)
        val notes = listOfNotNull(
            if (status?.blocksNewRuns == true) "Nothing new starts" else if (status?.level == BudgetLevel.OVER) "Limit reached" else null,
            "Includes estimates".takeIf { month.hasEstimated }, "Some usage has no price".takeIf { month.hasUnpriced && month.countedE7 > 0 },
        ).joinToString(". ")
        FootLine("Spent this month", sum + budget?.let { " of ${money(it.limitE7)}" }.orEmpty(), status?.percent, "Company budget used", notes) { here.sections.open(Section.SPENDING) }
    }
    var setup by rememberSaveable { mutableStateOf(false) }
    val left = all.setup?.count { !it.second } ?: 0
    if (left > 0) Text(
        "$left setup ${if (left == 1) "step" else "steps"} left", Modifier.fillMaxWidth().press { setup = true }.padding(horizontal = 12.dp, vertical = 7.dp), Zh.type.small, Zh.colors.textSecondary,
    )
    if (setup) SetupSheet(here) { setup = false }
}

@Composable
private fun FootLine(label: String, value: String, percent: Int?, what: String, notes: String = "", onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().press(onClick = onClick).semantics(mergeDescendants = true) {}.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(6.dp),
) {
    app.zerohead.mobile.parts.Beside {
        Text(label, style = Zh.type.small, color = Zh.colors.textSecondary)
        Text(value, style = Zh.type.small.copy(fontWeight = FontWeight(700)))
    }
    if (percent != null) BudgetBar(percent, what)
    if (notes.isNotEmpty()) Note(notes)
}

@Composable
private fun More(here: Here) {
    var open by remember { mutableStateOf(false) }
    val now = here.sections.now
    val inMore = !now.inBar && now != Section.SETTINGS
    Box {
        NavItem(Lucide.Ellipsis, if (inMore) now.label else "More", inMore) { open = true }
        if (open) Menu("More", { open = false }, end = false, minWidth = 220.dp) {
            for (section in Section.entries.filter { !it.inBar && it != Section.SETTINGS }) {
                MenuItem(section.label, { open = false; go(here, section) }, section.icon, current = now == section, enabled = here.company.id.isNotEmpty())
            }
        }
    }
}
