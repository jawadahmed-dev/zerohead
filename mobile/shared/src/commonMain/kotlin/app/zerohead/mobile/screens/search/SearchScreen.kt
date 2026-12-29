package app.zerohead.mobile.screens.search

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.arrowsThrough
import app.zerohead.mobile.lib.asksOperator
import app.zerohead.mobile.lib.workspaceRank
import app.zerohead.mobile.model.BotSearchHit
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.screens.connectors.ConnectorRoute
import app.zerohead.mobile.screens.memory.*
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.screens.tasks.NewTaskRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.screens.work.RoutineRoute
import app.zerohead.mobile.screens.work.ViewRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.ThemeChoice
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

private data class SearchRow(val title: String, val note: String? = null, val route: () -> Unit)
private data class SearchGroup(val name: String, val rows: List<SearchRow>)

/** How many results of one kind are shown at first, and how many each press of Show more adds. */
private const val SEARCH_PAGE = 6

@Composable
internal fun SearchScreen(here: Here) {
    val api = here.api.search
    val connection by here.computer.rpc.state.collectAsStateWithLifecycle()
    val online = connection is ConnectionState.Connected
    val dark = Zh.look.dark
    val desk = Zh.desk
    var input by rememberSaveable { mutableStateOf("") }
    var query by remember { mutableStateOf(input.trim()) }
    var confirmPause by remember { mutableStateOf(false) }
    var commandStatus by remember { mutableStateOf<String?>(null) }
    val commandWork = rememberWork()
    val words = input.trim()
    val shown = remember(words) { mutableStateMapOf<String, Int>() }
    fun shownOf(name: String) = shown[name] ?: SEARCH_PAGE
    LaunchedEffect(input) { delay(250); query = input.trim() }
    val views = rememberLive(here.computer, here.key("lenses"), ViewChanges::list) { here.api.views.list() }
    val routines = rememberLive(here.computer, here.key("search/routines"), SearchChanges::routines) { api.routines() }
    val operator = rememberLive(here.computer, "operator/config", SearchChanges::operator) { api.operator() }
    val commands = rememberLive(here.computer, here.key("skills/commands"), SkillChanges::commands, ask = words.startsWith('/')) {
        here.api.skills().commands()
    }
    val queryKey = remember(query) { newKey() }
    val recall = rememberLive(here.computer, here.key("search/recall/$queryKey"), SearchChanges::people, ask = query.isNotBlank() && !query.startsWith('/')) {
        coroutineScope {
            val notes = async { here.api.memory().search(query, "notes", recall = true) }
            val people = async { here.api.memory().search(query, "people", recall = true) }
            (notes.await() + people.await()).distinctBy { it.path }
        }
    }
    val messages = rememberLive(here.computer, here.key("search/messages/$queryKey"), SearchChanges::messages, ask = query.isNotBlank() && !query.startsWith('/')) {
        api.messages(query)
    }
    val recallRows = if (words == query && words.isNotBlank()) recall.value.orEmpty().filter { it.path.startsWith("notes/") || it.path.startsWith("people/") } else emptyList()
    var next by remember(messages.value) { mutableStateOf(messages.value?.next) }
    var hits by remember(messages.value) { mutableStateOf(messages.value?.hits.orEmpty()) }
    val loadMore = rememberWork()
    val local = buildList {
        add(SearchGroup("Commands", listOf(
            SearchRow("New task", "Action") { here.replace(NewTaskRoute()) },
            SearchRow("Switch theme", "Action") {
                here.phone.appearance.chooseTheme(if (dark) ThemeChoice.LIGHT else ThemeChoice.DARK)
                commandStatus = if (dark) "Switched to light theme." else "Switched to dark theme."
            },
            SearchRow("Pause all routines", "Action") {
                when {
                    !online -> commandStatus = "Offline. Reconnect to load current routines before pausing."
                    routines.error != null -> commandStatus = routines.error
                    routines.value == null -> commandStatus = "Loading current routines… try again in a moment."
                    routines.value.orEmpty().all { it.paused } -> commandStatus = "All routines are already paused."
                    else -> confirmPause = true
                }
            },
        )))
        add(SearchGroup("Chats", here.all.bots.value?.bots.orEmpty().flatMap { bot ->
            val botRow = SearchRow(bot.name, "Chat") {
                here.back()
                if (bot.taskId != null) here.openChat(bot.taskId, bot.name)
                else here.sections.open(Section.TEAM)
            }
            listOf(botRow) + bot.threads.filter { it.state != "not_sent" }.map { thread ->
                SearchRow(thread.title, "Thread with ${bot.name}") { here.back(); here.openChat(thread.taskId, bot.name) }
            }
        }))
        add(SearchGroup("Tasks", here.all.tasks.value.orEmpty().filter { it.kind != "chat" }.map { task ->
            SearchRow("#${task.number} ${task.title}") { here.replace(TaskRoute(task.id)) }
        }))
        add(SearchGroup("Notes & People", recallRows.map { hit ->
            SearchRow(hit.title, hit.snippet.joinToString("") { it.text }.ifBlank { hit.path }) { here.replace(MemoryPageRoute(hit.path)) }
        }))
        val recalled = recallRows.mapTo(mutableSetOf()) { it.path }
        add(SearchGroup("Memory", here.all.pages.value.orEmpty().filterNot { it.path in recalled }.map { page ->
            SearchRow(page.title.ifBlank { page.path }, page.path) { here.replace(MemoryPageRoute(page.path)) }
        }))
        add(SearchGroup("Agents", here.all.agentList.map { agent -> SearchRow(agent.name, agent.title) { here.replace(AgentRoute(agent.id)) } }))
        add(SearchGroup("Views", views.value.orEmpty().map { view -> SearchRow(view.title, view.description) { here.replace(ViewRoute(view.id)) } }))
        add(SearchGroup("Routines", routines.value.orEmpty().map { routine ->
            SearchRow(routine.title, "Paused".takeIf { routine.paused }) { here.replace(RoutineRoute(routine.id)) }
        }))
        add(SearchGroup("Connectors", here.all.connectors.value.orEmpty().map { connector ->
            SearchRow(connector.name, "Off".takeUnless { connector.enabled }) { here.replace(ConnectorRoute(connector.id)) }
        }))
        add(SearchGroup("Companies", here.companies.map { company ->
            SearchRow(company.name) { here.back(); here.choose(company.id) }
        }))
        add(SearchGroup("Pages", Section.entries.map { section -> SearchRow(section.label) { here.back(); here.sections.open(section) } } + listOf(
            SearchRow("Memory changes") { here.replace(MemoryChangesRoute()) },
            SearchRow("Memory proposals") { here.replace(MemoryProposalsRoute()) },
            SearchRow("Settings / General") { here.replace(SettingsRoute("general")) },
            SearchRow("Settings / Your team’s rules") { here.replace(SettingsRoute("company")) },
            SearchRow("Settings / Apps and tools") { here.replace(SettingsRoute("tools")) },
            SearchRow("Settings / Notifications") { here.replace(SettingsRoute("notifications")) },
            SearchRow("Settings / Phone and other devices") { here.replace(SettingsRoute("devices")) },
        )))
    }.map { group ->
        if (group.name == "Notes & People") group else group.copy(rows = group.rows.map { row -> row to
            maxOf(workspaceRank(row.title, words), workspaceRank(row.note.orEmpty(), words)) }
            .filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first })
    }
    val slash = if (words.startsWith('/')) commands.value.orEmpty().filter {
        val term = words.removePrefix("/")
        workspaceRank(it.name.trimStart('/'), term) > 0 || workspaceRank(it.label, term) > 0
    } else emptyList()
    val messageRows = if (words == query && words.isNotBlank()) hits else emptyList()
    val total = local.sumOf { it.rows.size } + slash.size + messageRows.size
    val configured = operator.value?.configured == true
    val exact = local.asSequence().flatMap { it.rows.asSequence() }.firstOrNull { row ->
        row.title.equals(words, true) || row.title.replaceFirst(Regex("^#\\d+ "), "").equals(words, true)
    }
    val sources = listOf(views, routines, here.all.agents, here.all.tasks, here.all.pages, here.all.bots, here.all.connectors, recall, messages)
    fun enter() {
        if (words.isBlank()) return
        // In a window Enter takes what stands first. The arrow keys go on to the others.
        val first = if (desk) local.firstNotNullOfOrNull { it.rows.firstOrNull() } else null
        if (exact != null) exact.route()
        else if (first != null) first.route()
        else if (configured && online && query == words && total == 0 &&
            sources.all { it.value != null && it.error == null } && asksOperator(words)) {
            here.go(OperatorRoute(words, submit = true))
        }
    }
    Sheet("Search workspace", here::back, tone = if (desk) SheetTone.PICKER else SheetTone.NORMAL,
        out = { PlainButton("Close", onClick = here::back) },
        main = {},
    ) {
        // Who opens it in a window types at once. On a phone the keyboard would cover what is here.
        val field = remember { FocusRequester() }
        if (desk) LaunchedEffect(Unit) { val _ = runCatching { field.requestFocus() } }
        Column(Modifier.arrowsThrough()) {
        Input(input, { input = it; commandStatus = null }, "Search workspace", Modifier.focusRequester(field), placeholder = "Search workspace", onGo = ::enter)
        OutlineButton("Ask / Plan") { here.go(OperatorRoute(words, submit = configured && online && words.isNotBlank())) }
        commandStatus?.let { Note(it) }
        Trouble(commandWork.error)
        if (words.isBlank()) {
            // Nothing is listed until something is typed.
            if (commandStatus == null) Note("Type to find a screen, task, chat or note, or a command such as New task.")
        } else {
            if (total == 0) {
                if (query != words || !messages.settled && online || !recall.settled && online) Note("Searching workspace…")
                else Note("No results for “$words”.")
            }
            local.filter { it.rows.isNotEmpty() }.forEach { group ->
                Label(group.name)
                group.rows.take(shownOf(group.name)).forEach { row ->
                    ListRow(row.title, row.note, row.route, noteLines = Int.MAX_VALUE, trailing = { Chevron() })
                }
                if (group.rows.size > shownOf(group.name)) ShowMore(group.name) { shown[group.name] = shownOf(group.name) + SEARCH_PAGE }
            }
            if (slash.isNotEmpty()) {
                val name = "Slash commands"
                Label(name)
                slash.take(shownOf(name)).forEach { command ->
                    val label = "/${command.qualifiedName.ifBlank { command.name }.trimStart('/')}"
                    ListRow(label, command.description, command.skillPath?.let { path -> { here.replace(skillRoute(path, command.skillScope.orEmpty())) } }, noteLines = Int.MAX_VALUE)
                }
                if (slash.size > shownOf(name)) ShowMore(name) { shown[name] = shownOf(name) + SEARCH_PAGE }
            }
            if (messageRows.isNotEmpty()) {
                val name = "Messages"
                Label(name)
                messageRows.take(shownOf(name)).forEach { hit -> SearchMessage(here, hit) }
                if (messageRows.size > shownOf(name) || next != null) ShowMore(name, enabled = !loadMore.busy) {
                    val wanted = shownOf(name) + SEARCH_PAGE
                    val cursor = next
                    if (messageRows.size >= wanted || cursor == null) shown[name] = wanted
                    else loadMore.run {
                        val page = api.messages(query, cursor)
                        hits = (hits + page.hits).distinctBy { it.taskId to it.seq }
                        next = page.next
                        shown[name] = wanted
                    }
                }
            }
        }
        if (words.isNotBlank() && recall.error != null) Failed("Notes and people could not be searched.", onRetry = recall::refresh)
        if (words.isNotBlank() && messages.error != null) Failed("Messages could not be searched.", onRetry = messages::refresh)
        Trouble(loadMore.error)
        if (!configured && operator.settled) Note(OPERATOR_UNAVAILABLE)
        }
    }
    if (confirmPause) {
        val shown = routines.value.orEmpty().filterNot { it.paused }
        ConfirmSheet(
            "Pause all routines?",
            shown.joinToString("\n") { it.title },
            "Pause all routines", { confirmPause = false }, calm = true,
        ) {
            val current = api.routines().filterNot { it.paused }
            check(current.map { it.id }.toSet() == shown.map { it.id }.toSet()) { "The active routines changed. Review them again." }
            try { current.forEach { api.pauseRoutine(it.id) } } finally { routines.refresh() }
            commandStatus = "Paused ${current.size} routines."
            confirmPause = false
        }
    }
}

@Composable
private fun ShowMore(name: String, enabled: Boolean = true, onClick: () -> Unit) {
    PlainButton("Show more ${name.lowercase()}", enabled = enabled, onClick = onClick)
}

@Composable
private fun SearchMessage(here: Here, hit: BotSearchHit) {
    val from = hit.thread?.let { "$it, thread with ${hit.bot}" } ?: hit.bot
    val text = if (hit.kind == "owner") "You: ${hit.text}" else hit.text
    ListRow(text, from, { here.back(); here.openChat(hit.taskId, hit.bot) }, noteLines = Int.MAX_VALUE, trailing = { Chevron() })
}
