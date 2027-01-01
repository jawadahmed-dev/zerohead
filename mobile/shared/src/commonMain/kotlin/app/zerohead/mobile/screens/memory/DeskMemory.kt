package app.zerohead.mobile.screens.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.data.MemoryChanges
import app.zerohead.mobile.data.memory
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.Bar
import app.zerohead.mobile.desktop.DeskRow
import app.zerohead.mobile.desktop.LocalPane
import app.zerohead.mobile.desktop.OnKey
import app.zerohead.mobile.desktop.PaneHead
import app.zerohead.mobile.desktop.Room
import app.zerohead.mobile.desktop.SearchBox
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.desktop.idOf
import app.zerohead.mobile.desktop.standsBeside
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.DiffKind
import app.zerohead.mobile.lib.DiffLine
import app.zerohead.mobile.lib.LibraryItem
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.diffLines
import app.zerohead.mobile.lib.memoryFolders
import app.zerohead.mobile.lib.memoryHeading
import app.zerohead.mobile.model.MemoryChange
import app.zerohead.mobile.model.MemoryPage
import app.zerohead.mobile.model.MemoryPageInfo
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.Entry
import app.zerohead.mobile.parts.Filter
import app.zerohead.mobile.parts.Filters
import app.zerohead.mobile.parts.Finger
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Loaded
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Select
import app.zerohead.mobile.parts.Selectable
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.Wide
import app.zerohead.mobile.parts.deskSides
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.wider
import app.zerohead.mobile.screens.library.DeskPageRow
import app.zerohead.mobile.screens.library.InLibrary
import app.zerohead.mobile.screens.library.Part
import app.zerohead.mobile.screens.library.ReviewCard
import app.zerohead.mobile.screens.library.WritePage
import app.zerohead.mobile.screens.library.madeWords
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** The pages of a memory in a window: what waits for the owner, then a row for each. In the [library] they are one of its parts. */
@Composable
internal fun DeskPages(here: Here, agent: String?, library: InLibrary?) = Room { room ->
    val api = here.api.memory(agent)
    val pages = if (agent == null) here.all.pages else rememberLive(here.computer, here.key("memory/$agent"), { MemoryChanges.pages(it, agent) }) { api.pages() }
    val proposals = memoryProposals(here, agent)
    var query by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf("") }
    var editor by rememberSaveable { mutableStateOf("") }
    var titleSort by rememberSaveable { mutableStateOf(false) }
    val current = proposals.value.orEmpty().sortedBy { it.createdAt }
    val beside = here.standsBeside()
    val opened = beside.idOf<MemoryPageRoute> { if (it.agent == agent) it.path else "" }
    val writable = here.canWriteMemory(agent)
    val wide = if (library != null) Wide.LIST else Wide.WORDS
    val width = room - deskSides(room, wide) * 2
    val back = here.onBack
    Screen(wide = wide) {
        item("head") {
            val find = @Composable { SearchBox(query, { query = it }, "Search memory") }
            val list = pages.value
            if (library != null) library.top(find, { WritePage(here) }, null)
            else {
                val (title, sub) = memoryHeading(list?.size ?: 0, 0, here.memoryOwner(agent))
                PaneHead(if (list == null) "Memory" else title, back, sub = if (list == null) null else AnnotatedString(sub))
                MemoryReadOnly(here, agent)
                Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { find() }
                    if (writable) {
                        PlainButton("Skills") { here.go(CompanySkillsRoute(agent)) }
                        WritePage(here, agent)
                    }
                }
            }
            if (writable) ReviewCard(here, agent, current) { path -> list.orEmpty().any { it.path == path } }
        }
        live(pages, "Loading your memory.") { list ->
            val narrowed = narrow(here, list, folder, editor, titleSort)
            item("choose") {
                FlowRow(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    if (library != null) {
                        val (title, sub) = memoryHeading(list.size, 0, null)
                        Text(if (list.isEmpty()) "$title $sub" else title, Modifier.padding(end = 6.dp), color = Zh.colors.textSecondary)
                    }
                    if (query.isBlank() && list.isNotEmpty()) {
                        Select("Folder", listOf(Option("", "All folders")) + narrowed.folders, narrowed.folder, { folder = it }, compact = true)
                        Select("Last editor", listOf(Option("", "All editors")) + narrowed.editors, narrowed.editor, { editor = it }, compact = true)
                        Select("Sort by", listOf(Option(false, "Newest change"), Option(true, "Title, A to Z")), titleSort, { titleSort = it }, compact = true)
                        if (narrowed.on) PlainButton("Reset") {
                            folder = ""
                            editor = ""
                            titleSort = false
                        }
                    }
                }
            }
            if (query.isNotBlank()) item { MemorySearchResults(here, agent, query) }
            else {
                if (list.isNotEmpty() && narrowed.pages.isEmpty()) item { Note("No pages match this folder and editor.") }
                items(narrowed.pages, { it.path }) { page ->
                    DeskPageRow(here, page, opened == page.path, beside == null, width, agent, waits = current.any { it.path == page.path })
                }
                item("changes") {
                    Actions(Modifier.padding(top = 12.dp)) {
                        PlainButton("See all changes", icon = Lucide.History) { here.go(MemoryChangesRoute(agent)) }
                        if (current.isNotEmpty() && !writable) PlainButton("${current.size} waiting for review") { here.go(MemoryProposalsRoute(agent)) }
                    }
                }
            }
        }
    }
}

