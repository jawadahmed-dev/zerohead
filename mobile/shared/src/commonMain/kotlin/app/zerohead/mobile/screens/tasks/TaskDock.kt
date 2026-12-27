package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.NewTask
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.data.words
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.teamPath
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.Team
import app.zerohead.mobile.parts.Beside
import app.zerohead.mobile.parts.Dock
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.QuietButton
import app.zerohead.mobile.parts.Select
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.WriteBox
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.search.OperatorRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import app.zerohead.mobile.shared.AddFilesButton
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shared.PickedFiles
import app.zerohead.mobile.shared.rememberFiles

/** Who gets a new task. [key] is an agent's ID, `team:` and a team's, [PERSONAL], or empty for nobody. */
class Assignee private constructor(val key: String) {
    val agent: String? get() = key.takeIf { it.isNotEmpty() && it != PERSONAL && !it.startsWith(TEAM) }
    val team: String? get() = key.takeIf { it.startsWith(TEAM) }?.removePrefix(TEAM)

    /** Without [project] the agent's own default holds. */
    fun give(task: NewTask, project: String? = null, chosen: Boolean = false) = task.copy(
        agent = agent, team = team, personal = key == PERSONAL || task.personal, project = project, inheritProject = !chosen,
    )

    companion object {
        const val PERSONAL = "personal"
        private const val TEAM = "team:"

        fun of(key: String) = Assignee(key)

        fun options(agents: List<Agent>, teams: List<Team>): List<Option<String>> =
            listOf(Option("", "Unassigned"), Option(PERSONAL, "Me (Personal todo)")) +
                agents.map { Option(it.id, it.name, group = "Agents") } + teams.map { Option(TEAM + it.id, teamPath(it, teams), group = "Teams") }
    }
}

/**
 * The box that gives a task away in one line, under Home, Tasks and an agent's page (`TaskDockComposer`).
 * With [fixed] everything goes to that agent and nobody is chosen. [plans]: also the way to the operator.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TaskDock(here: Here, fixed: Agent? = null, plans: Boolean = false, preferred: String? = null) {
    val all = here.all
    val files = rememberFiles(here, "new-task-dock/${fixed?.id.orEmpty()}")
    var draft by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    // Null: not chosen, so the agent's own default holds. Empty: none.
    var project by rememberSaveable { mutableStateOf<String?>(null) }
    var made by remember { mutableStateOf<Task?>(null) }
    var details by rememberSaveable { mutableStateOf(false) }
    val work = rememberWork { it.words("Could not create task.") }
    val options = Assignee.options(all.agentList, all.teams.value.orEmpty())
    val target = fixed?.id ?: picked?.takeIf { key -> options.any { it.value == key } }
        ?: preferred
        ?: all.agentList.filter { it.status == "active" }.singleOrNull()?.id.orEmpty()
    val agent = all.agentList.firstOrNull { it.id == target }
    val projects = agent?.projectIds.orEmpty().mapNotNull { id -> all.projects.value?.firstOrNull { it.id == id } }

    Dock {
        val chooses = fixed == null || projects.isNotEmpty()
        if (chooses || plans) Beside(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp)) {
            if (chooses) FlowRow(Modifier, Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                if (fixed == null) {
                    Select("Assign task to", options, target, {
                        picked = it
                        project = null
                        made = null
                    }, enabled = !work.busy, compact = true)
                }
                if (projects.isNotEmpty()) {
                    Select(
                        "Project", listOf(Option("", "No project")) + projects.map { Option(it.id, it.name) }, project ?: agent?.defaultProjectId.orEmpty(), { project = it },
                        enabled = !work.busy, compact = true,
                    )
                }
            }
            if (plans) QuietButton("Ask / Plan", icon = Lucide.Compass) { here.go(OperatorRoute(draft.trim())) }
        }
        Trouble(work.error, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp))
        made?.let { task ->
            Beside(Modifier.padding(horizontal = 4.dp)) {
                Note(madeWords(task, all.nameOf(task.assigneeAgentId), all.teams.value.orEmpty()), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Zh.colors.textSecondary)
                TextLink("Open") { here.go(TaskRoute(task.id)) }
            }
        }
        PickedFiles(files)
        WriteBox(
            draft, {
                draft = it
                made = null
                work.error = null
            },
            if (fixed != null) "New task for ${fixed.name}" else "New task",
            if (target == Assignee.PERSONAL) "Add a personal todo" else if (fixed != null) "Write a task for ${fixed.name}" else "Write a task for your company",
            if (fixed != null) "Send task to ${fixed.name}" else "Send task",
            busy = work.busy || files.busy, enterSends = true,
            actions = {
                AddFilesButton(files, enabled = !work.busy)
                DictateButton(here, enabled = !work.busy) { draft = listOf(draft, it).filter(String::isNotBlank).joinToString(" ") }
                IconButton(Lucide.SlidersHorizontal, "Add details", enabled = !work.busy, color = Zh.colors.textSecondary) { details = true }
            },
        ) {
            work.run {
                made = here.api.tasks.create(Assignee.of(target).give(NewTask(draft.trim(), files = files.ids), project?.ifEmpty { null }, chosen = project != null))
                files.clear()
                draft = ""
                all.tasks.refresh()
            }
        }
    }
    if (details) TaskCreateForm(here, draft.trim(), target, null, project, files, { details = false }) {
        made = it
        draft = ""
        details = false
    }
}

private fun madeWords(task: Task, agent: String, teams: List<Team>): String = when {
    task.kind == "personal" -> "Personal todo #${task.number} created."
    task.assigneeAgentId != null -> "Task #${task.number} given to $agent."
    task.assigneeTeamId != null -> "Task #${task.number} given to ${teams.firstOrNull { it.id == task.assigneeTeamId }?.let { teamPath(it, teams) } ?: "the team"}."
    else -> "Task #${task.number} created (unassigned)."
}
