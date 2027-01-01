package app.zerohead.mobile.screens.work

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.HoldRestart
import app.zerohead.mobile.desktop.OpenRow
import app.zerohead.mobile.desktop.Tiles
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.taskStatus
import app.zerohead.mobile.model.LensPart
import app.zerohead.mobile.model.SavedLens
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

private val sectionOptions = listOf(
    Option("filtered_tasks", "Recent tasks"), Option("team_budget_summary", "Team budgets"),
    Option("agent_roster", "Agent roster"), Option("routine_schedule", "Routine schedule"),
    Option("spend_comparison", "Agent spend"),
)

private val statuses = listOf(
    Option("backlog", "Backlog"), Option("todo", "To do"), Option("in_progress", "In progress"),
    Option("in_review", "In review"), Option("blocked", "Blocked"), Option("done", "Done"), Option("cancelled", "Cancelled"),
)

@Composable
internal fun ViewsScreen(here: Here, id: String? = null) {
    val api = here.api.views
    val lenses = rememberLive(here.computer, here.key("lenses"), ViewChanges::list) { api.list() }
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val selected = lenses.value?.firstOrNull { it.id == id }
    val desk = Zh.desk
    Screen(here.onBack, "All views", wide = if (desk && !editing) Wide.LIST else Wide.WORDS) {
        live(lenses, "Loading views…") { list ->
            when {
                editing && (id == null || selected != null) -> item {
                    ViewEditor(here, selected, { editing = false }) { saved ->
                        lenses.refresh()
                        editing = false
                        if (id == null) here.go(ViewRoute(saved.id))
                    }
                }
                selected != null -> item {
                    ViewDetail(here, selected) {
                        PlainButton("Edit view", icon = Lucide.Pencil) { editing = true }
                        PlainButton("Delete view", icon = Lucide.Trash2) { deleting = true }
                    }
                    if (!desk) Actions {
                        PlainButton("Edit view") { editing = true }
                        PlainButton("Delete view") { deleting = true }
                    }
                }
                id != null -> item { Note("This view is unavailable.") }
                desk -> item {
                    TitleLine("Views", AnnotatedString("Save up to four sections together. Each view refreshes when you open it."), Modifier.padding(bottom = 18.dp)) {
                        if (list.size < 10) MainButton("New view", icon = Lucide.Plus) { editing = true }
                    }
                    for (lens in list) key(lens.id) {
                        OpenRow(
                            lens.title, AnnotatedString(lens.description.orEmpty()), { here.go(ViewRoute(lens.id)) }, face = { Icon(Lucide.PanelsTopLeft, size = 20.dp, color = Zh.colors.textSecondary) },
                            under = { Note(lens.sections.joinToString(" · ") { part -> sectionOptions.find { it.value == part.kind }?.label ?: part.kind }) },
                        )
                    }
                    if (list.size >= 10) Note("All 10 views are in use. Delete a view to make room.", Modifier.padding(top = 16.dp))
                }
                else -> {
                    item { Say("Views", "Save up to four sections together. Each view refreshes when you open it.") }
                    items(list, key = { it.id }) { lens ->
                        ListRow(lens.title, lens.description, { here.go(ViewRoute(lens.id)) }, noteLines = Int.MAX_VALUE, trailing = { Chevron() })
                    }
                    item {
                        if (list.size < 10) OutlineButton("New view") { editing = true }
                        else Note("All 10 views are in use. Delete a view to make room.")
                    }
                }
            }
        }
    }
    if (deleting && id != null) ConfirmSheet(
        "Delete this saved view?", "Its tasks and teams will stay in place.", "Confirm delete", { deleting = false }, calm = true,
    ) {
        api.delete(id)
        lenses.refresh()
        deleting = false
        here.back()
    }
}

