package app.zerohead.mobile.screens.work

import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import app.zerohead.mobile.data.*
import app.zerohead.mobile.model.LensPart
import app.zerohead.mobile.model.SavedLens
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.shell.Here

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
    Screen(here.onBack, "All views") {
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
                    ViewDetail(here, selected)
                    Actions {
                        PlainButton("Edit view") { editing = true }
                        PlainButton("Delete view") { deleting = true }
                    }
                }
                id != null -> item { Note("This view is unavailable.") }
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
private fun ViewDetail(here: Here, lens: SavedLens) {
    val evaluated = rememberLive(here.computer, here.key("lenses/evaluate/${lens.id}/${lens.updatedAt}"), { false }) {
        here.api.views.evaluate(lens.id)
    }
    Say(lens.title, lens.description)
    Loaded(evaluated, "Loading view…") { sections ->
        sections.forEach { section ->
            Card {
                section.title?.let { Label(it) }
                when (section.kind) {
                    "metric_table" -> {
                        section.rows.forEach { row ->
                            Facts(section.columns.zip(row).map { (label, value) -> Fact(label, value) })
                        }
                        section.footnote?.let { Note(it) }
                    }
                    "entity_snapshot" -> section.refs.forEach { ref ->
                        val task = here.all.tasks.value.orEmpty().firstOrNull { it.id == ref.id }
                        val agent = here.all.agentList.firstOrNull { it.id == ref.id }
                        when (ref.kind) {
                            "task" -> if (task != null) ListRow(task.title, task.status, { here.go(TaskRoute(task.id)) }) else Note("Task unavailable.")
                            "agent" -> if (agent != null) ListRow(agent.name, agent.status, { here.go(AgentRoute(agent.id)) }) else Note("Agent unavailable.")
                            "team" -> Text(here.all.teams.value.orEmpty().firstOrNull { it.id == ref.id }?.name ?: "Team unavailable.")
                            "routine" -> ListRow("Routine", null, { here.go(RoutineRoute(ref.id)) })
                            else -> Note(ref.kind)
                        }
                    }
                }
            }
        }
    }
    PlainButton("Refresh") { evaluated.refresh() }
}

@Composable
private fun ViewEditor(here: Here, lens: SavedLens?, cancel: () -> Unit, saved: (SavedLens) -> Unit) {
    var title by rememberSaveable { mutableStateOf(lens?.title.orEmpty()) }
    var description by rememberSaveable { mutableStateOf(lens?.description.orEmpty()) }
    var sections by remember { mutableStateOf(lens?.sections?.takeIf { it.isNotEmpty() } ?: listOf(LensPart("filtered_tasks"))) }
    val work = rememberWork()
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
