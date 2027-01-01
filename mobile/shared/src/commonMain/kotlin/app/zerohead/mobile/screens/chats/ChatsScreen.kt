package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.CharacterLook
import app.zerohead.mobile.data.BotChatChanges
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.rememberLevels
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.agentsByTeam
import app.zerohead.mobile.lib.botLine
import app.zerohead.mobile.lib.botMood
import app.zerohead.mobile.lib.botSections
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.orderedBots
import app.zerohead.mobile.lib.orderedThreads
import app.zerohead.mobile.lib.shownState
import app.zerohead.mobile.lib.teamPath
import app.zerohead.mobile.lib.threadWord
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.model.BotSearchHit
import app.zerohead.mobile.model.BotThread
import app.zerohead.mobile.model.Team
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.NeedsDisc
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.colored
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.parts.rich
import app.zerohead.mobile.screens.home.largeLetters
import app.zerohead.mobile.screens.team.Arrange
import app.zerohead.mobile.screens.team.Knot
import app.zerohead.mobile.screens.team.TURN
import app.zerohead.mobile.screens.team.TeamRoute
import app.zerohead.mobile.screens.team.dotted
import app.zerohead.mobile.screens.team.rememberArrange
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.delay

/** The team as a tree of chats: who leads it at the top, and the others under it, each with its threads. */
@Composable
fun ChatsScreen(here: Here) = Column {
    val work = rememberWork()
    val now = here.all.now
    val teams = here.all.teams.value.orEmpty()
    var query by rememberSaveable(here.company.id) { mutableStateOf("") }
    var searching by rememberSaveable(here.company.id) { mutableStateOf(false) }
    var newBot by rememberSaveable(here.company.id) { mutableStateOf(false) }
    var name by rememberSaveable(here.company.id) { mutableStateOf("") }
    var what by rememberSaveable(here.company.id) { mutableStateOf("") }
    var expanded by rememberSaveable(here.company.id) { mutableStateOf("") }
    val wanted = query.trim()
    val hits = rememberLive(here.computer, here.key("chats-search/$wanted"), BotChatChanges::list, ask = wanted.isNotEmpty()) {
        delay(250)
        here.api.chats.search(wanted)
    }
    val more = rememberWork()
    var added by rememberSaveable(here.company.id, wanted) { mutableStateOf<String?>(null) }
    val arrange = rememberArrange(here)
    val ownOrder = rememberLevels(here.computer).hasAgentOrder
    var tail by remember(here.company.id, wanted) { mutableStateOf(emptyList<BotSearchHit>()) }
    fun open(bot: BotRow) = work.run {
        here.go(ChatRoute(bot.taskId ?: here.api.chats.open(bot.agentId).taskId, bot.name))
    }
    if (searching) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
        Input(query, { query = it }, "Search the team and messages", Modifier.weight(1f).focusRequester(focus), placeholder = "Search the team and messages")
        IconButton(Lucide.X, "Close the search") {
            query = ""
            searching = false
        }
    }
    Screen(top = 4.dp) {
        if (!searching) item("title") { Title(here, arrange, { searching = true }, { newBot = true }) }
        if (work.error != null) item { Trouble(work.error) }
        live(here.all.bots, "Loading your team…") { list ->
            if (!list.ready) item { Note("Chats are not ready on the computer. Restart zerohead there.") }
            else if (wanted.isNotEmpty()) {
                for (bot in orderedBots(list.bots)) {
                    if (bot.name.contains(wanted, ignoreCase = true)) item("bot/${bot.agentId}") { Member(here, bot, now, line = false) { open(bot) } }
                    for (thread in orderedThreads(bot.threads).filter { it.title.contains(wanted, ignoreCase = true) }) {
                        item("thread/${thread.taskId}") { ListRow(thread.title, "${bot.name} · ${threadWord(thread)}", { here.go(ChatRoute(thread.taskId, bot.name)) }, line = false) }
                    }
                }
                live(hits, "Searching messages…") { page ->
                    val found = (page.hits + tail).distinctBy { it.taskId to it.seq }
                    if (found.isEmpty()) item { Note("No messages found.") }
                    items(found, { "hit/${it.taskId}/${it.seq}" }) { hit ->
                        ListRow(hit.text, listOfNotNull(hit.bot, hit.thread).joinToString(" · "),
                            { here.go(ChatRoute(hit.taskId, hit.bot, hit.seq)) }, noteLines = 3, line = false)
                    }
                    val next = if (tail.isEmpty()) page.next else added
                    if (next != null) item {
                        PlainButton("Show more", enabled = !more.busy) {
                            more.run {
                                val result = here.api.chats.search(wanted, cursor = next)
                                added = result.next
                                tail = tail + result.hits
                            }
                        }
                        Trouble(more.error)
                    }
                }
            } else if (list.bots.isEmpty()) item {
                Note("Nobody here yet. Everybody has a chat, files and a memory of their own.")
                NewTeammate(alone = true) { newBot = true }
            } else {
                if (arrange.error != null) item("trouble") { Trouble(arrange.error) }
                if (arrange.on) arranging(here, arrange, list.bots, teams)
                else {
                    val sections = botSections(list.bots, here.all.agentList, teams, ownOrder)
                    sections.forEachIndexed { part, section ->
                        section.title?.let { title -> item("part/${section.id}") { TeamName(title, first = part == 0) } }
                        section.bots.forEachIndexed { at, bot ->
                            val first = part == 0 && at == 0 && section.title == null
                            val threads = orderedThreads(bot.threads.filter { it.state != "not_sent" || it.titleSource == "owner" })
                            item("bot/${bot.agentId}") {
                                if (first && bot.lead) Lead(here, bot, now) { open(bot) }
                                else Member(here, bot, now, first = first) { open(bot) }
                            }
                            val all = expanded.split(',').contains(bot.agentId)
                            val shown = if (all) threads else threads.take(3)
                            shown.forEachIndexed { index, thread ->
                                item("thread/${thread.taskId}") {
                                    ThreadLine(thread, index == shown.lastIndex, threads.any { it.state == "working" }) {
                                        here.go(ChatRoute(thread.taskId, bot.name))
                                    }
                                }
                            }
                            if (threads.size > 3) item("more/${bot.agentId}") {
                                Box(Modifier.fillMaxWidth().dotted(Zh.colors.fieldLine, trunk).padding(start = words - 9.dp)) {
                                    PlainButton(if (all) "Show less" else "${threads.size - 3} more", icon = if (all) Lucide.ChevronUp else Lucide.ChevronDown) {
                                        expanded = (expanded.split(',').filter { it.isNotEmpty() && it != bot.agentId } +
                                            if (all) emptyList() else listOf(bot.agentId)).joinToString(",")
                                    }
                                }
                            }
                        }
                    }
                    item("new") { NewTeammate { newBot = true } }
                }
            }
        }
    }
    if (newBot) NewBotSheet(here, name, { name = it }, what, { what = it }) { newBot = false }
}

