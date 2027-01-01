package app.zerohead.mobile.screens.memory

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.Act
import app.zerohead.mobile.desktop.HoldRestart
import app.zerohead.mobile.desktop.PaneHead
import app.zerohead.mobile.desktop.apart
import app.zerohead.mobile.desktop.rememberUnsentForm
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.*
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

@Composable
internal fun SkillDetailScreen(here: Here, path: String, personal: Boolean, agent: String?) {
    val api = here.api.skills(personal, agent)
    val detail = rememberLive(here.computer, if (personal) "skills/personal/$path" else here.key("skills/$agent/$path"), SkillChanges::list) { api.get(path) }
    var editing by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf<MemoryChange?>(null) }
    var feedback by remember { mutableStateOf<SkillUse?>(null) }
    val work = rememberWork()
    val current = detail.value
    val writable = current?.summary?.readOnly == false && current.summary.scope !in listOf("external", "personal_external") && here.canWriteMemory(agent)
    val form = rememberUnsentForm(here, unsentSkill(personal, agent, path))
    val rawForm = rememberUnsentForm(here, "raw/${unsentSkill(personal, agent, path)}")
    // What was written here and not saved, from before another page or the end of the app.
    var left by remember(form, rawForm, editing) { mutableStateOf(if (form.waits()) "form" else if (rawForm.waits()) "raw" else "") }
    val back = here.onBack
    val desk = Zh.desk
    val beside = editing.isEmpty() || !writable
    Screen(if (desk && beside) null else back, "Skills") {
        if (desk && beside) item("head") {
            PaneHead(
                current?.summary?.name.orEmpty(), back, "Skills", current?.let { AnnotatedString("/${it.summary.slash.ifBlank { it.summary.slug }.trimStart('/')}") },
                listOf(Act("Delete skill", Lucide.Trash2) { deleting = true }).filter { writable && personal },
            )
        }
        live(detail, "Loading skill…", "skill") { skill ->
            item {
                if (editing == "form" && writable) {
                    Form {
                        SkillEditor(here, personal, agent, skill, { editing = "" }) {
                            editing = ""
                            detail.refresh()
                        }
                    }
                } else if (editing == "raw" && writable && !personal) {
                    var raw by rawForm.words("raw", skill.raw)
                    val revision = rawForm.from(skill.revision)
                    var note by rawForm.words("note")
                    Say(skill.summary.name)
                    Field("Raw Markdown (including frontmatter)") {
                        Input(raw, { raw = it }, "Raw Markdown (including frontmatter)", rows = 12, mono = true, enabled = !work.busy)
                    }
                    Field("Change note (optional)") { Input(note, { note = it }, "Change note (optional)", enabled = !work.busy) }
                    Actions {
                        PlainButton("Cancel", enabled = !work.busy) { rawForm.forget(); editing = "" }
                        MainButton("Save", enabled = !work.busy) {
                            work.run { here.api.memory(agent).write(path, raw, revision, note); rawForm.forget(); detail.refresh(); editing = "" }
                        }
                    }
                    Trouble(work.error)
                } else {
                    if (!desk) Say(skill.summary.name, path)
                    MemoryReadOnly(here, agent)
                    if (skill.summary.readOnly || skill.summary.scope == "personal_external")
                        Note("This skill is linked from ${skill.summary.sourceName ?: "a folder outside zerohead"} and can only be read here. Change the file on the computer, or make a copy you can edit.")
                    else if (!writable) Note("Read only")
                    if (personal && skill.summary.scope == "personal_external") OutlineButton("Copy to Personal", Modifier.apart(), enabled = !work.busy) {
                        work.run {
                            val copy = "skills/${skill.summary.slug}.md"
                            api.save(copy, skill.frontmatter, skill.body, "absent", "Copy ${skill.summary.name}")
                            here.go(SkillRoute(copy))
                        }
                    }
                    Trouble(work.error)
                    skill.summary.frontmatterError?.let { Alert("The top of the file has a mistake: $it") }
                    if (writable && left.isNotEmpty()) Raised(Modifier.padding(vertical = 10.dp)) {
                        Text("You changed this skill and did not save it.")
                        Actions {
                            OutlineButton("Go on writing") { editing = left }
                            PlainButton("Discard it") {
                                form.forget()
                                rawForm.forget()
                                left = ""
                            }
                        }
                    } else if (writable) Actions(Modifier.apart()) {
                        OutlineButton("Edit") { editing = "form" }
                        if (!personal) PlainButton("Raw Markdown") { editing = "raw" }
                        if (personal && !desk) PlainButton("Delete skill") { deleting = true }
                    }
                    skill.summary.description.takeIf { it.isNotBlank() }?.let { Text(it) }
                    skill.summary.whenToUse.takeIf { it.isNotBlank() }?.let { Label("When to use"); Text(it) }
                    if (!desk) Note("/${skill.summary.slash.ifBlank { skill.summary.slug }.trimStart('/')}")
                    if (skill.body.isNotBlank()) MarkdownText(skill.body, Modifier.apart(8.dp), reads = desk)
                    if (skill.frontmatter.triggers.isNotEmpty()) Note(skill.frontmatter.triggers.joinToString(", "))
                    if (skill.frontmatter.requiredConnectors.isNotEmpty()) {
                        Label("Required connectors")
                        Note(skill.frontmatter.requiredConnectors.joinToString(", "))
                    }
                    Label("Recent changes")
                    if (skill.changes.isEmpty()) Note("No changes yet.")
                    skill.changes.forEach { change ->
                        ListRow(change.message, "${change.authorName} · ${agoWords(change.changedAt, here.all.now)}", null)
                        if (writable) PlainButton("Undo ${change.message}") { restoring = change }
                    }
                    Label("Recent uses")
                    if (skill.uses.isEmpty()) Note("No uses yet.")
                    skill.uses.forEach { use ->
                        ListRow(here.all.nameOf(use.agentId), agoWords(use.createdAt, here.all.now), { here.go(RunRoute(use.runId)) })
                        if (!personal) PlainButton("Give feedback") { feedback = use }
                    }
                    Label("Feedback (${skill.summary.stats.up} positive · ${skill.summary.stats.down} negative)")
                    skill.feedback.forEach { entry -> ListRow(if (entry.rating == "up") "Helpful" else "Needs work", entry.note, { here.go(RunRoute(entry.runId)) }) }
                    if (desk) Note("Kept as $path", Modifier.padding(top = 14.dp))
                }
            }
        }
    }
    if (deleting && current != null && writable) ConfirmSheet("Delete personal skill?", current.summary.name, "Delete skill", { deleting = false }, calm = true) {
        api.delete(path, current.revision)
        deleting = false
        here.back()
    }
    restoring?.takeIf { writable }?.let { change ->
        ConfirmSheet("Undo this change?", change.message, "Undo", { restoring = null }, calm = true) {
            api.undo(change.id)
            detail.refresh()
            restoring = null
        }
    }
    feedback?.let { use ->
        var note by remember(use.id) { mutableStateOf("") }
        var rating by remember(use.id) { mutableStateOf("up") }
        val sending = rememberWork()
        Sheet("Give feedback", { feedback = null }, busy = sending.busy, error = sending.error,
            out = { PlainButton("Cancel", enabled = !sending.busy) { feedback = null } },
            main = { MainButton("Save feedback", enabled = !sending.busy) {
                sending.run { api.feedback(path, use.runId, rating, note); detail.refresh(); feedback = null }
            } },
        ) {
            Select("Rating", listOf(Option("up", "Helpful"), Option("down", "Needs work")), rating, { rating = it })
            Field("Note (optional)") { Input(note, { note = it }, "Note (optional)", rows = 3) }
        }
    }
}

