package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.CharacterLook
import app.zerohead.mobile.data.BotChatChanges
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.rememberLevels
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.agentsByTeam
import app.zerohead.mobile.lib.botLine
import app.zerohead.mobile.lib.botMood
import app.zerohead.mobile.lib.botSections
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.orderedBots
import app.zerohead.mobile.lib.orderedThreads
import app.zerohead.mobile.lib.teamPath
import app.zerohead.mobile.lib.threadWord
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.model.BotThread
import app.zerohead.mobile.model.Team
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.NeedsDisc
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.RoleTag
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.team.Arrange
import app.zerohead.mobile.screens.team.TeamRoute
import app.zerohead.mobile.screens.team.rememberArrange
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.delay

/** The team as a list of chats, each with its threads. */
@Composable
fun ChatsScreen(here: Here) = Column {
    val work = rememberWork()
    val now = here.all.now
    val teams = here.all.teams.value.orEmpty()
    var query by rememberSaveable(here.company.id) { mutableStateOf("") }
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
    var tail by androidx.compose.runtime.remember(here.company.id, wanted) { mutableStateOf(emptyList<app.zerohead.mobile.model.BotSearchHit>()) }
    fun open(bot: BotRow) = work.run {
        here.go(ChatRoute(bot.taskId ?: here.api.chats.open(bot.agentId).taskId, bot.name))
    }
    TeamTop(here, query, { query = it }, { newBot = true })
    Screen(top = 0.dp) {
        if (work.error != null) item { Trouble(work.error) }
        live(here.all.bots, "Loading your team…") { list ->
            if (!list.ready) item { Note("Chats are not ready on the computer. Restart zerohead there.") }
            else if (wanted.isNotEmpty()) {
                for (bot in orderedBots(list.bots)) {
                    if (bot.name.contains(wanted, ignoreCase = true)) item("bot/${bot.agentId}") { BotLine(here, bot, now) { open(bot) } }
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
                PlainButton("Add a teammate") { newBot = true }
            } else {
                item("arrange") {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) { arrange.Toggle() }
                    Trouble(arrange.error)
                }
                if (arrange.on) arranging(here, arrange, list.bots, teams)
                else for (section in botSections(list.bots, here.all.agentList, teams, ownOrder)) {
                    section.title?.let { title -> item("part/${section.id}") { TeamName(title) } }
                    for (bot in section.bots) {
                        item("bot/${bot.agentId}") { BotLine(here, bot, now) { open(bot) } }
                        val threads = orderedThreads(bot.threads.filter { it.state != "not_sent" || it.titleSource == "owner" })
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
                            Box(Modifier.padding(start = 47.dp)) {
                                PlainButton(if (all) "Show less" else "${threads.size - 3} more", icon = Lucide.ChevronRight) {
                                    expanded = (expanded.split(',').filter { it.isNotEmpty() && it != bot.agentId } +
                                        if (all) emptyList() else listOf(bot.agentId)).joinToString(",")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (newBot) NewBotSheet(here, name, { name = it }, what, { what = it }) { newBot = false }
}

/** A team's name over the ones in it. Space and nothing else says where it begins. */
@Composable
private fun TeamName(name: String) = Text(
    name, Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 1.dp).semantics { heading() },
    Zh.type.small.copy(fontSize = 12.sp, fontWeight = FontWeight(500)), Zh.colors.textMuted,
)

private fun tagOf(here: Here, agent: String, bot: BotRow?): (@Composable () -> Unit)? =
    (if (bot?.lead == true) "Lead" else here.all.agentList.firstOrNull { it.id == agent }?.title?.trim()?.ifEmpty { null })?.let { tag -> { RoleTag(tag) } }

/**
 * Everybody in the order that counts on every device, the lead and the pinned ones in their places too,
 * so that every press moves something. A row has the arrows and opens nothing.
 */
private fun LazyListScope.arranging(here: Here, arrange: Arrange, bots: List<BotRow>, teams: List<Team>) {
    if (bots.any { it.lead || it.pinned }) item("first") { Note("The lead and those you pinned always come first here.", Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp)) }
    val parts = agentsByTeam(here.all.agentList, teams)
    val named = parts.count { it.team != null } > 1
    for (part in parts) {
        if (named) part.team?.let { team -> item("part/${team.id}") { TeamName(teamPath(team, teams)) } }
        items(part.agents, { "bot/${it.id}" }) { agent ->
            ListRow(
                agent.name, null, null, line = false, beside = tagOf(here, agent.id, bots.firstOrNull { it.agentId == agent.id }),
                leading = { AgentFace(agent.id, agent.name, size = 32.dp) }, close = true, trailing = { arrange.Arrows(agent) },
            )
        }
    }
}

@Composable
private fun BotLine(here: Here, bot: BotRow, now: Long, open: () -> Unit) {
    ListRow(
        bot.name,
        botLine(bot, now),
        open,
        line = false,
        noteColor = Zh.colors.textSecondary,
        beside = tagOf(here, bot.agentId, bot),
        leading = { AgentFace(bot.agentId, bot.name, look = CharacterLook.of(bot.look, bot.agentId), mood = botMood(bot), size = 32.dp) },
        close = true,
        trailing = {
            Column(horizontalAlignment = Alignment.End) {
                bot.lastAt?.takeIf { it > 0 }?.let { Note(clockTime(it, now)) }
                val waits = here.all.needsOf[bot.agentId] ?: 0
                if (waits > 0) NeedsDisc(waits, Modifier.semantics { contentDescription = "$waits ${if (waits == 1) "thing needs" else "things need"} you" })
                else if (bot.unread > 0) Text("${if (bot.unread > 99) "99+" else bot.unread.toString()} new", style = Zh.type.small.copy(fontWeight = Zh.type.strong.fontWeight))
            }
        },
    )
}

@Composable
private fun ThreadLine(thread: BotThread, last: Boolean, hasRunning: Boolean, open: () -> Unit) {
    val color = when (thread.state) {
        "needs", "failed" -> Zh.colors.light
        "working" -> Zh.colors.water
        "done" -> Zh.colors.done
        else -> Zh.colors.textMuted
    }
    val trunk = if (hasRunning) Zh.colors.water else Zh.colors.textMuted
    Row(
        Modifier.fillMaxWidth().press(onClick = open).heightIn(min = 44.dp).drawBehind {
            val x = 24.dp.toPx()
            val end = if (last) center.y else size.height
            val step = 5.dp.toPx()
            val radius = 1.dp.toPx()
            var y = 0f
            while (y <= end) { drawCircle(trunk, radius, Offset(x, y)); y += step }
            for (i in 1..4) drawCircle(color, radius, Offset(x + step * i, center.y))
        }.padding(start = 48.dp, end = 2.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
        Text(thread.title, Modifier.weight(1f))
        Text(threadWord(thread), style = Zh.type.small, color = if (thread.state == "working") Zh.colors.textSecondary else color)
    }
}

/** Search over everybody and what was said, a new teammate, and the way to who reports to whom. */
@Composable
private fun TeamTop(here: Here, query: String, onQuery: (String) -> Unit, newBot: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Input(query, onQuery, "Search the team and messages", Modifier.weight(1f), placeholder = "Search")
        if (query.isNotEmpty()) IconButton(Lucide.X, "Clear the search") { onQuery("") }
        IconButton(Lucide.Plus, "Add a teammate", onClick = newBot)
        Box {
            IconButton(Lucide.Ellipsis, "More about the team") { open = true }
            if (open) Menu("Team", { open = false }) {
                MenuItem("Teams and settings", { open = false; here.go(TeamRoute) }, Lucide.Users)
                MenuItem("Old chats", { open = false; here.go(OldChatsRoute) }, Lucide.History)
            }
        }
    }
}