/** Who changed a page last and when, and what it belongs to. */
@Composable
internal fun pageLine(here: Here, path: String, agent: String?, page: MemoryPage?): AnnotatedString {
    val by = page?.changedAt?.let { at -> LibraryItem.Page(MemoryPageInfo(path, page.title, at, page.changedBy)).maker.let { madeWords(here, it, at) } + ". " }.orEmpty()
    val team = path.takeIf { it.startsWith("teams/") }?.split('/')?.getOrNull(1)
    val place = when {
        agent != null -> "In ${here.all.nameOf(agent)}’s own memory."
        team != null -> here.all.teams.value.orEmpty().firstOrNull { it.id == team }?.let { "In the pages of ${it.name}." } ?: "In the pages of a team."
        else -> "In company memory" + memoryFolders[path.substringBefore('/')]?.let { ", $it." }.orEmpty().ifEmpty { "." }
    }
    return AnnotatedString(by + place)
}

/** Under this there is room to write or to read, and not for both. */
private val BOTH = 720.dp

/**
 * A page being written in a window: the text on the left and how it will read on the right, as high
 * as the window. While it is open the list beside it is away. [other] is what somebody else saved
 * meanwhile, to compare with.
 */
@Composable
internal fun DeskEditor(
    title: String,
    draft: String,
    onDraft: (String) -> Unit,
    note: String,
    onNote: (String) -> Unit,
    changed: Boolean,
    busy: Boolean,
    canSave: Boolean,
    error: String?,
    other: String?,
    save: () -> Unit,
    cancel: () -> Unit,
    dictate: @Composable () -> Unit,
    /** Where a new page goes. */
    place: (@Composable () -> Unit)?,
    conflict: (@Composable () -> Unit)?,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val both = maxWidth >= BOTH
    val sides = if (maxWidth < 640.dp) 16.dp else 28.dp
    val pane = LocalPane.current
    DisposableEffect(Unit) {
        // Only what it hid itself comes back.
        val hid = pane?.takeIf { !it.whole }?.turn
        hid?.invoke()
        onDispose { hid?.invoke() }
    }
    var reading by rememberSaveable { mutableStateOf(false) }
    var theirs by remember { mutableStateOf(false) }
    LaunchedEffect(other != null) { theirs = other != null }
    var leaving by remember { mutableStateOf(false) }
    val leave = { if (changed) leaving = true else cancel() }
    app.zerohead.mobile.desktop.HoldRestart { changed }
    OnKey(Shortcut.SAVE) { true.also { if (canSave && !busy) save() } }
    OnKey(Shortcut.CLOSE) { true.also { if (!busy) leave() } }
    Column(Modifier.fillMaxSize().padding(horizontal = sides).padding(top = 18.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), Zh.type.ticketTitle, maxLines = 1)
            dictate()
            PlainButton("Cancel", enabled = !busy, onClick = leave)
            MainButton(if (busy) "Saving…" else "Save page", enabled = canSave && !busy, onClick = save)
        }
        place?.invoke()
        conflict?.invoke()
        val views = listOfNotNull(Filter("write", "Write").takeIf { !both }, Filter("preview", "Preview"), Filter("other", "The new version").takeIf { other != null })
        val view = if (!both && !reading) "write" else if (theirs && other != null) "other" else "preview"
        val turn: (String) -> Unit = {
            reading = it != "write"
            theirs = it == "other"
        }
        if (!both) Filters(views, view, turn, Modifier.padding(bottom = 2.dp), over = 4.dp)
        Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(20.dp)) {
            if (both || view == "write") Column(Modifier.weight(1f).fillMaxHeight()) {
                if (both) Side("Write")
                Paper(draft, onDraft, !busy)
            }
            if (both || view != "write") Column(Modifier.weight(1f).fillMaxHeight()) {
                if (both && views.size > 1) Filters(views, view, turn, Modifier.padding(bottom = 6.dp), over = 0.dp) else if (both) Side("How it reads")
                val shown = if (view == "other") other.orEmpty() else draft
                val scroll = rememberScrollState()
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 8.dp, end = 18.dp, top = 10.dp, bottom = 18.dp)) {
                        when {
                            view == "other" -> Selectable { Text(shown, style = Zh.type.code.copy(fontSize = 13.5.sp, lineHeight = 21.sp)) }
                            shown.isBlank() -> Note("Nothing to preview yet.")
                            else -> MarkdownText(shown, reads = true)
                        }
                    }
                    Bar(scroll)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Input(note, onNote, "Change note (optional)", Modifier.weight(1f), placeholder = "Change note (optional)", enabled = !busy)
        }
        Trouble(error)
    }
    if (leaving) ConfirmSheet("Discard unsaved changes?", "What you wrote here is lost.", "Discard changes", { leaving = false }, calm = true, out = "Keep editing") {
        leaving = false
        cancel()
    }
}

