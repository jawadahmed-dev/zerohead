package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.data.BotChatChanges
import app.zerohead.mobile.data.ProjectChanges
import app.zerohead.mobile.data.agents
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.chatModelForPicker
import app.zerohead.mobile.lib.chatModelFromPicker
import app.zerohead.mobile.lib.isListed
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.orderedThreads
import app.zerohead.mobile.lib.threadWord
import app.zerohead.mobile.model.AgentBotFile
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.model.BotThread
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Exact
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.Finger
import app.zerohead.mobile.parts.FoldLine
import app.zerohead.mobile.parts.GroupName
import app.zerohead.mobile.parts.NeedsDisc
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Loaded
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.inbox.ItemRoute
import app.zerohead.mobile.screens.memory.MemoryRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.tasks.rememberTaskStates
import app.zerohead.mobile.screens.team.AgentFileSheet
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.screens.work.RoutineRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

@Composable
internal fun BotPanel(here: Here, agent: String, name: String, close: (() -> Unit)? = null, taskResults: TaskResults? = null) {
    val api = here.api.chats
    val bots = rememberLive(here.computer, here.key("bot/$agent"), BotChatChanges::list) { api.list(agent) }
    val summary = here.all.bots.value?.bots?.firstOrNull { it.agentId == agent }
    val bot = bots.value?.bots?.firstOrNull { it.agentId == agent } ?: summary
    val results = rememberLive(here.computer, here.key("bot/$agent/results"), BotChatChanges::list) { api.results(agent) }
    var open by rememberSaveable(agent) { mutableStateOf("") }
    var threadKey by rememberSaveable(agent) { mutableStateOf(newKey()) }
    var filePath by rememberSaveable(agent) { mutableStateOf("") }
    var filesOpen by rememberSaveable(agent) { mutableStateOf(false) }
    var settings by rememberSaveable(agent) { mutableStateOf(false) }
    var finished by rememberSaveable(agent) { mutableStateOf(false) }
    var routinesOpen by rememberSaveable(agent) { mutableStateOf(false) }
    val files = rememberLive(here.computer, here.key("bot/$agent/files"), { it.name == "bot_files.changed" }, ask = filesOpen) { here.api.agents.files(agent) }
    val routines = rememberLive(here.computer, here.key("bot/$agent/routines"), ProjectChanges::routines, ask = routinesOpen) { api.routines(agent) }
    val member = here.all.agentList.firstOrNull { it.id == agent }
    val asks = here.all.inbox.value?.items.orEmpty().filter { it.agentId == agent && it.doneAt == null && it.kind in
        setOf("approval", "question", "action_needed", "decision", "bot_file", "run_limit") }
    val tasks = here.all.tasks.value.orEmpty().filter { it.assigneeAgentId == agent && it.kind in setOf("work", "routine_run") }
        .sortedByDescending { it.updatedAt }
    val done = tasks.filterNot { it.open }
    val states = rememberTaskStates(here)
    val work = rememberWork()
    val drafts = LocalDesk.current?.drafts
    val config = member?.adapterConfig as? JsonObject
    val model = (config?.get("model") as? JsonPrimitive)?.contentOrNull
    val effort = (config?.get("effort") as? JsonPrimitive)?.contentOrNull
    val provider = (config?.get("provider") as? JsonPrimitive)?.contentOrNull.takeIf { member?.adapter == "pi" }
    val spent = here.all.costs.value.orEmpty().filter { it.agentId == agent }
    val cost = spent.sumOf { it.costE7 + it.estimatedCostE7 }
    val unpriced = spent.any { it.unpricedInputTokens > 0 || it.unpricedOutputTokens > 0 }
    val budget = here.all.budgets.value?.budgets?.firstOrNull { it.agentId == agent }
    fun refresh() { bots.refresh(); here.all.bots.refresh() }
    val desk = Zh.desk

    @Composable
    fun Group(text: String, count: Int = 0) = if (desk) GroupName(text, count) else Label(text)

    Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (close == null) IconButton(Lucide.ArrowLeft, "Back", onClick = here::back)
            Text("What ${bot?.name ?: name} is on", if (close == null) Modifier else Modifier.weight(1f).padding(start = 14.dp), if (close == null) Zh.type.strong else Zh.type.label.copy(fontSize = 17.sp))
            if (close != null) IconButton(Lucide.X, "Close the panel", key = app.zerohead.mobile.desktop.Shortcut.PANEL, onClick = close)
        }
        Screen {
            if (work.error != null || bots.error != null) item { Trouble(work.error ?: bots.error) }
            if (asks.isNotEmpty()) item {
                if (!desk) Label("Needs you", top = 0.dp)
                else Row(Modifier.padding(bottom = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    NeedsDisc(asks.size)
                    Text("Needs you", Modifier.semantics { heading() }, Zh.type.label.copy(fontSize = 17.sp))
                }
            }
            items(asks, { "ask/${it.id}" }) { ask ->
                PanelLine(ask.title, null, Tone.YOU) { here.go(ask.approvalId?.let(::ApprovalRoute) ?: ItemRoute(ask.id)) }
            }
            val waiting = tasks.filter { it.open }
            if (waiting.isNotEmpty()) item { Group("Work", waiting.size) }
            items(waiting, { "work/${it.id}" }) { task ->
                ListRow(task.title, states(task).text, { here.go(TaskRoute(task.id)) }, line = false, close = desk)
            }
            val team = here.all.inOrder.filter { it.reportsTo == agent }
            if (team.isNotEmpty()) item { Group("Works for $name", team.size) }
            items(team, { "team/${it.id}" }) { one ->
                val line = here.all.lines[one.id]
                ListRow(one.name, line?.text, {
                    val chat = here.all.bots.value?.bots?.firstOrNull { it.agentId == one.id }?.taskId
                    if (chat != null) here.openChat(chat, one.name) else here.go(AgentRoute(one.id))
                }, noteLines = 2, line = false, close = desk, leading = { AgentFace(one.id, one.name, ring = line?.ring) })
            }
            val threads = orderedThreads(bot?.threads.orEmpty().filter { isListed(it, drafts?.holds(here.key("chat/${it.taskId}")) == true, null) })
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    if (desk) GroupName("Threads", threads.size, top = 12.dp) else Label("Threads", top = 10.dp)
                    if (bot != null && bot.closed == null) IconButton(Lucide.Plus, "New thread", enabled = !work.busy) {
                        work.run {
                            val thread = api.createThread(agent, threadKey, "now")
                            threadKey = newKey()
                            refresh()
                            here.go(ChatRoute(thread.taskId, name, focus = true))
                        }
                    }
                }
            }
            if (threads.isEmpty()) item { Note("No threads yet.") }
            items(threads, { "thread/${it.taskId}" }) { thread ->
                val go = { here.go(ChatRoute(thread.taskId, name)) }
                if (desk) Hang(threadTone(thread.state), last = thread === threads.last()) { WorkLine(thread.title, null, "", thread.state, "", go, threadWord(thread)) }
                else PanelLine(thread.title, threadWord(thread), threadTone(thread.state), go)
            }
            if ((bot?.moreThreads ?: 0) > 0 && bots.value == null) item {
                PlainButton("Show more threads", onClick = bots::refresh)
            }
            if ((bot?.archivedThreads ?: 0) > 0) item {
                PlainButton("Archived threads · ${bot?.archivedThreads}") { open = "archived" }
            }
            item { Group("Results") }
            live(results, "Loading results…") { page ->
                val rows = taskResults?.with(page.items) ?: page.items
                if (rows.isEmpty()) item { Note("No results yet.") }
                items(rows.take(5)) { result -> ChatResult(here, result, name, jump = taskResults?.jump) }
                if (page.next != null || rows.size > 5) item { PlainButton("Show more results") { open = "results" } }
            }
            if (done.isNotEmpty()) item {
                Fold("Finished work · ${done.size}", finished) { finished = !finished }
            }
            if (finished) items(done, { "done/${it.id}" }) { task ->
                ListRow(task.title, states(task).text,
                    { here.go(TaskRoute(task.id)) }, line = false, close = desk)
            }
            item { Fold("Files and memory", filesOpen) { filesOpen = !filesOpen } }
            if (filesOpen) {
                live(files, "Loading files…") { view ->
                    items(view.files, { "file/${it.path}" }) { file ->
                        ListRow(file.path, if (file.state != "saved" || file.proposal != null) "${file.path} waits for you" else null,
                            { filePath = file.path }, line = false)
                    }
                    item {
                        PlainButton("Notes, people, skills", icon = Lucide.Folder) { here.sections.open(Section.LIBRARY, MemoryRoute(agent)) }
                        if (member?.independent == true) {
                            ListRow("Company memory", if (view.companyRead) "On" else "Off", {
                                filePath = ""
                                open = "access"
                            }, line = false)
                        }
                        if (member?.independent != true || view.companyRead) {
                            PlainButton("Company memory", icon = Lucide.Folder) { here.sections.open(Section.LIBRARY, app.zerohead.mobile.screens.memory.MemoryRoute()) }
                        }
                        Note("A bot that can run commands on this computer could open another bot’s files. Undo puts a page back, but cannot take back what a bot has already read.")
                    }
                }
            }
            item { Fold("Routines", routinesOpen) { routinesOpen = !routinesOpen } }
            if (routinesOpen) live(routines, "Loading routines…") { rows ->
                if (rows.isEmpty()) item { Note("No routines yet.") }
                items(rows, { "routine/${it.id}" }) { routine ->
                    ListRow(routine.title, if (routine.paused) "Paused" else routine.nextDueAt?.let { clockTime(it, here.all.now) },
                        { here.sections.open(Section.ROUTINES, RoutineRoute(routine.id)) }, line = false)
                }
            }
            item { Fold("Settings", settings) { settings = !settings } }
            if (settings && bot != null) item {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (member != null) {
                        val (tool, slug) = chatModelForPicker(member.adapter, model, provider)
                        app.zerohead.mobile.shared.ModelRow(here, "Model", tool, app.zerohead.mobile.shared.ModelChoice(slug, effort),
                            enabled = here.levels.hasRemoteSettings && !work.busy && bot.closed == null) { choice ->
                            work.run {
                                api.botModel(member.id, config ?: JsonObject(emptyMap()), chatModelFromPicker(tool, choice.model, provider), choice.effort)
                                here.all.agents.refresh()
                                refresh()
                            }
                        }
                        if (!here.levels.hasRemoteSettings) Note(app.zerohead.mobile.parts.ON_THE_COMPUTER)
                    }
                    val enabled = !work.busy && bot.closed == null
                    SettingToggle("Lead", "First in the list. Only one bot has it.", bot.lead, enabled) {
                        work.run { api.settings(agent) { put("lead", !bot.lead) }; refresh() }
                    }
                    SettingToggle("Pinned", "Stays at the top", bot.pinned, enabled) {
                        work.run { api.settings(agent) { put("pinned", !bot.pinned) }; refresh() }
                    }
                    SettingToggle("Muted", "You still hear when $name needs you", bot.muted, enabled) {
                        work.run { api.settings(agent) { put("muted", !bot.muted) }; refresh() }
                    }
                    if (bot.threadsReturn == "always" || bot.threads.any { it.byBot }) {
                        SettingToggle("Bring results over by themselves", "Of the threads $name starts", bot.threadsReturn == "always", enabled) {
                            work.run { api.settings(agent) { put("threads_return", if (bot.threadsReturn == "always") "ask" else "always") }; refresh() }
                        }
                    }
                    ListRow("Your messages an hour", "The most $name answers · ${bot.ownerPerHour}", { open = "rate" }.takeIf { enabled }, line = false)
                    if (here.levels.hasBotCharacter && bot.closed == null) {
                        PlainButton("Look and voice") { open = "character" }
                    }
                    ListRow("Spending", listOfNotNull(money(cost).takeIf { cost > 0 || !unpriced }, budget?.let { "of ${money(it.limitE7)}" },
                        "Some cost unknown".takeIf { unpriced }).joinToString(" "), { here.sections.open(Section.SPENDING) }, line = false)
                    PlainButton("How $name works") { here.sections.open(Section.TEAM, AgentRoute(agent)) }
                }
            }
        }
    }
    val shut = { open = "" }
    when (open) {
        "results" -> ResultsSheet(here, agent, name, shut, taskResults)
        "archived" -> ArchivedThreadsSheet(here, agent, name, shut)
        "character" -> if (bot != null) CharacterSheet(here, bot, shut, { refresh() })
        "rate" -> if (bot != null) EditChatWord("Your messages to $name", "Answered in one hour", bot.ownerPerHour.toString(), shut) { text ->
            val rate = text.toIntOrNull()?.takeIf { it in 0..600 && text.all(Char::isDigit) } ?: error("Use a number from 0 to 600.")
            api.settings(agent) { put("owner_per_hour", rate) }
            refresh()
        }
        "access" -> files.value?.let { view ->
            ConfirmSheet("Company memory", if (view.companyRead) "Remove this bot’s access to company memory while it works on its own?"
                else "Allow this bot to read company memory while it works on its own?", if (view.companyRead) "Remove access" else "Allow access", shut) {
                api.fileAccess(agent, view.revision, !view.companyRead)
                files.refresh()
                shut()
            }
        }
    }
    val view = files.value
    val chosen = view?.files?.firstOrNull { it.path == filePath }
    if (view != null && chosen != null) {
        // It stays the same dialog while an answer is on its way.
        val asks = remember(filePath) { chosen.reviewId != null || chosen.proposal != null }
        if (asks) AgentFileSheet(here, name, view, filePath, proposed = remember(filePath) { chosen.reviewId == null }, { filePath = "" }) {
            filePath = ""
            files.refresh()
        } else SavedTextSheet(here, bot, agent, name, chosen) { filePath = "" }
    }
}