@Composable
private fun ViewDetail(here: Here, lens: SavedLens, acts: @Composable () -> Unit) {
    val evaluated = rememberLive(here.computer, here.key("lenses/evaluate/${lens.id}/${lens.updatedAt}"), { false }) {
        here.api.views.evaluate(lens.id)
    }
    val desk = Zh.desk
    if (desk) Top(lens.title, lens.description, Modifier.padding(bottom = 20.dp)) {
        PlainButton("Refresh", icon = Lucide.RefreshCw) { evaluated.refresh() }
        acts()
    } else Say(lens.title, lens.description)
    Loaded(evaluated, "Loading view…") { sections ->
        val part: @Composable (Int) -> Unit = { at ->
            val section = sections[at]
            Part {
                section.title?.let { if (desk) QuietHead(it) else Label(it) }
                when (section.kind) {
                    "metric_table" -> {
                        if (desk) Table(section.columns, section.rows) else section.rows.forEach { row ->
                            Facts(section.columns.zip(row).map { (label, value) -> Fact(label, value) })
                        }
                        section.footnote?.let { Note(it) }
                    }
                    "entity_snapshot" -> section.refs.forEach { ref ->
                        val task = here.all.tasks.value.orEmpty().firstOrNull { it.id == ref.id }
                        val agent = here.all.agentList.firstOrNull { it.id == ref.id }
                        when (ref.kind) {
                            "task" -> if (task != null) Line(task.title, taskStatus(task.status), { here.go(TaskRoute(task.id)) }) else Note("Task unavailable.")
                            "agent" -> if (agent != null) Line(agent.name, capitalize(agent.status), { here.go(AgentRoute(agent.id)) }) else Note("Agent unavailable.")
                            "team" -> Text(here.all.teams.value.orEmpty().firstOrNull { it.id == ref.id }?.name ?: "Team unavailable.")
                            "routine" -> Line("Routine", null, { here.go(RoutineRoute(ref.id)) })
                            else -> Note(ref.kind)
                        }
                    }
                }
            }
        }
        if (desk) Tiles(sections.size, least = 420.dp, gap = 44.dp, tile = part) else for (at in sections.indices) part(at)
    }
    if (!desk) PlainButton("Refresh") { evaluated.refresh() }
}

/** One of a view's sections: a card on a phone, and open on the page in a window. */
@Composable
private fun Part(content: @Composable ColumnScope.() -> Unit) = if (Zh.desk) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), content = content) else Card(content = content)

@Composable
private fun Line(title: String, note: String?, open: () -> Unit) =
    if (Zh.desk) OpenRow(title, AnnotatedString(note.orEmpty()), open) else ListRow(title, note, open)

/** The first column is what a row is about, and the others are its numbers. */
@Composable
private fun Table(columns: List<String>, rows: List<List<String>>) = Column(Modifier.fillMaxWidth()) {
    @Composable
    fun Line(cells: List<String>, head: Boolean) = Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp)) {
        cells.forEachIndexed { at, cell ->
            Text(cell, Modifier.weight(if (at == 0) 1.5f else 1f), Zh.type.small, if (head) Zh.colors.textMuted else Zh.colors.text, if (at == 0) TextAlign.Start else TextAlign.End)
        }
    }
    Line(columns, head = true)
    for (row in rows) {
        Hairline()
        Line(row, head = false)
    }
}