/** What one half of the window is for. */
@Composable
private fun Side(text: String) = Box(Modifier.padding(start = 8.dp, bottom = 6.dp).heightIn(min = Finger), Alignment.CenterStart) { Text(text, color = Zh.colors.textSecondary) }

/** The text itself. It scrolls by itself and is as high as there is room. */
@Composable
private fun Paper(text: String, onText: (String) -> Unit, enabled: Boolean) {
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val colors = Zh.colors
    Box(
        Modifier.fillMaxSize().clip(CardShape).background(colors.raised)
            .border(if (focused) 2.dp else 1.dp, if (focused) colors.text else colors.fieldLine, CardShape).padding(16.dp),
    ) {
        Entry(
            text, onText, Modifier.fillMaxSize().semantics { contentDescription = "Markdown content" },
            Zh.type.code.copy(fontSize = 14.sp, lineHeight = 22.sp), TextFieldLineLimits.MultiLine(), interactions, enabled, readOnly = false, KeyboardOptions.Default, null,
        ) { it() }
    }
}

/** What a change did. What it took away is struck through as well as marked, and a screen reader hears both. */
@Composable
internal fun DiffText(diff: String, modifier: Modifier = Modifier) = DiffText(remember(diff) { diffLines(diff) }, modifier)

@Composable
internal fun DiffText(lines: List<DiffLine>, modifier: Modifier = Modifier) {
    val colors = Zh.colors
    if (lines.isEmpty()) return Note("No text changes.", modifier)
    Column(modifier.fillMaxWidth().clip(ControlShape).border(1.dp, colors.line, ControlShape).padding(vertical = 6.dp).semantics { contentDescription = "What changed" }) {
        Selectable {
            Column {
                for (line in lines) {
                    val style = Zh.type.code.copy(fontSize = 12.5.sp, lineHeight = 19.sp)
                    if (line.kind == DiffKind.GAP) Text("…", Modifier.padding(horizontal = 12.dp, vertical = 2.dp), style, colors.textMuted)
                    else Row(
                        Modifier.fillMaxWidth().then(if (line.kind == DiffKind.ADDED) Modifier.background(colors.current) else Modifier).padding(horizontal = 12.dp)
                            .semantics(mergeDescendants = true) {
                                if (line.kind != DiffKind.SAME) contentDescription = "${if (line.kind == DiffKind.ADDED) "Added" else "Removed"}: ${line.text}"
                            },
                    ) {
                        val removed = line.kind == DiffKind.REMOVED
                        Text(if (line.kind == DiffKind.ADDED) "+" else if (removed) "−" else "", Modifier.width(18.dp), style, colors.textSecondary)
                        Text(
                            line.text.ifEmpty { " " }, Modifier.weight(1f), if (removed) style.copy(textDecoration = TextDecoration.LineThrough) else style,
                            if (line.kind == DiffKind.ADDED) colors.text else if (removed) colors.textMuted else colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

/** One change of a page or of the whole memory. What it did stands under it when that is asked for, with the way to undo it. */
@Composable
internal fun DeskChange(here: Here, agent: String?, change: MemoryChange, page: String?, open: Boolean, onOpen: (Boolean) -> Unit, undo: (() -> Unit)?) = Column {
    val paths = if (page == null) change.paths.joinToString("\n") { "${it.action.replaceFirstChar { sign -> sign.uppercase() }} ${it.path}" } else null
    ListRow(
        change.message, listOfNotNull("${change.authorName} · ${agoWords(change.changedAt, here.all.now)}", paths).joinToString("\n"), null,
        noteLines = Int.MAX_VALUE, line = false,
        trailing = { PlainButton(if (open) "Hide changes" else "Show changes") { onOpen(!open) } },
    )
    if (open) {
        val diff = rememberLive(here.computer, here.key("memory/diff/$agent/${change.id}"), { false }) { here.api.memory(agent).diff(change.id) }
        Column(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 14.dp)) {
            Loaded(diff, "Loading what changed.") { DiffText(it) }
            if (undo != null) OutlineButton("Undo", Modifier.padding(top = 10.dp), onClick = undo)
        }
    }
}

/** The pages this one links to, and those that link to it. Only company memory has them. */
@Composable
internal fun PageNeighbours(here: Here, path: String) {
    val graph = rememberLive(here.computer, here.key("memory/graph"), { MemoryChanges.pages(it, null) }) { here.api.memory().graph() }
    val found = graph.value ?: return
    val titles = remember(found) { found.pages.associate { it.path to it.title.ifBlank { it.path } } }
    val to = found.links.filter { it.from == path }.map { it.to }.distinct().filter { it != path && it in titles }
    val from = found.links.filter { it.to == path }.map { it.from }.distinct().filter { it != path && it in titles }
    for ((words, pages) in listOf("This page links to" to to, "Links to this page" to from)) {
        if (pages.isEmpty()) continue
        Part(words)
        pages.forEach { page -> DeskRow(AnnotatedString(titles.getValue(page)), { here.go(MemoryPageRoute(page)) }, Modifier.wider(10.dp), line = false) }
    }
}
