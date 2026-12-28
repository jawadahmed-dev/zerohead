package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.CharacterLook
import app.zerohead.mobile.data.BotChatChanges
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.botLine
import app.zerohead.mobile.lib.botMood
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.orderedBots
import app.zerohead.mobile.lib.orderedThreads
import app.zerohead.mobile.lib.threadWord
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.model.BotThread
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
import app.zerohead.mobile.screens.team.TeamRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.delay

/** The team as a list of chats, each with its threads. */
@Composable
fun ChatsScreen(here: Here) = Column {
    val work = rememberWork()
    val now = here.all.now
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
    var tail by androidx.compose.runtime.remember(here.company.id, wanted) { mutableStateOf(emptyList<app.zerohead.mobile.model.BotSearchHit>()) }
    fun open(bot: BotRow) = work.run {
        here.go(ChatRoute(bot.taskId ?: here.api.chats.open(bot.agentId).taskId, bot.name))
    }
    TeamTop(here, query, { query = it }, { newBot = true })
    Screen {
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
            } else for (bot in orderedBots(list.bots)) {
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
                    Box(Modifier.padding(start = 40.dp)) {
                        PlainButton(if (all) "Show less" else "${threads.size - 3} more", icon = Lucide.ChevronRight) {
                            expanded = (expanded.split(',').filter { it.isNotEmpty() && it != bot.agentId } +
                                if (all) emptyList() else listOf(bot.agentId)).joinToString(",")
                        }
                    }
                }
            }
        }
    }
    if (newBot) NewBotSheet(here, name, { name = it }, what, { what = it }) { newBot = false }
}

@Composable
private fun BotLine(here: Here, bot: BotRow, now: Long, open: () -> Unit) {
    ListRow(
        bot.name,
        botLine(bot),
        open,
        line = false,
        noteColor = Zh.colors.textSecondary,
        beside = (if (bot.lead) "Lead" else here.all.agentList.firstOrNull { it.id == bot.agentId }?.title?.trim()?.ifEmpty { null })?.let { tag -> { RoleTag(tag) } },
        leading = { AgentFace(bot.agentId, bot.name, look = CharacterLook.of(bot.look, bot.agentId), mood = botMood(bot), size = 42.dp) },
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
            val x = 17.dp.toPx()
            val end = if (last) center.y else size.height
            val step = 5.dp.toPx()
            val radius = 1.dp.toPx()
            var y = 0f
            while (y <= end) { drawCircle(trunk, radius, Offset(x, y)); y += step }
            for (i in 1..4) drawCircle(color, radius, Offset(x + step * i, center.y))
        }.padding(start = 41.dp, end = 2.dp),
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
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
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