/* The dotted line comes down under the face of the lead, and everybody else hangs on it. */
private val trunk: Dp @Composable get() = if (largeLetters) 24.dp else 34.dp
private val face: Dp @Composable get() = if (largeLetters) 36.dp else 58.dp
private val faceRoom: Dp @Composable get() = if (largeLetters) 38.dp else 50.dp
private val words: Dp @Composable get() = if (largeLetters) 82.dp else 116.dp

/** The name of the page, and behind one button what is not needed every day. */
@Composable
private fun Title(here: Here, arrange: Arrange, search: () -> Unit, newBot: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Team", Modifier.padding(start = 4.dp).weight(1f).semantics { heading() }, Zh.type.say.copy(fontSize = 32.sp))
        if (arrange.on) OutlineButton("Done", onClick = arrange::turn)
        else Box {
            IconButton(Lucide.Ellipsis, "More about the team", color = Zh.colors.textSecondary, size = 20.dp) { open = true }
            if (open) Menu("Team", { open = false }) {
                MenuItem("Search the team and messages", { open = false; search() }, Lucide.Search)
                MenuItem("Add a teammate", { open = false; newBot() }, Lucide.Plus)
                if (arrange.can) MenuItem("Rearrange", { open = false; arrange.turn() }, Lucide.ArrowUp)
                MenuItem("Teams and settings", { open = false; here.go(TeamRoute) }, Lucide.Users)
                MenuItem("Old chats", { open = false; here.go(OldChatsRoute) }, Lucide.History)
            }
        }
    }
}

/** A team's name over the ones in it, where it begins on the line. */
@Composable
private fun TeamName(name: String, first: Boolean = false) = Box(Modifier.fillMaxWidth().dotted(Zh.colors.fieldLine, trunk, from = if (first) 27.dp else 0.dp)) {
    Knot(Modifier.padding(start = trunk - 6.5.dp, top = 20.5.dp))
    Text(name, Modifier.padding(start = face, top = 15.dp, bottom = 4.dp).semantics { heading() }, Zh.type.label.copy(fontSize = 17.sp))
}

private fun roleOf(here: Here, agent: String): String? = here.all.agentList.firstOrNull { it.id == agent }?.title?.trim()?.ifEmpty { null }

