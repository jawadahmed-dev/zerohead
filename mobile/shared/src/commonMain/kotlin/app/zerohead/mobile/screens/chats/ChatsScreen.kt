package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.background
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
import app.zerohead.mobile.icons.Icon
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
import app.zerohead.mobile.parts.MenuLine
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.inbox.InboxRoute
import app.zerohead.mobile.shell.CompanyItems
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.RenameCompany
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.shell.TopSurface
import app.zerohead.mobile.shell.ViewSwitch
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.delay

/** The list of bots with their threads. */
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
    ChatsTop(here, query, { query = it }, { newBot = true })
    Screen {
        if (work.error != null) item { Trouble(work.error) }
        live(here.all.bots, "Loading your bots…") { list ->
            if (!list.ready) item { Note("Chats are not ready on the computer. Restart zerohead there.") }
            else if (wanted.isNotEmpty()) {
                for (bot in orderedBots(list.bots)) {
                    if (bot.name.contains(wanted, ignoreCase = true)) item("bot/${bot.agentId}") { BotLine(bot, now) { open(bot) } }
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
                Note("No bots yet. A bot has its own chat, files and memory.")
                PlainButton("New bot") { newBot = true }
            } else for (bot in orderedBots(list.bots)) {
                item("bot/${bot.agentId}") { BotLine(bot, now) { open(bot) } }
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
private fun BotLine(bot: BotRow, now: Long, open: () -> Unit) {
    ListRow(
        bot.name + if (bot.lead) "   Lead" else "",
        botLine(bot),
        open,
        line = false,
        leading = { AgentFace(bot.agentId, bot.name, look = CharacterLook.of(bot.look, bot.agentId), mood = botMood(bot), size = 34.dp) },
        trailing = {
            Column(horizontalAlignment = Alignment.End) {
                bot.lastAt?.takeIf { it > 0 }?.let { Note(clockTime(it, now)) }
                if (bot.unread > 0) Text("${if (bot.unread > 99) "99+" else bot.unread.toString()} new", style = Zh.type.small.copy(fontWeight = Zh.type.strong.fontWeight))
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

@Composable
private fun ChatsTop(here: Here, query: String, onQuery: (String) -> Unit, newBot: () -> Unit) = TopSurface {
    var open by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    val waits = here.all.inbox.value?.needsCount ?: 0
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(6.dp)) {
        ViewSwitch(here, Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Input(query, onQuery, "Search bots and messages", Modifier.weight(1f), placeholder = "Search")
            if (query.isNotEmpty()) IconButton(Lucide.X, "Clear the search") { onQuery("") }
            IconButton(Lucide.Plus, "New bot", onClick = newBot)
            Box {
                IconButton(Lucide.Ellipsis, "Menu") { open = true }
                if (open) Menu("Menu", { open = false }, fromTop = true) {
                    val close = { open = false }
                    MenuItem("Company memory", { close(); here.sections.open(Section.MEMORY) }, Lucide.BookOpen)
                    MenuItem("Old chats", { close(); here.go(OldChatsRoute) }, Lucide.History)
                    for (section in listOf(Section.ROUTINES, Section.SPENDING, Section.SETTINGS)) {
                        MenuItem(section.label, { close(); here.sections.open(section) }, section.icon)
                    }
                    MenuLine()
                    CompanyItems(here, { renaming = true }, close)
                }
            }
        }
        val needs = if (waits > 0) "Needs you, $waits" else "Needs you, nothing waits"
        Row(Modifier.fillMaxWidth().press { here.go(InboxRoute) }.heightIn(min = 44.dp).padding(horizontal = 10.dp)
            .semantics { contentDescription = needs }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Lucide.Inbox)
            Text("Needs you", Modifier.weight(1f))
            if (waits > 0) Text(if (waits > 99) "99+" else waits.toString(), style = Zh.type.strong, color = Zh.colors.light)
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(if (waits > 0) Zh.colors.light else Zh.colors.line))
    if (renaming) RenameCompany(here) { renaming = false }
}
