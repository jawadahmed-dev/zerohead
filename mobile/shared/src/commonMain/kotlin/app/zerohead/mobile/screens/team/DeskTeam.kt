package app.zerohead.mobile.screens.team

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.agents
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.rememberLevels
import app.zerohead.mobile.desktop.Act
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.Room
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.desktop.RowActs
import app.zerohead.mobile.desktop.throughRows
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.MOVE_BOT
import app.zerohead.mobile.lib.OutlineBox
import app.zerohead.mobile.lib.OutlineRow
import app.zerohead.mobile.lib.adapterLabel
import app.zerohead.mobile.lib.asSentence
import app.zerohead.mobile.lib.canJoin
import app.zerohead.mobile.lib.handoffs
import app.zerohead.mobile.lib.matesOf
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.moveWords
import app.zerohead.mobile.lib.nameList
import app.zerohead.mobile.lib.placedBeside
import app.zerohead.mobile.lib.stepped
import app.zerohead.mobile.lib.teamBoxes
import app.zerohead.mobile.lib.teamHeading
import app.zerohead.mobile.lib.teamOutline
import app.zerohead.mobile.lib.teamPath
import app.zerohead.mobile.lib.teamRowWords
import app.zerohead.mobile.lib.teamTasksWaiting
import app.zerohead.mobile.lib.totalCosts
import app.zerohead.mobile.lib.utcDay
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Team
import app.zerohead.mobile.parts.Badge
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Failed
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.Inset
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Top
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.Wide
import app.zerohead.mobile.parts.Work
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.parts.underlined
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** Where a dragged agent would land: before or after another one, or in a team. */
private sealed interface Landing {
    data class ByAgent(val agent: Agent, val after: Boolean) : Landing
    data class InTeam(val team: Team) : Landing
}

/** An agent in another place, and the order everybody has then. It is asked first, because it then reports to somebody else. */
private class Joining(val agent: Agent, val team: Team?, val order: List<String>)

/**
 * The owner puts the agents in another order: with the mouse, with Alt and an arrow key, or from a
 * row's menu. All places are in the window.
 */
@Stable
private class Moves(private val here: Here, private val work: Work) {
    var can = false
    var held by mutableStateOf<Agent?>(null)
    var mouse by mutableStateOf(Offset.Zero)
    var asking by mutableStateOf<Joining?>(null)

    /** What a screen reader is told after a move. */
    var said by mutableStateOf("")
    val rows = mutableStateMapOf<String, Rect>()
    val boxes = mutableStateMapOf<String, Rect>()

    private val agents get() = here.all.agentList
    private val teams get() = here.all.teams.value.orEmpty()

    val landing: Landing? get() {
        val agent = held ?: return null
        val row = rows.entries.firstOrNull { mouse in it.value }
        val on = row?.let { agents.firstOrNull { one -> one.id == it.key } }
        if (on != null) {
            val fits = on.id != agent.id && (matesOf(agents, teams, agent).any { it.id == on.id } || canJoin(agents, teams, agent, teams.firstOrNull { it.id == on.teamId }))
            return if (fits) Landing.ByAgent(on, mouse.y > row.value.center.y) else null
        }
        // The smallest one is the innermost.
        val box = boxes.entries.filter { mouse in it.value }.minByOrNull { it.value.height } ?: return null
        return teams.firstOrNull { it.id == box.key }?.takeIf { canJoin(agents, teams, agent, it) }?.let(Landing::InTeam)
    }

    fun drop() {
        val agent = held
        val to = landing
        held = null
        if (agent == null || to == null) return
        when (to) {
            is Landing.ByAgent -> {
                val order = placedBeside(agents, teams, agent.id, to.agent.id, to.after)
                val team = teams.firstOrNull { it.id == to.agent.teamId }
                if (canJoin(agents, teams, agent, team)) asking = Joining(agent, team, order)
                else if (order != here.all.inOrder.map { it.id }) save(agent, order)
            }
            is Landing.InTeam -> join(agent, to.team)
        }
    }