@Composable
private fun ViewEditor(here: Here, lens: SavedLens?, cancel: () -> Unit, saved: (SavedLens) -> Unit) {
    var title by rememberSaveable { mutableStateOf(lens?.title.orEmpty()) }
    var description by rememberSaveable { mutableStateOf(lens?.description.orEmpty()) }
    var sections by remember { mutableStateOf(lens?.sections?.takeIf { it.isNotEmpty() } ?: listOf(LensPart("filtered_tasks"))) }
    val work = rememberWork()
    HoldRestart { title != lens?.title.orEmpty() || description != lens?.description.orEmpty() || (lens?.sections?.isNotEmpty() == true && sections != lens.sections) }
    Say(if (lens == null) "New view" else "Edit view")
    Field("Title") { Input(title, { title = it }, "Title", enabled = !work.busy) }
    Field("Description (optional)") { Input(description, { description = it }, "Description (optional)", enabled = !work.busy) }
    sections.forEachIndexed { index, section ->
        val set: (LensPart) -> Unit = { next -> sections = sections.mapIndexed { i, part -> if (i == index) next else part } }
        Card {
            Label("Section ${index + 1}")
            Field("Show") {
                Select("Show", sectionOptions, section.kind, { set(LensPart(it)) }, enabled = !work.busy)
            }
            ViewSectionFields(here, section, !work.busy, set)
            if (sections.size > 1) Actions {
                if (index > 0) PlainButton("Move up", enabled = !work.busy) {
                    sections = sections.toMutableList().apply { add(index - 1, removeAt(index)) }
                }
                PlainButton("Remove section", enabled = !work.busy) { sections = sections.filterIndexed { i, _ -> i != index } }
            }
        }
    }
    Trouble(here.all.teams.error)
    if (sections.size < 4) PlainButton("Add section", enabled = !work.busy) { sections = sections + LensPart("agent_roster") }
    Trouble(work.error)
    Actions {
        PlainButton("Cancel", enabled = !work.busy, onClick = cancel)
        MainButton("Save view", enabled = !work.busy && title.isNotBlank() && sections.all { it.limit in 1..8 && it.days in 1..365 }) {
            work.run { saved(here.api.views.save(lens?.id, title, description, sections)) }
        }
    }
}

@Composable
private fun ViewSectionFields(here: Here, part: LensPart, enabled: Boolean, set: (LensPart) -> Unit) {
    val teams = here.all.teams.value.orEmpty().associate { it.id to it.name }
    when (part.kind) {
        "filtered_tasks" -> {
            val assigned = part.teamId.orEmpty()
            val choices = listOf(Option("", "All tasks")) + teams.map { Option(it.key, it.value) } +
                listOfNotNull(part.teamId?.takeUnless(teams::containsKey)?.let { Option(it, "Unavailable team") })
            Field("Assigned team") { Select("Assigned team", choices, assigned, { set(part.copy(teamId = it.ifBlank { null })) }, enabled = enabled) }
            Field("Task limit", hint = "1 to 8") {
                Input(part.limit.takeIf { it != 0 }?.toString().orEmpty(), { set(part.copy(limit = it.toIntOrNull() ?: 0)) }, "Task limit", enabled = enabled)
            }
            Note("Status · leave blank for all")
            statuses.forEach { status ->
                Check(status.label, status.value in part.status, {
                    set(part.copy(status = if (it) part.status + status.value else part.status - status.value))
                }, enabled = enabled)
            }
        }
        "team_budget_summary" -> {
            val ids = part.teamIds.orEmpty()
            Note("Choose up to 20 teams. Leave blank for the first 20 by name.")
            (teams + ids.filterNot(teams::containsKey).associateWith { "Unavailable team" }).forEach { (id, name) ->
                Check(name, id in ids, {
                    set(part.copy(teamIds = (if (it) ids + id else ids - id).takeIf { next -> next.isNotEmpty() }))
                }, enabled = enabled && (ids.size < 20 || id in ids))
            }
        }
        "agent_roster" -> Field("Agents") {
            val choices = listOf("all", "active", "paused", "held").map { Option(it, it.replaceFirstChar { c -> c.uppercase() }) }
            Select("Agents", choices, part.filter, { set(part.copy(filter = it)) }, enabled = enabled)
        }
        "routine_schedule" -> Check("Include paused routines", part.includePaused, { set(part.copy(includePaused = it)) }, enabled = enabled)
        "spend_comparison" -> Field("Days per period", hint = "1 to 365") {
            Input(part.days.takeIf { it != 0 }?.toString().orEmpty(), { set(part.copy(days = it.toIntOrNull() ?: 0)) }, "Days per period", enabled = enabled)
        }
        else -> Note(part.kind)
    }
}