@Composable
private fun PanelLine(title: String, detail: String?, tone: Tone, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().press(onClick = open).heightIn(min = Finger).padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(tone)
        Text(title, Modifier.weight(1f))
        detail?.let { Note(it, Modifier.weight(0.5f, fill = false)) }
    }
}

/** The colour of a thread's line. Its word says the same. */
internal fun threadTone(state: String) = when (state) {
    "needs", "failed" -> Tone.YOU
    "working" -> Tone.ALIVE
    "done" -> Tone.DONE
    else -> Tone.NONE
}

@Composable
private fun Fold(text: String, open: Boolean, toggle: () -> Unit) {
    if (Zh.desk) FoldLine(text, open, onClick = toggle)
    else PlainButton(text, icon = if (open) Lucide.ChevronDown else Lucide.ChevronRight, onClick = toggle)
}

@Composable
private fun SettingToggle(title: String, note: String, on: Boolean, enabled: Boolean, change: () -> Unit) {
    ListRow(title, note, change.takeIf { enabled }, line = false, noteLines = 2, trailing = { Note(if (on) "On" else "Off") })
}

@Composable
private fun ArchivedThreadsSheet(here: Here, agent: String, name: String, close: () -> Unit) {
    val threads = rememberLive(here.computer, here.key("bot/$agent/archived"), BotChatChanges::list) { here.api.chats.archived(agent) }
    val closed = here.all.bots.value?.bots?.firstOrNull { it.agentId == agent }?.closed != null
    val work = rememberWork()
    var deleting by remember { mutableStateOf<BotThread?>(null) }
    Sheet("Archived threads of $name", close, busy = work.busy, error = work.error, out = { PlainButton("Close", onClick = close) }) {
        Loaded(threads, "Loading archived threads…") { rows ->
            if (rows.isEmpty()) Note("None. A thread is archived in its own menu.")
            for (thread in rows) ListRow(thread.title, clockTime(thread.lastAt, here.all.now), { close(); here.go(ChatRoute(thread.taskId, name)) }, line = false, trailing = {
                Row {
                    if (!closed) PlainButton("Restore", Modifier.semantics { contentDescription = "Restore ${thread.title}" }, enabled = !work.busy) {
                        work.run {
                            here.api.chats.restore(thread.taskId)
                            here.all.bots.refresh()
                            close()
                            here.go(ChatRoute(thread.taskId, name))
                        }
                    }
                    PlainButton("Delete", Modifier.semantics { contentDescription = "Delete ${thread.title}" }, enabled = !work.busy) { deleting = thread }
                }
            })
        }
    }
    deleting?.let { thread ->
        ConfirmSheet("Delete “${thread.title}”?", "What was said in it and its notes are gone for good. Tasks, files and what it cost stay.", "Delete thread", { deleting = null }, calm = true) {
            here.api.chats.delete(thread.taskId)
            threads.refresh()
            here.all.bots.refresh()
            deleting = null
        }
    }
}

/** The text runs use. A question about the file is for [AgentFileSheet]. */
@Composable
private fun SavedTextSheet(here: Here, bot: BotRow?, agent: String, name: String, file: AgentBotFile, close: () -> Unit) {
    Sheet(file.path, close, out = { PlainButton("Close", onClick = close) }) {
        Note(if (file.path == "soul.md") "$name’s instructions, read in every run." else "What $name always remembers, read in every run.")
        if (file.approved.isNotBlank()) Exact(file.approved)
        else Note("No saved text.")
        file.problem?.let { Note(it) }
        if (bot != null) PlainButton("How $name works") {
            close()
            here.sections.open(Section.TEAM, AgentRoute(agent))
        }
    }
}