    /** [agent] goes to [team] as its last one, once the owner says so. */
    fun join(agent: Agent, team: Team?) {
        val last = agents.lastOrNull { it.teamId == team?.id && it.id != agent.id }
        asking = Joining(agent, team, if (last == null || team == null) emptyList() else placedBeside(agents, teams, agent.id, last.id, after = true))
    }

    fun next(agent: Agent, by: Int): List<String>? = if (!can || work.busy) null else stepped(agents, teams, agent, by)

    fun step(agent: Agent, by: Int) {
        next(agent, by)?.let { save(agent, it) }
    }

    fun save(agent: Agent, order: List<String>) = work.run {
        here.api.agents.arrange(order)
        here.all.arranged(order)
        val mates = matesOf(agents, teams, agent).map { it.id }.sortedBy(order::indexOf)
        said = "${agent.name} is now ${mates.indexOf(agent.id) + 1} of ${mates.size}."
    }

    /** Its place in the team is saved first, and then the order. */
    suspend fun joined(move: Joining) {
        here.api.agents.update(move.agent.id, agentPatch("team_id", move.team?.id?.let(::JsonPrimitive) ?: JsonNull))
        if (can && move.order.isNotEmpty()) {
            here.api.agents.arrange(move.order)
            here.all.arranged(move.order)
        } else here.all.agents.refresh()
        said = "${move.agent.name} is ${move.team?.let { "in ${it.name}" } ?: "in no team"} now."
    }

    /** The teams it could be moved to from its menu, and out of its own. */
    fun places(agent: Agent): List<Team?> = (teams + null).filter { canJoin(agents, teams, agent, it) }
}

/**
 * The page of the teams in a window: the tree with what everybody does, runs on and has spent in
 * columns. An agent is dragged by its row, and a team shows a line only while somebody is over it.
 */