/** Who leads the team, large, with what it does now. The line begins under it. */
@Composable
private fun Lead(here: Here, bot: BotRow, now: Long, open: () -> Unit) {
    val size = if (largeLetters) 44.dp else 64.dp
    val bottom = if (largeLetters) 76.dp else 98.dp
    Row(Modifier.fillMaxWidth().dotted(Zh.colors.fieldLine, trunk, from = bottom).press(shape = CardShape, onClick = open).heightIn(min = bottom + 14.dp)) {
        Box(Modifier.width(if (largeLetters) words else 106.dp)) {
            AgentFace(bot.agentId, bot.name, Modifier.padding(start = trunk - size / 2, top = bottom - size - 14.dp), look = CharacterLook.of(bot.look, bot.agentId), mood = botMood(bot), size = size)
        }
        Column(Modifier.weight(1f).padding(top = 8.dp, bottom = 12.dp)) {
            Text(bot.name, style = Zh.type.say.copy(fontSize = 25.sp))
            Text("Leads the team", style = Zh.type.strong)
            roleOf(here, bot.agentId)?.let { Text(it, style = Zh.type.small, color = Zh.colors.textMuted) }
            Doing(here, bot, now, Modifier.padding(top = 2.dp))
        }
        Beside(here, bot, now)
    }
}

/** One of the others: the name with its role, and one line on what it does or what was said last. */
@Composable
private fun Member(here: Here, bot: BotRow, now: Long, first: Boolean = false, line: Boolean = true, open: () -> Unit) =
    Branch({ AgentFace(bot.agentId, bot.name, look = CharacterLook.of(bot.look, bot.agentId), mood = botMood(bot), size = if (largeLetters) 30.dp else 40.dp) }, first, line, onClick = open, trailing = { Beside(here, bot, now) }) {
        Named(bot.name, if (bot.lead) "Leads the team" else roleOf(here, bot.agentId))
        Doing(here, bot, now)
    }

/** What hangs on the line: who it is, words beside it, and what is at the end. */
@Composable
private fun Branch(
    who: @Composable () -> Unit, first: Boolean = false, line: Boolean = true, last: Boolean = false, top: Dp = 12.dp, onClick: (() -> Unit)?,
    trailing: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) = Box(
    Modifier.fillMaxWidth().then(
        if (line) Modifier.dotted(Zh.colors.fieldLine, trunk, from = if (first) TURN else 0.dp, to = if (last) TURN else null, until = face - 4.dp) else Modifier,
    ).padding(start = if (line) face else 0.dp),
) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.press(shape = CardShape, onClick = onClick) else Modifier).heightIn(min = TURN * 2)) {
        Box(Modifier.width(faceRoom).height(TURN * 2), Alignment.Center) { who() }
        Column(Modifier.weight(1f).padding(start = words - face - faceRoom, top = top, bottom = 10.dp), content = content)
        trailing()
    }
}

@Composable
private fun Named(name: String, role: String?) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
    Text(name, style = Zh.type.body.copy(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight(650)))
    if (role != null) Text(role, style = Zh.type.small.copy(lineHeight = 21.sp), color = Zh.colors.textMuted, maxLines = 1)
}

/** What it does at this moment, or what was said last. Only what waits for the owner has the light. */
@Composable
private fun Doing(here: Here, bot: BotRow, now: Long, modifier: Modifier = Modifier) {
    val state = shownState(bot)
    val said = botLine(bot, now)
    val light = Zh.colors.light
    val waits = state == "needs" || state == "held"
    val mark = if (!waits) "" else if (said.startsWith(WAITING)) WAITING else said
    val style = Zh.type.body.copy(fontSize = 14.sp, lineHeight = 19.sp)
    Row(modifier, Arrangement.spacedBy(7.dp)) {
        if (state == "working") Box(Modifier.height(with(LocalDensity.current) { 19.sp.toDp() }), Alignment.Center) { Dot(Tone.ALIVE) }
        Text(rich { colored(mark, light); append(said.removePrefix(mark)) }, style = style, color = Zh.colors.textSecondary, maxLines = if (waits || largeLetters) 2 else 1)
    }
    // It can work and have asked something too.
    val asked = here.all.needsOf[bot.agentId] ?: 0
    if (!waits && asked > 0) Text(needWords(asked), style = style, color = light)
}

private fun needWords(count: Int) = "$count ${if (count == 1) "thing needs" else "things need"} you"

private const val WAITING = "Waiting on you"

