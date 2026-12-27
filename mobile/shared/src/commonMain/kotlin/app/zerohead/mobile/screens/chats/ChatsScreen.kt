package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.botMood
import app.zerohead.mobile.lib.botState
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.shownState
import app.zerohead.mobile.lib.threadState
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.MenuLine
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.inbox.InboxRoute
import app.zerohead.mobile.screens.team.NewAgentRoute
import app.zerohead.mobile.shell.BarScale
import app.zerohead.mobile.shell.CompanyItems
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.RenameCompany
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.shell.TopSurface
import app.zerohead.mobile.shell.ViewSwitch
import app.zerohead.mobile.theme.Zh

/** The list of bots with their threads. */
@Composable
fun ChatsScreen(here: Here) = Column {
    val work = rememberWork()
    val now = here.all.now
    ChatsTop(here)
    Screen {
        if (work.error != null) item { Trouble(work.error) }
        live(here.all.bots, "Loading your bots…") { list ->
            if (!list.ready) item { Note("Chats are not ready on the computer. Restart zerohead there.") }
            else if (list.bots.isEmpty()) item { Note("No bots yet. A bot has its own chat, files and memory.") }
            for (bot in list.bots) {
                val state = shownState(bot)
                item(key = bot.agentId) {
                    ListRow(
                        bot.name,
                        listOfNotNull(botState(state), bot.preview?.text?.takeIf { it.isNotBlank() } ?: bot.title.takeIf { it.isNotBlank() }).joinToString(" · "),
                        {
                            work.run {
                                val chat = bot.taskId ?: here.api.chats.open(bot.agentId).taskId
                                here.go(ChatRoute(chat, bot.name))
                            }
                        },
                        noteColor = if (state == "needs" || state == "held") Zh.colors.light else Zh.colors.textMuted,
                        leading = { AgentFace(bot.agentId, bot.name, mood = botMood(bot), size = 36.dp) },
                        trailing = unread(bot.unread, bot.lastAt, now),
                    )
                }
                items(bot.threads, { it.taskId }) { thread ->
                    ListRow(
                        thread.title, threadState(thread.state), { here.go(ChatRoute(thread.taskId, bot.name)) }, Modifier.padding(start = 30.dp),
                        leading = {
                            Dot(
                                when (thread.state) {
                                    "needs", "failed" -> Tone.YOU
                                    "working" -> Tone.ALIVE
                                    "done" -> Tone.DONE
                                    else -> Tone.NONE
                                },
                            )
                        },
                        trailing = unread(thread.unread, thread.lastAt, now),
                    )
                }
            }
        }
    }
}

private fun unread(count: Long, at: Long?, now: Long): @Composable RowScope.() -> Unit = {
    Column(horizontalAlignment = Alignment.End) {
        at?.takeIf { it > 0 }?.let { Note(clockTime(it, now)) }
        if (count > 0) Text("$count new", style = Zh.type.small.copy(fontWeight = Zh.type.strong.fontWeight))
    }
}

/** The switch, a new bot, the menu and what waits for the owner (`.bot-rail-top`). */
@Composable
private fun ChatsTop(here: Here) = TopSurface {
    var open by remember { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    val waits = here.all.inbox.value?.needsCount ?: 0
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
        BarScale { Row(verticalAlignment = Alignment.CenterVertically) {
            ViewSwitch(here)
            Box(Modifier.weight(1f))
            IconButton(Lucide.Plus, "New bot") { here.go(NewAgentRoute) }
            Box {
                IconButton(Lucide.Ellipsis, "Menu") { open = true }
                if (open) {
                    Menu("Menu", { open = false }, fromTop = true) {
                        val close = { open = false }
                        for ((section, label) in listOf(Section.MEMORY to "Company memory", Section.ROUTINES to "Routines", Section.SPENDING to "Spending", Section.SETTINGS to "Settings")) {
                            MenuItem(label, { close(); here.sections.open(section) }, section.icon)
                        }
                        MenuItem("Old chats", { close(); here.go(OldChatsRoute) }, Lucide.History)
                        MenuLine()
                        CompanyItems(here, { renaming = true }, close)
                    }
                }
            }
        } }
        PlainButton(if (waits > 0) "Needs you, $waits" else "Needs you, nothing waits", icon = Lucide.Inbox) { here.go(InboxRoute) }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(if (waits > 0) Zh.colors.light else Zh.colors.line))
    if (renaming) RenameCompany(here) { renaming = false }
}