@Composable
internal fun DeskTeam(here: Here) = Room { width ->
    val agents = here.all.agents
    val roster = agents.value.orEmpty()
    val teams = here.all.teams.value.orEmpty()
    val archived = here.all.archivedAgents
    var sheet by remember(here.company.id) { mutableStateOf<String?>(null) }
    var showingArchive by rememberSaveable(here.company.id) { mutableStateOf(false) }
    var view by rememberSaveable(here.company.id) { mutableStateOf("outline") }
    val flow = view == "flow"
    val outline = teamOutline(roster, teams)
    val own = roster.filter { it.independent }
    val given = remember(here.all.tasks.value, roster, teams) { handoffs(here.all.tasks.value.orEmpty(), roster, teams) }
    val running = here.all.runs.value.orEmpty().filter { it.status == "running" }.mapNotNull { it.taskId }.toSet()
    val waiting = (here.all.approvals.value.orEmpty().filter { it.status == "pending" }.mapNotNull { it.taskId } +
        teamTasksWaiting(here.all.tasks.value.orEmpty().filter { it.kind != "chat" }, roster, teams).map { it.task.id }).toSet()
    val work = rememberWork()
    val moves = remember(here.company.id) { Moves(here, work) }
    moves.can = rememberLevels(here.computer).hasAgentOrder && roster.size > 1
    val list = rememberLazyListState()
    var place by remember { mutableStateOf(Rect.Zero) }
    MoveOn(moves, list) { place }

    @Composable
    fun Person(agent: Agent, about: List<String>, inset: Dp) = AgentLine(here, agent, about, inset, width, moves, work, drags = !flow)

    @Composable
    fun Node(box: OutlineBox, shift: Int) {
        val inset = ((box.row.depth + shift).coerceAtMost(4) * 30).dp
        when (val row = box.row) {
            is OutlineRow.OfAgent -> {
                Person(row.agent, listOfNotNull(row.manager?.let { "Reports to ${it.name}." }, row.reports.takeIf { it.isNotEmpty() }?.let { "Leads ${nameList(it.map(Agent::name))}." }), inset)
                if (flow) Handoffs(here, given.filter { it.task.assigneeAgentId == row.agent.id }, running, waiting, inset.value.toInt() + 24)
            }
            is OutlineRow.OfTeam -> {
                val over = (moves.landing as? Landing.InTeam)?.team?.id == row.team.id
                DisposableEffect(row.team.id) { onDispose { moves.boxes -= row.team.id } }
                Column(
                    Modifier.padding(start = inset, top = 8.dp, bottom = 8.dp).fillMaxWidth().onGloballyPositioned { moves.boxes[row.team.id] = it.boundsInRoot() }
                        .border(1.5.dp, if (over) Zh.colors.text else Color.Transparent, CardShape).padding(horizontal = 8.dp),
                ) {
                    val words = teamRowWords(row.members.size, row.underAgent, row.insideTeam)
                    Row(
                        Modifier.fillMaxWidth().throughRows().press(label = "Change this team") { sheet = row.team.id }.semantics(mergeDescendants = true) { contentDescription = "Team ${row.team.name}: $words" }
                            .heightIn(min = 46.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                    ) {
                        AgentFace(null, row.team.name, size = 30.dp)
                        Column {
                            Text(row.team.name, style = Zh.type.strong)
                            Note(words)
                        }
                    }
                    Hairline()
                    if (flow) Handoffs(here, given.filter { it.task.assigneeTeamId == row.team.id }, running, waiting, 24)
                    box.inside.forEach { key(it.key) { Node(it, -row.depth - 1) } }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { place = it.boundsInRoot() }) {
        val heading = if (here.all.result != null) teamHeading(roster, here.all.lines) else null
        Screen(here.onBack, state = list, wide = Wide.LIST) {
            item {
                Top(
                    underlined(heading?.before ?: if (here.all.failed) "Team" else "One moment.", heading?.underlined.orEmpty(), heading?.after.orEmpty()),
                    heading?.sub ?: "Loading your team.",
                ) {
                    PlainButton("New team") { sheet = "" }
                    PlainButton(MOVE_BOT) { here.go(MoveBotRoute) }
                    MainButton("New agent") { here.go(NewAgentRoute) }
                }
            }
            if (here.all.failed && heading == null) item { Failed("Could not load your team.", onRetry = here.all::retry) }
            live(agents, "Loading your team.") {
                if (outline.isNotEmpty() || own.isNotEmpty()) item {
                    Row(Modifier.padding(top = 18.dp, bottom = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        Inset(listOf(Option("outline", "Outline"), Option("flow", "Delegation flow")), view, { view = it })
                        Note(
                            if (flow) flowWords(given.size, given.count { it.task.id in running }, given.count { it.task.id in waiting })
                            else if (moves.can) "Drag somebody to another place, or press Alt and an arrow key." else "",
                            Modifier.weight(1f),
                        )
                    }
                    if (moves.said.isNotEmpty()) Note(moves.said, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    Trouble(work.error)
                }
                if (outline.isNotEmpty()) {
                    item {
                        Hairline()
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Badge("You", strong = true)
                            Note("The owner. Approvals and budgets end with you.")
                        }
                        Hairline()
                    }
                    items(teamBoxes(outline), key = { it.key }) { Node(it, 1) }
                }
                if (own.isNotEmpty()) {
                    item { Label("On their own") }
                    items(own, key = { "own/${it.id}" }) { agent ->
                        Person(agent, listOf("Works for you, with its own memory."), 0.dp)
                        if (flow) Handoffs(here, given.filter { it.task.assigneeAgentId == agent.id }, running, waiting, 24)
                    }
                }
            }
            if (archived.isNotEmpty()) item {
                PlainButton("Archived (${archived.size})", Modifier.padding(top = 14.dp), icon = if (showingArchive) Lucide.ChevronDown else Lucide.ChevronRight) { showingArchive = !showingArchive }
            }
            if (showingArchive) items(archived, key = { "archived/${it.id}" }) { agent ->
                Row(
                    Modifier.fillMaxWidth().throughRows().press { here.go(AgentRoute(agent.id)) }.heightIn(min = 50.dp).padding(horizontal = 10.dp, vertical = 8.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    AgentFace(agent.id, agent.name, mood = Mood.SLEEP, size = 34.dp)
                    Column(Modifier.weight(1f)) {
                        Text(agent.name, style = Zh.type.strong)
                        if (agent.title.isNotBlank()) Note(asSentence(agent.title))
                    }
                    Note(agent.archivedAt?.let { "Deleted for good on ${utcDay(it + ARCHIVE_DAYS)}" }.orEmpty())
                    Text(adapterLabel(agent.adapter), Modifier.width(110.dp), Zh.type.small, Zh.colors.textMuted, TextAlign.End)
                }
                Hairline()
            }
        }
        moves.held?.let { agent ->
            val at = moves.mouse - place.topLeft
            Row(
                Modifier.offset { IntOffset(at.x.roundToInt() + 12, at.y.roundToInt() - 20) }.background(Zh.colors.raised, CardShape).border(1.dp, Zh.colors.text, CardShape)
                    .padding(horizontal = 12.dp, vertical = 6.dp).clearAndSetSemantics {},
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                AgentFace(agent.id, agent.name, size = 28.dp)
                Text(agent.name, style = Zh.type.strong)
            }
        }
    }
    sheet?.let { selected ->
        val team = teams.find { it.id == selected }
        if (selected.isEmpty() || team != null) TeamSheet(here, team, { sheet = null })
    }
    moves.asking?.let { move ->
        val (title, body) = moveWords(roster, teams, move.agent, move.team)
        ConfirmSheet(title, body, if (move.team == null) "Take out" else "Move", { moves.asking = null }) {
            moves.joined(move)
            moves.asking = null
        }
    }
}

private fun flowWords(given: Int, running: Int, waiting: Int): String =
    if (given == 0) "No active delegations right now. Reporting lines and teams are shown below."
    else listOfNotNull("$given active ${if (given == 1) "handoff" else "handoffs"}", "$running running".takeIf { running > 0 }, "$waiting needs you".takeIf { waiting > 0 }).joinToString(" · ")

@Composable
private fun AgentLine(here: Here, agent: Agent, about: List<String>, inset: Dp, width: Dp, moves: Moves, work: Work, drags: Boolean) {
    val keys = LocalDesk.current?.keys
    val line = here.all.lines[agent.id]
    val now by rememberUpdatedState(agent)
    var place by remember { mutableStateOf(Rect.Zero) }
    val landing = (moves.landing as? Landing.ByAgent)?.takeIf { it.agent.id == agent.id }
    val ink = Zh.colors.text
    val talks = agent.adapter !in listOf("http", "process")
    DisposableEffect(agent.id) { onDispose { moves.rows -= agent.id } }
    // It stays while the list moves on under the mouse, or the mouse would lose it.
    val container = LocalPinnableContainer.current
    if (moves.held?.id == agent.id) DisposableEffect(container) {
        val pin = container?.pin()
        onDispose { pin?.release() }
    }
    val acts = buildList {
        if (talks) add(Act("Talk to ${agent.name}", Lucide.MessagesSquare) {
            val chat = here.all.bots.value?.bots?.find { it.agentId == agent.id }?.taskId
            if (chat != null) here.openChat(chat, agent.name) else work.run { here.openChat(here.api.chats.open(agent.id).taskId, agent.name) }
        })
        add(Act(if (agent.status == "active") "Pause" else "Resume", if (agent.status == "active") Lucide.Moon else Lucide.Play, enabled = !work.busy) {
            work.run {
                here.api.agents.update(agent.id, agentPatch("status", if (agent.status == "active") "paused" else "active"))
                here.all.agents.refresh()
            }
        })
        for (by in listOf(-1, 1)) if (moves.next(agent, by) != null) add(Act(if (by < 0) "Move up" else "Move down", if (by < 0) Lucide.ArrowUp else Lucide.ArrowDown) { moves.step(agent, by) })
        val teams = here.all.teams.value.orEmpty()
        for (team in moves.places(agent)) add(Act(if (team == null) "Take out of the team" else "Move to ${teamPath(team, teams)}", if (team == null) Lucide.UserMinus else Lucide.Users) { moves.join(agent, team) })
    }
    RowActs(agent.name, acts) { more ->
        Column(
            Modifier.alpha(if (moves.held?.id == agent.id) 0.35f else 1f)
                .onGloballyPositioned {
                    place = it.boundsInRoot()
                    moves.rows[agent.id] = place
                }
                .drawWithContent {
                    drawContent()
                    if (landing != null) drawRect(ink, Offset(inset.toPx(), if (landing.after) size.height - 2.dp.toPx() else 0f), Size(size.width - inset.toPx(), 2.dp.toPx()))
                }
                .onPreviewKeyEvent {
                    when {
                        keys == null || !drags || !moves.can -> false
                        keys.pressed(Shortcut.MOVE_UP, it) -> true.also { moves.step(agent, -1) }
                        keys.pressed(Shortcut.MOVE_DOWN, it) -> true.also { moves.step(agent, 1) }
                        else -> false
                    }
                }
                .then(if (drags) Modifier.pointerInput(moves) {
                    detectDragGestures(
                        onDragStart = {
                            moves.mouse = place.topLeft + it
                            moves.held = now
                        },
                        onDragEnd = moves::drop, onDragCancel = { moves.held = null },
                    ) { change, _ ->
                        change.consume()
                        moves.mouse = place.topLeft + change.position
                    }
                } else Modifier),
        ) {
            Row(
                branch(inset.value.toInt()).fillMaxWidth().throughRows().press { here.go(AgentRoute(agent.id)) }.heightIn(min = 56.dp).padding(horizontal = 10.dp, vertical = 8.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                AgentFace(agent.id, agent.name, ring = line?.ring, size = 36.dp)
                val role = (listOfNotNull(agent.title.takeIf(String::isNotBlank)?.let(::asSentence)) + about).joinToString(" ")
                val beside = width >= 720.dp
                Column(if (beside) Modifier.weight(1.1f) else Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
                    Text(agent.name, style = Zh.type.strong)
                    if (role.isNotEmpty()) Note(role)
                    if (!beside) Doing(line)
                }
                if (beside) {
                    Box(Modifier.weight(1f)) { Doing(line) }
                    val spent = totalCosts(here.all.costs.value.orEmpty().filter { it.agentId == agent.id })
                    val budget = here.all.budgets.value?.budgets?.find { it.agentId == agent.id }
                    val money = if (spent.countedE7 == 0L && spent.hasUnpriced) "no price reported" else if (spent.countedE7 == 0L && budget == null) "" else money(spent.countedE7) + budget?.let { " of ${money(it.limitE7)}" }.orEmpty()
                    Text(listOf(adapterLabel(agent.adapter), money).filter(String::isNotEmpty).joinToString("\n"), Modifier.width(150.dp), Zh.type.small, Zh.colors.textMuted, TextAlign.End)
                }
                more()
            }
            Hairline()
        }
    }
}

@Composable
private fun Doing(line: app.zerohead.mobile.lib.AgentLine?) {
    if (line != null && line.short.isNotBlank()) Note(line.short, color = if (line.needsYou) Zh.colors.light else Zh.colors.textSecondary)
}

/** While somebody is held at the top or the bottom, the list goes on under it, and nothing is drawn again anywhere else. */
@Composable
private fun MoveOn(moves: Moves, list: LazyListState, place: () -> Rect) {
    val by by remember(moves) {
        derivedStateOf {
            when {
                moves.held == null -> 0f
                moves.mouse.y < place().top + 48 -> -9f
                moves.mouse.y > place().bottom - 48 -> 9f
                else -> 0f
            }
        }
    }
    if (by != 0f) LaunchedEffect(by) {
        do withFrameNanos {} while (list.scrollBy(by) != 0f)
    }
}
