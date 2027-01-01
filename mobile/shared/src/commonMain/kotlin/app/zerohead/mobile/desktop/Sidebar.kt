package app.zerohead.mobile.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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
import app.zerohead.mobile.lib.BudgetLevel
import app.zerohead.mobile.lib.TeamSection
import app.zerohead.mobile.lib.agentsByTeam
import app.zerohead.mobile.lib.budgetStatus
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.teamPath
import app.zerohead.mobile.lib.windowsLeft
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.parts.BudgetBar
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.NeedsDisc
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.RoleTag
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.chats.ChatRoute
import app.zerohead.mobile.screens.chats.NewBotSheet
import app.zerohead.mobile.screens.home.SetupSheet
import app.zerohead.mobile.screens.search.CaptureRoute
import app.zerohead.mobile.screens.search.SearchRoute
import app.zerohead.mobile.screens.spending.UsageRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.screens.team.TeamRoute
import app.zerohead.mobile.shell.CompanyButton
import app.zerohead.mobile.shell.Here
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
internal fun Sidebar(here: Here) = Column(Modifier.fillMaxSize().padding(8.dp)) {
    val sections = here.sections
    val some = here.company.id.isNotEmpty()
    Row(Modifier.fillMaxWidth().padding(bottom = 3.dp), Arrangement.spacedBy(0.dp), Alignment.CenterVertically) {
        CompanyButton(here, Modifier.weight(1f))
        if (some) {
            val ink = Zh.colors.text
            IconButton(Lucide.Search, "Search workspace", Modifier.size(30.dp), color = ink, size = 18.dp, key = Shortcut.SEARCH) { here.go(SearchRoute) }
            IconButton(Lucide.NotebookPen, "Capture", Modifier.size(30.dp), color = ink, size = 18.dp, key = Shortcut.CAPTURE) { here.go(CaptureRoute) }
        }
    }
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

private val RowShape: Shape @Composable get() = corner(12.dp)

/**
 * A chat or an agent's page from the sidebar. From Today it opens beside the path, and from anywhere
 * else in Team, where it has all the room. Nothing that was open there is under it.
 */
internal fun Here.startBeside(route: Any) = sections.start(if (sections.now == Section.TODAY) Section.TODAY else Section.TEAM, route)

/** Pressing the section that is open goes back to its first screen. */
private fun go(here: Here, section: Section) {
    if (here.sections.now == section) here.nav.popBackStack(section.first, inclusive = false) else here.sections.open(section)
}

@Composable
private fun NavItem(icon: ImageVector, text: String, on: Boolean, needs: Int = 0, onClick: () -> Unit) {
    val colors = Zh.colors
    Row(
        Modifier.fillMaxWidth().clip(RowShape).background(if (on) colors.current else Color.Transparent)
            .pointerHoverIcon(PointerIcon.Hand).selectable(on, role = Role.Tab, onClick = onClick)
            .semantics(mergeDescendants = true) { if (needs > 0) contentDescription = "$text, ${needsWords(needs)}" }
            .heightIn(min = 32.dp).padding(horizontal = 10.dp),
        Arrangement.spacedBy(11.dp), Alignment.CenterVertically,
    ) {
        if (needs > 0) Box(Modifier.size(17.dp), Alignment.Center) { NeedsDisc(needs, Modifier.requiredHeight(22.dp).requiredWidthIn(min = 22.dp)) }
        else Icon(icon, size = 17.dp, color = colors.text)
        Text(text, Modifier.weight(1f), Zh.type.body.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight(if (on) 650 else 500)), colors.text, maxLines = 1)
    }
}