/** How much needs the owner, or how much is new, and when something was said last. */
@Composable
private fun Beside(here: Here, bot: BotRow, now: Long) = Column(Modifier.padding(start = 8.dp, top = 13.dp, end = 2.dp), Arrangement.spacedBy(3.dp), Alignment.End) {
    val waits = here.all.needsOf[bot.agentId] ?: 0
    if (waits > 0) NeedsDisc(waits, Modifier.semantics { contentDescription = needWords(waits) })
    else if (bot.unread > 0) Text("${if (bot.unread > 99) "99+" else bot.unread.toString()} new", style = Zh.type.small.copy(lineHeight = 21.sp, fontWeight = Zh.type.strong.fontWeight))
    // What it does now has no time. What was said has.
    if (shownState(bot) !in listOf("working", "needs", "held", "waiting")) bot.lastAt?.takeIf { it > 0 }?.let { Note(clockTime(it, now)) }
}

@Composable
private fun NewTeammate(alone: Boolean = false, open: () -> Unit) {
    val color = Zh.colors.fieldLine
    Branch(
        {
            Box(
                Modifier.size(if (largeLetters) 34.dp else 42.dp).drawBehind {
                    drawCircle(color, size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.1f, 5.dp.toPx()))))
                },
                Alignment.Center,
            ) { Icon(Lucide.Plus, size = 18.dp, color = Zh.colors.textSecondary) }
        },
        line = !alone, last = true, onClick = open,
    ) {
        Named("New teammate", null)
        Text("Give it a name and a job", style = Zh.type.body.copy(fontSize = 14.sp, lineHeight = 19.sp), color = Zh.colors.textSecondary)
    }
}

/**
 * Everybody in the order that counts on every device, the lead and the pinned ones in their places too,
 * so that every press moves something. A row has the arrows and opens nothing.
 */
private fun LazyListScope.arranging(here: Here, arrange: Arrange, bots: List<BotRow>, teams: List<Team>) {
    if (bots.any { it.lead || it.pinned }) item("first") { Note("The lead and those you pinned always come first here.", Modifier.padding(horizontal = 4.dp).padding(bottom = 8.dp)) }
    val parts = agentsByTeam(here.all.agentList, teams)
    val named = parts.count { it.team != null } > 1
    parts.forEachIndexed { part, section ->
        val title = section.team?.takeIf { named }?.let { teamPath(it, teams) }
        if (title != null) item("part/${section.team.id}") { TeamName(title, first = part == 0) }
        section.agents.forEachIndexed { at, agent ->
            item("bot/${agent.id}") {
                Branch(
                    { AgentFace(agent.id, agent.name, size = if (largeLetters) 30.dp else 40.dp) }, first = part == 0 && at == 0 && title == null,
                    last = part == parts.lastIndex && at == section.agents.lastIndex, top = 23.dp, onClick = null, trailing = { Row(Modifier.padding(top = 12.dp)) { arrange.Arrows(agent) } },
                ) { Named(agent.name, if (bots.any { it.agentId == agent.id && it.lead }) "Leads the team" else agent.title.trim().ifEmpty { null }) }
            }
        }
    }
}

/** A thread hangs under the face of its bot, on a smaller line of its own. */
@Composable
private fun ThreadLine(thread: BotThread, last: Boolean, hasRunning: Boolean, open: () -> Unit) {
    val color = when (thread.state) {
        "needs", "failed" -> Zh.colors.light
        "working" -> Zh.colors.water
        "done" -> Zh.colors.done
        else -> Zh.colors.textMuted
    }
    val stem = if (hasRunning) Zh.colors.water else Zh.colors.textMuted
    val middle = faceRoom / 2
    Box(Modifier.fillMaxWidth().dotted(Zh.colors.fieldLine, trunk)) {
        Row(
            Modifier.padding(start = face).fillMaxWidth().press(onClick = open).heightIn(min = 44.dp).drawBehind {
                val from = middle.toPx()
                val end = if (last) center.y else size.height
                val step = 5.dp.toPx()
                val radius = 1.dp.toPx()
                var y = 0f
                while (y <= end) { drawCircle(stem, radius, Offset(from, y)); y += step }
                for (i in 1..4) drawCircle(color, radius, Offset(from + step * i, center.y))
            }.padding(start = words - face, end = 2.dp),
            Arrangement.spacedBy(8.dp),
            Alignment.CenterVertically,
        ) {
            Text(thread.title, Modifier.weight(1f), Zh.type.body.copy(fontSize = 14.sp, lineHeight = 19.sp), Zh.colors.textSecondary)
            Text(threadWord(thread), style = Zh.type.small, color = if (thread.state == "working") Zh.colors.textSecondary else color)
        }
    }
}