private val skillSurfaces = listOf(Option("chat", "Chat"), Option("assistants", "Assistants"), Option("tasks", "Tasks"), Option("home_dock", "Home"), Option("bridge", "Chat bridge"))
private val skillEfforts = listOf("", "off", "minimal", "low", "medium", "high", "xhigh", "max", "ultra")

private fun skillSlugOf(text: String) = text.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

private fun splitSkillList(text: String) = text.split(',').map(String::trim).filter(String::isNotEmpty)

/** Under which name the words of its editor are kept until they are saved. A new skill has no [path]. */
private fun unsentSkill(personal: Boolean, agent: String?, path: String?) = "skill/${if (personal) "mine" else agent.orEmpty()}/${path ?: "new"}"

@Composable
internal fun SkillEditor(here: Here, personal: Boolean, agent: String?, skill: SkillDetail?, cancel: () -> Unit, saved: (String) -> Unit) {
    val original = skill?.frontmatter ?: SkillFrontmatter()
    val form = rememberUnsentForm(here, unsentSkill(personal, agent, skill?.summary?.path))
    val revision = form.from(skill?.revision ?: "absent")
    var name by form.words("name", original.name.orEmpty())
    var slug by form.words("slug")
    var description by form.words("description", original.description.orEmpty())
    var whenToUse by form.words("when", original.whenToUse.orEmpty())
    var triggers by form.words("triggers", original.triggers.joinToString(", "))
    var required by form.words("connectors", original.requiredConnectors.joinToString(", "))
    var slash by form.words("command", original.slash.orEmpty())
    var invocable by rememberSaveable { mutableStateOf(original.userInvocable ?: true) }
    var hint by form.words("hint", original.argumentHint.orEmpty())
    var model by form.words("model", original.defaultModel.orEmpty())
    var effort by rememberSaveable { mutableStateOf(original.defaultEffort.orEmpty()) }
    var instructions by form.words("instructions", skill?.body ?: "# New skill\n\n1. ")
    var note by form.words("note")
    var team by rememberSaveable { mutableStateOf("") }
    var teams by remember { mutableStateOf(original.appliesTo.teams.toSet()) }
    var people by remember { mutableStateOf(original.appliesTo.agents.toSet()) }
    var surfaces by remember { mutableStateOf(original.surfaces.toSet()) }
    var arguments by remember { mutableStateOf(original.arguments) }
    // The words are kept, and these are not.
    HoldRestart { arguments != original.arguments || teams != original.appliesTo.teams.toSet() || people != original.appliesTo.agents.toSet() || surfaces != original.surfaces.toSet() }
    val work = rememberWork()
    val api = here.api.skills(personal, agent)
    Say(if (skill == null) "New skill" else "Edit skill")
    Field("Name") { Input(name, { name = it }, "Name", enabled = !work.busy) }
    if (skill == null) Field("Slug (optional)") { Input(slug, { slug = it }, "Slug (optional)", enabled = !work.busy) }
    if (skill == null && !personal && agent == null) Field("Folder") {
        Select("Folder", listOf(Option("", "Company skills")) + here.all.teams.value.orEmpty().map { Option(it.id, it.name) }, team, { team = it }, enabled = !work.busy)
    }
    Field("Description", action = { DictateButton(here, !work.busy) { description += it } }) {
        Input(description, { description = it }, "Description", rows = 2, enabled = !work.busy)
    }
    Field("When to use") { Input(whenToUse, { whenToUse = it }, "When to use", rows = 2, enabled = !work.busy) }
    Field("Triggers (comma-separated)") { Input(triggers, { triggers = it }, "Triggers (comma-separated)", enabled = !work.busy) }
    Field("Required connectors (comma-separated)") { Input(required, { required = it }, "Required connectors (comma-separated)", enabled = !work.busy) }
    if (!personal) {
        Label("Applies to")
        val teamChoices = here.all.teams.value.orEmpty().associate { it.id to it.name }
        val agentChoices = here.all.agentList.associate { it.id to it.name }
        (teamChoices + teams.filterNot(teamChoices::containsKey).associateWith { "Unavailable team" }).forEach { (id, label) ->
            Check(label, id in teams, { teams = if (it) teams + id else teams - id }, enabled = !work.busy)
        }
        (agentChoices + people.filterNot(agentChoices::containsKey).associateWith { "Unavailable agent" }).forEach { (id, label) ->
            Check(label, id in people, { people = if (it) people + id else people - id }, enabled = !work.busy)
        }
    }
    Label("Slash command")
    Field("Command name") { Input(slash, { slash = it }, "Command name", enabled = !work.busy) }
    val command = slash.trim().removePrefix("/")
    val called = command.ifBlank { skill?.summary?.slug ?: skillSlugOf(slug.ifBlank { name }) }
    (slashProblem(command) ?: slashNote(called, personal, surfaces))?.let { Note(it) }
    Field("Argument hint") { Input(hint, { hint = it }, "Argument hint", enabled = !work.busy) }
    Check("Can be invoked by the owner", invocable, { invocable = it }, enabled = !work.busy)
    Label("Surfaces")
    (skillSurfaces + surfaces.filterNot { s -> skillSurfaces.any { it.value == s } }.map { Option(it, it) }).forEach { surface ->
        Check(surface.label, surface.value in surfaces, { surfaces = if (it) surfaces + surface.value else surfaces - surface.value }, enabled = !work.busy)
    }
    Label("Arguments")
    arguments.forEachIndexed { index, argument ->
        val set: (SkillArgument) -> Unit = { next -> arguments = arguments.mapIndexed { i, current -> if (i == index) next else current } }
        Card {
            Field("Argument name") { Input(argument.name, { set(argument.copy(name = it)) }, "Argument name", enabled = !work.busy) }
            Field("Argument description") { Input(argument.description.orEmpty(), { set(argument.copy(description = it)) }, "Argument description", enabled = !work.busy) }
            Field("Default value") { Input(argument.default.orEmpty(), { set(argument.copy(default = it.ifBlank { null })) }, "Default value", enabled = !work.busy) }
            Check("Required", argument.required, { set(argument.copy(required = it)) }, enabled = !work.busy)
            PlainButton("Remove argument", enabled = !work.busy) { arguments = arguments.filterIndexed { i, _ -> i != index } }
        }
    }
    PlainButton("Add argument", enabled = !work.busy) { arguments = arguments + SkillArgument("") }
    Field("Default model") { Input(model, { model = it }, "Default model", enabled = !work.busy) }
    Field("Default effort") {
        Select("Default effort", (skillEfforts + effort).distinct().map { Option(it, it.ifEmpty { "Use the current effort" }) }, effort, { effort = it }, enabled = !work.busy)
    }
    Field("Instructions", action = { DictateButton(here, !work.busy) { instructions += it } }) {
        Input(instructions, { instructions = it }, "Instructions", rows = 6, mono = true, enabled = !work.busy)
    }
    var trying by rememberSaveable { mutableStateOf(false) }
    PlainButton(if (trying) "Hide the preview" else "Preview /${called.ifBlank { "skill" }}") { trying = !trying }
    if (trying) {
        var sample by rememberSaveable { mutableStateOf("") }
        Field("Words after the command") { Input(sample, { sample = it }, "Words after the command") }
        Exact(skillPreview(instructions, sample, arguments.map { it.copy(name = it.name.trim()) }))
    }
    if (skill != null) Field("Change note (optional)") { Input(note, { note = it }, "Change note (optional)", enabled = !work.busy) }
    Trouble(work.error)
    Actions {
        PlainButton("Cancel", enabled = !work.busy) { form.forget(); cancel() }
        MainButton(if (skill == null) "Create skill" else "Save", enabled = !work.busy && slashProblem(command) == null && (name.isNotBlank() || slug.isNotBlank() || skill != null)) {
            work.run {
                val clean = skillSlugOf(slug.ifBlank { name })
                val directory = if (team.isNotEmpty() && !personal && agent == null) "teams/$team/skills" else "skills"
                val path = skill?.summary?.path ?: "$directory/${clean.ifBlank { "skill" }}.md"
                val fields = SkillFrontmatter(
                    name.trim().ifBlank { if (skill == null) clean.ifBlank { "skill" } else null },
                    description.trim().ifBlank { null }, whenToUse.trim().ifBlank { null },
                    splitSkillList(triggers), SkillAppliesTo(teams.toList(), people.toList()), splitSkillList(required),
                    slash.trim().removePrefix("/").ifBlank { null }, invocable, hint.trim().ifBlank { null },
                    arguments.map { it.copy(name = it.name.trim()) }.filter { it.name.isNotEmpty() },
                    surfaces.toList(), model.trim().ifBlank { null }, effort.ifBlank { null },
                )
                api.save(path, fields, instructions, revision, note.ifBlank { if (skill == null) "Create skill $clean" else "Update $path" })
                form.forget()
                saved(path)
            }
        }
    }
}