@Composable
private fun TeamList(here: Here, modifier: Modifier) = Column(modifier) {
    val all = here.all
    val teams = all.teams.value.orEmpty()
    val bots = all.bots.value?.bots.orEmpty().associateBy { it.agentId }
    val groups = agentsByTeam(all.agentList, teams)
    val inOrder = groups.flatMap { it.agents }
    val work = rememberWork()
    var adding by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 2.dp, top = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(
            "Team", Modifier.press(label = "Teams and settings") { here.sections.start(Section.TEAM, TeamRoute) }.semantics { heading() }.padding(vertical = 4.dp),
            Zh.type.cardTitle.copy(fontSize = 14.sp, lineHeight = 20.sp), Zh.colors.textSecondary,
        )
        IconButton(Lucide.Plus, "Add a teammate", Modifier.size(28.dp), size = 16.dp) { adding = true }
    }
    Trouble(work.error, Modifier.padding(horizontal = 8.dp))
    if (all.agentList.isEmpty()) Note(if (all.agents.settled) "Nobody here yet." else "Loading…", Modifier.padding(horizontal = 8.dp))
    val list = rememberLazyListState()
    val drag = rememberTeamDrag(here, groups, work)
    val mouse = remember { MutableInteractionSource() }
    val near by mouse.collectIsHoveredAsState()
    var inside by remember { mutableStateOf(false) }
    val asking = if (inOrder.size < MANY) emptyList() else inOrder.filter { (all.needsOf[it.id] ?: 0) > 0 }.map { it.id }
    val first = rememberFirst(here.company.id, asking, still = near || inside || drag?.moving != null)
    val shown = (listOf(TeamSection(null, inOrder.filter { it.id in first })) + groups.map { group -> TeamSection(group.team, group.agents.filter { it.id !in first }) }).filter { it.agents.isNotEmpty() }
    list.Stays(first, shown.flatMap { part -> listOfNotNull(part.heading(first)) + part.agents.map { it.id } })
    drag?.apart = first
    val keys = LocalDesk.current?.keys
    drag?.AtTheEnds(list)
    drag?.Question()
    Box(Modifier.weight(1f).clipToBounds().hoverable(mouse).onFocusChanged { inside = it.hasFocus }.takesTeammates(drag)) {
        LazyColumn(Modifier.fillMaxSize(), list) {
            for (group in shown) {
                group.heading(first)?.let { key ->
                    item(key) {
                        val team = group.team
                        val name = if (team != null) teamPath(team, teams) else if (key == NEED_YOU) "Need you" else "The others"
                        Text(
                            name, (team?.let { drag?.name(it) } ?: Modifier).padding(start = 8.dp, end = 8.dp, top = if (key == NEED_YOU) 2.dp else if (first.isEmpty()) 4.dp else 10.dp).semantics { heading() },
                            Zh.type.small.copy(fontSize = 11.5.sp, fontWeight = FontWeight(500)), Zh.colors.textMuted, maxLines = 1,
                        )
                    }
                }
                for (agent in group.agents) item(agent.id) {
                    val bot = bots[agent.id]
                    // The threads belong to it, so they are carried with it and a line to drop at stands under them.
                    Column(drag?.row(agent, keys) ?: Modifier) {
                        TeammateRow(agent, bot, all.lines[agent.id], all.needsOf[agent.id] ?: 0, here.showing(agent, bot)) {
                            if (!canChat(agent)) here.startBeside(AgentRoute(agent.id))
                            else work.run { here.startBeside(ChatRoute(bot?.taskId ?: here.api.chats.open(agent.id).taskId, agent.name)) }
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

/** From so many teammates on, not everybody is in view, and who needs the owner stands first. */
private const val MANY = 8
private const val NEED_YOU = "need-you"

/** What stands over a group. Without anybody [first] those in no team need no name, because they are the first ones. */
private fun TeamSection.heading(first: Set<String>): String? = when {
    team != null -> "team/${team.id}"
    first.isEmpty() -> null
    agents.all { it.id in first } -> NEED_YOU
    else -> "the-others"
}

/** Who stands first. While the owner points at the list or is in it with the keyboard ([still]), everybody stays where they are. */
@Composable
private fun rememberFirst(company: String, asking: List<String>, still: Boolean): Set<String> {
    val kept = remember(company) { mutableStateOf(asking.toSet()) }
    val next = asking.toSet()
    if (!still && kept.value != next) kept.value = next
    return kept.value
}

/**
 * When somebody goes to the top or comes back, the list stays where it is read: at its start, or at the
 * first row in sight that did not move. By itself it would go along with the one that did.
 */
@Composable
private fun LazyListState.Stays(first: Set<String>, keys: List<String>) {
    val before = remember { mutableStateOf(first) }
    if (before.value == first) return
    val moved = before.value - first + (first - before.value)
    before.value = first
    val (at, by) = Snapshot.withoutReadObservation {
        val row = layoutInfo.visibleItemsInfo.firstOrNull { it.key !in moved && it.key in keys }
        if (row == null || firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0) 0 to 0 else keys.indexOf(row.key) to -row.offset
    }
    SideEffect { requestScrollToItem(at, by) }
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
        // The line of a teammate at rest begins with the role already.
        agent.name, tag.takeIf { it.isNotEmpty() && line?.text?.startsWith("$it, ") != true }, line?.text, if (waits > 0) needsWords(waits) else if (new > 0) "$new new" else null,
    ).joinToString(", ")
    Row(
        modifier.fillMaxWidth().clip(RowShape).background(if (on) colors.current else Color.Transparent).pointerHoverIcon(PointerIcon.Hand)
            .selectable(on, role = Role.Tab, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = words }
            .heightIn(min = 34.dp).padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
        Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
    ) {
        AgentFace(agent.id, agent.name, ring = line?.ring, size = 25.dp)
        Column(Modifier.weight(1f)) {
            NameAndTag(agent.name, tag, lead = bot?.lead == true)
            // The task's title is cut to fit, never what the agent does beside it.
            if (line != null && line.more.isNotEmpty()) Row {
                Text(line.text.dropLast(line.more.length), Modifier.weight(1f, fill = false), rowNote(), colors.textSecondary, maxLines = 1)
                Text(line.more, style = rowNote(), color = colors.textSecondary, maxLines = 1)
            } else Text(line?.short.orEmpty(), style = rowNote(), color = colors.textSecondary, maxLines = 1)
        }
        if (waits > 0) NeedsDisc(waits)
        else if (new > 0) Text("${if (new > 99) "99+" else "$new"} new", style = Zh.type.small.copy(fontWeight = FontWeight(650)), color = colors.textSecondary)
    }
}

@Composable
private fun rowNote() = Zh.type.small.copy(fontSize = 11.5.sp, lineHeight = 14.sp)

/** The role stands beside the name when all of it fits, and is left out otherwise. The lead's always shows. */
@Composable
private fun NameAndTag(name: String, tag: String, lead: Boolean) = Layout({
    Text(name, style = Zh.type.strong.copy(fontSize = 13.5.sp, lineHeight = 16.sp), maxLines = 1)
    if (tag.isNotEmpty()) RoleTag(tag, small = true)
}) { parts, constraints ->
    val gap = 6.dp.roundToPx()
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
        "$left setup ${if (left == 1) "step" else "steps"} left", Modifier.fillMaxWidth().press { setup = true }.padding(horizontal = 8.dp, vertical = 5.dp), Zh.type.small, Zh.colors.textSecondary,
    )
    if (setup) SetupSheet(here) { setup = false }
}

@Composable
private fun FootLine(label: String, value: String, percent: Int?, what: String, notes: String = "", onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().press(onClick = onClick).semantics(mergeDescendants = true) {}.heightIn(min = 26.dp).padding(horizontal = 8.dp, vertical = 4.dp), Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
) {
    app.zerohead.mobile.parts.Beside {
        Text(label, style = Zh.type.small.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Zh.colors.textSecondary)
        Text(value, style = Zh.type.small.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight(700)))
    }
    if (percent != null) BudgetBar(percent, what, height = 5.dp)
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
