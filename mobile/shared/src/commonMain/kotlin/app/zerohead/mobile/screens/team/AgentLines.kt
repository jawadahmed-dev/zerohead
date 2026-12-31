package app.zerohead.mobile.screens.team

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.AgentBotFile
import app.zerohead.mobile.model.AgentBotFiles
import app.zerohead.mobile.model.Budget
import app.zerohead.mobile.model.WorkSettings
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shared.ModelChoice
import app.zerohead.mobile.shared.ModelRow
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.*

internal fun agentPatch(key: String, value: JsonElement): JsonObject = buildJsonObject { put(key, value) }
internal fun agentPatch(key: String, value: String): JsonObject = agentPatch(key, JsonPrimitive(value))
private fun switchWord(on: Boolean) = if (on) "On" else "Off"
private fun companyWord(on: Boolean?, company: Boolean) = on?.let(::switchWord) ?: "Company setting (${switchWord(company)})"
private fun JsonObject.with(key: String, value: JsonElement?) = buildJsonObject {
    this@with.forEach { (name, saved) -> if (name != key) put(name, saved) }
    if (value != null) put(key, value)
}

private data class AgentLineField(
    val key: String,
    val label: String,
    val value: String,
    val shown: String = value,
    val hint: String? = null,
    val readOnly: Boolean = false,
    val options: List<Option<String>>? = null,
    val rows: Int = 1,
    val check: (String) -> String? = { null },
    val encode: (String) -> JsonElement = { JsonPrimitive(it) },
)

private fun heartbeat(value: Int?): String = when {
    value == null || value <= 0 -> "On wake only"
    value == 3600 -> "Every hour"
    value % 3600 == 0 -> "Every ${value / 3600}h"
    value % 60 == 0 -> "Every ${value / 60}m"
    else -> "Every ${value}s"
}

private fun selectLine(
    key: String, label: String, value: String, options: List<Option<String>>, hint: String? = null, readOnly: Boolean = false,
    encode: (String) -> JsonElement = { if (it.isEmpty()) JsonNull else JsonPrimitive(it) },
) = AgentLineField(key, label, value, options.find { it.value == value }?.label ?: value, hint, readOnly, options, encode = encode)

private fun triLine(key: String, label: String, override: Boolean?, company: Boolean, hint: String, readOnly: Boolean = false) =
    selectLine(key, label, override?.let { if (it) "on" else "off" }.orEmpty(),
        listOf(Option("", companyWord(null, company)), Option("on", "On"), Option("off", "Off")), hint, readOnly) {
        if (it.isEmpty()) JsonNull else JsonPrimitive(it == "on")
    }

private fun onOffLine(key: String, label: String, value: Boolean, hint: String, readOnly: Boolean = false) =
    selectLine(key, label, if (value) "on" else "off", listOf(Option("on", "On"), Option("off", "Off")), hint, readOnly) {
        JsonPrimitive(it == "on")
    }

@Composable
internal fun AgentLines(
    here: Here, agent: Agent, defaults: WorkSettings?, files: AgentBotFiles?,
    readOnly: Boolean, budget: Budget?, editBudget: () -> Unit, refreshFiles: () -> Unit, saved: (Agent) -> Unit,
    /** What stands there while it has no instructions. */ none: String = "No instructions yet.",
) {
    var editing by remember(agent.id) { mutableStateOf<String?>(null) }
    val work = rememberWork { agentRefusal(it.words()) }
    val config = (agent.adapterConfig as? JsonObject) ?: JsonObject(emptyMap())
    val tool = toolSpecs[agent.adapter]
    val teams = here.all.teams.value.orEmpty()
    val agents = here.all.agentList
    val below = agentSubtree(agents, agent.id)
    val managers = agents.filter { it.id !in below && !it.independent }
    val team = teams.find { it.id == agent.teamId }
    val manager = agent.reportsTo?.let(here.all::nameOf)
    val reports = if (team == null) null else "Reports to ${manager ?: "you"}, through ${team.name}"
    val canWorkAlone = team == null && agent.reportsTo == null && below.size == 1 && teams.none { it.parentAgentId == agent.id }
    val notesFile = files?.files?.find { it.path == NOTES_FILE }
    val soul = files?.files?.find { it.path == SOUL_FILE }
    val lines = buildList {
        add(AgentLineField("name", "Name", agent.name, check = { if (it.isBlank()) "Name is required." else null }))
        add(AgentLineField("title", "What it does", agent.title, agent.title.trim().ifEmpty { "Not said" }, check = {
            when {
                it.isBlank() -> "Say what it does in a few words."
                it.length > 200 -> "Title must be at most 200 characters."
                else -> null
            }
        }))
        add(selectLine("reports_to", "Reports to", agent.reportsTo.orEmpty(),
            listOf(Option("", "You")) + managers.map { Option(it.id, it.name) }, "Who this agent reports to.", team != null || agent.independent)
            .let { if (reports == null) it else it.copy(shown = reports) })
        if (!agent.independent) {
            add(selectLine("team_id", "Team", agent.teamId.orEmpty(), listOf(Option("", "No team")) +
                teams.filter { agentAboveTeam(it.id, teams) !in below }.map { Option(it.id, teamPath(it, teams)) }, "Joining a team changes who this agent reports to."))
        }
        add(AgentLineField("project_ids", "Projects", "", agent.projectIds.joinToString(", ") { id ->
            (here.all.projects.value.orEmpty().find { it.id == id }?.name ?: id) +
                if (id == agent.defaultProjectId) " (default)" else ""
        }.ifEmpty { "None" }))
        add(onOffLine("independent", "Works on its own", agent.independent,
            "Its own memory, outside the team. It can work on its own when it has no manager, team or direct reports.", !canWorkAlone && !agent.independent))
        if (agent.independent && files != null) add(onOffLine("company_read", "Reads company memory", files.companyRead,
            "It can read company memory while working on its own."))
        add(AgentLineField("heartbeat_interval_s", "Wakes", agent.heartbeatInterval?.toString().orEmpty(), heartbeat(agent.heartbeatInterval),
            "Seconds between wake-ups. Leave blank to run only when woken by a task or comment.",
            check = { if (it.isNotBlank() && (it.toIntOrNull() ?: 0) <= 0) "Wakes takes a positive whole number of seconds." else null },
            encode = { it.toIntOrNull()?.let(::JsonPrimitive) ?: JsonNull }))
        add(selectLine("trust", "Memory trust", agent.trust.ifBlank { "trusted" },
            listOf(Option("trusted", "Writes pages directly"), Option("low", "Pages wait for your review")),
            "How this agent writes to memory."))
        add(triLine("can_edit_own_instructions", "Can change its own instructions", agent.canEditOwnInstructions,
            defaults?.agentsCanEditOwnInstructions ?: false, "Whether it may change its own instructions after its introduction."))
        if (defaults?.granularConnectorAccess == true) add(triLine("use_all_connectors", "Uses every connector", agent.useAllConnectors,
            defaults.agentsUseAllConnectors, "Whether this agent may use every enabled connector."))
        val fullBlocked = agent.independent || agent.trust == "low"
        if (!agent.independent) {
            add(triLine("full_subagent_control", "Has full control of its sub-agents", agent.fullSubagentControl,
                defaults?.agentsFullSubagentControl ?: false, "It can manage runs, budgets, connector grants and settings for agents below it in the team.", fullBlocked)
                .let { if (fullBlocked) it.copy(shown = "Unavailable for low-trust agents") else it })
        }
        add(selectLine("workspace_mode", "Workspace mode", agent.workspaceMode.orEmpty(),
            listOf(Option("", "Follow project setting"), Option("worktree", "Per-task git worktree"), Option("in_place", "In place (shared folder)")),
            "Overrides the project's workspace mode when this agent runs on a git project."))
        add(onOffLine("browser_enabled", "Managed browser", agent.browserEnabled,
            "Allow this agent to use the governed browser tools in this company's isolated browser profile."))
    }
    val instructions = AgentLineField("instructions", "Instructions", agent.instructions, agent.instructions.ifEmpty { none },
        "What this agent reads before it works.", rows = 6)
    val notes = notesFile?.let {
        AgentLineField("notes", "Notes", it.approved, it.approved.ifEmpty { "No notes yet. ${agent.name} writes here what it should not forget, and so can you." }, rows = 6)
    }
    fun select(key: String) { editing = key }
    Label("Instructions")
    EditableAgentRow(instructions.label, instructions.shown, !readOnly) { select(instructions.key) }
    soul?.let { FileNotes(it, agent) }
    if (notes != null) {
        Label("Notes")
        Note("What ${agent.name} must always remember, such as how you like things. It reads the first 4,000 characters in every run, and the rest when it needs them.")
        EditableAgentRow(notes.label, notes.shown, !readOnly && notesFile.state != "unavailable") { select(notes.key) }
        FileNotes(notesFile, agent)
    }
    Label("Settings")
    if (!readOnly) Note("Press a line to change it.")
    Hairline()
    for (line in lines) EditableAgentRow(line.label, line.shown, !readOnly && !line.readOnly) { select(line.key) }
    val spend = agentSpendWords(here, agent.id, budget)
    EditableAgentRow("Budget", spend, !readOnly) { editBudget() }
    Label("How it runs")
    Hairline()
    EditableAgentRow("Runs on", toolName(agent.adapter, here.all.tools.value), !readOnly) { select("adapter") }
    val openRouter = openRouterModel(agent)
    if (agent.adapter in listOf("pi", "opencode")) EditableAgentRow("Use OpenRouter", openRouter ?: "Off", !readOnly) { select("openrouter") }
    val toolLines = shownToolSettings(agent.adapter, config)
    for (field in toolLines) {
        val value = config.setting(field.key)
        val shown = when (field.input) {
            "checkbox" -> switchWord((config[field.key] as? JsonPrimitive)?.booleanOrNull ?: field.defaultValue)
            "ticks" -> splitTicks(value).joinToString(", ").ifEmpty { "None" }
            else -> if (value.isEmpty()) field.defaultLabel else if (field.key == "permission") field.options[value] ?: value else value
        }
        val label = when (field.key) {
            "effort" -> effortLabels[shown] ?: shown
            "model" -> fallbackModels(agent.adapter).find { it.id == value }?.label ?: shown
            else -> shown
        }
        EditableAgentRow(field.label, label, !readOnly && !work.busy) { select("config/${field.key}") }
    }
    tool?.secrets?.let { spec ->
        val names = (config[spec.key] as? JsonObject)?.keys.orEmpty()
        EditableAgentRow(spec.label, names.joinToString("\n") { "$it set" }.ifEmpty { "None" }, !readOnly) { select("secrets") }
    }
    if (!readOnly) Trouble(work.error)
    if (canAskFirst(agent.adapter)) here.all.tools.value?.find { it.harness == agent.adapter }?.notes?.forEach { Note(it) }
    if (tool == null) {
        Note("${adapterLabel(agent.adapter)} is not available yet, so this agent cannot run. Choose something else for it to run on to give it settings.")
        listOf("command", "model").forEach { key -> if (config.setting(key).isNotEmpty()) Facts(listOf(Fact(capitalize(key), config.setting(key)))) }
    }
    var about by remember(agent.id) { mutableStateOf(false) }
    if (tool?.notes.orEmpty().isNotEmpty()) {
        PlainButton("How ${adapterLabel(agent.adapter)} runs") { about = !about }
        if (about) tool?.notes?.forEach { Note(it) }
    }
    val close = { editing = null }
    val save: suspend (JsonObject) -> Unit = { patch -> saved(here.api.agents.update(agent.id, patch)) }
    when (val field = editing) {
        "adapter" -> AgentAdapterSheet(here, agent, close, save)
        "openrouter" -> AgentOpenRouterSheet(here, agent, config, close, save)
        "project_ids" -> AgentProjectsSheet(here, agent, close, save)
        "secrets" -> tool?.secrets?.let { SecretListEditor(here, agent, it, config, close, save) }
        "config/model", "config/effort" -> ModelEditSheet(here, agent, config, close, save)
        else -> if (field != null) {
            if (field.startsWith("config/")) {
                toolLines.find { it.key == field.substringAfter('/') }?.let { ToolSettingSheet(agent, config, it, close, save) }
            } else {
                val line = (lines + listOfNotNull(instructions, notes)).find { it.key == field }
                if (line != null) AgentFieldSheet(here, line, close) { value ->
                    when (field) {
                        "notes" -> { here.api.agents.saveNotes(agent.id, notesFile?.approved.orEmpty(), value); refreshFiles() }
                        "company_read" -> if (files != null) {
                            here.api.agents.fileAccess(agent.id, files.revision, value == "on")
                            refreshFiles()
                        }
                        else -> save(agentPatch(field, line.encode(value)))
                    }
                }
            }
        }
    }
}

@Composable
internal fun EditableAgentRow(label: String, value: String, enabled: Boolean, onClick: () -> Unit) {
    EditRow(label, value, onClick.takeIf { enabled })
}

@Composable
private fun AgentFieldSheet(here: Here, field: AgentLineField, close: () -> Unit, save: suspend (String) -> Unit) {
    val base = remember(field.key) { field.value }
    var value by remember(field.key) { mutableStateOf(base) }
    var error by remember(field.key) { mutableStateOf<String?>(null) }
    val work = rememberWork { agentRefusal(it.words()) }
    Sheet(field.label, close, busy = work.busy, error = error ?: work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = close) },
        main = {
            MainButton("Save", enabled = !work.busy) {
                val clean = if (field.rows > 1) value else value.trim()
                error = if (field.value != base) "This line changed in the meantime. Look at it again." else field.check(clean)
                if (error == null) {
                    if (field.value == clean) close() else work.run { save(clean); close() }
                }
            }
        },
    ) {
        val options = field.options
        if (options != null) PickRow(field.label, options, value, { value = it }, hint = field.hint, enabled = !work.busy)
        else Field(field.label, hint = field.hint, action = if (field.rows == 1) null else { { DictateButton(here, !work.busy) { value += it } } }) {
            Input(value, { value = it }, field.label, enabled = !work.busy, rows = field.rows,
                options = if (field.key == "heartbeat_interval_s") KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default)
        }
    }
}

@Composable
private fun ToolSettingSheet(agent: Agent, config: JsonObject, field: ToolSetting, close: () -> Unit, save: suspend (JsonObject) -> Unit) {
    val initial = config.setting(field.key)
    val work = rememberWork { agentRefusal(it.words()) }
    var value by remember { mutableStateOf(initial) }
    var checked by remember { mutableStateOf((config[field.key] as? JsonPrimitive)?.booleanOrNull ?: field.defaultValue) }
    var mode by remember { mutableStateOf(if (initial.isNotEmpty() && initial !in field.options && field.input == "choice") OTHER_TOOL_CHOICE else initial) }
    var ticks by remember { mutableStateOf(splitTicks(initial)) }
    var rule by remember { mutableStateOf("") }
    var addRule by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun update() {
        val text = when (field.input) {
            "ticks" -> (ticks + if (addRule) splitTicks(rule) else emptyList()).distinct().joinToString(field.separator)
            else -> value.trim()
        }
        problem = when {
            field.input == "ticks" && addRule -> ruleProblem(rule)
            field.input == "choice" && mode == OTHER_TOOL_CHOICE && text.isEmpty() -> field.otherEmpty
            else -> null
        } ?: if (field.input == "checkbox") null else toolSettingProblem(agent.adapter, field, text, config)
        if (problem == null) {
            val next = if (field.input == "checkbox") {
                JsonPrimitive(checked).takeIf { checked != field.defaultValue }
            } else text.takeIf(String::isNotEmpty)?.let(::JsonPrimitive)
            val kept = savedToolSettings(agent.adapter, config)
            if (kept[field.key] == next) close() else work.run {
                save(agentPatch("adapter_config", kept.with(field.key, next)))
                close()
            }
        }
    }
    Sheet(field.label, close, busy = work.busy, error = problem ?: work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = close) },
        main = { MainButton("Save", enabled = !work.busy, onClick = { update() }) },
    ) {
        Note(field.hint)
        when (field.input) {
            "checkbox" -> Switch(field.label, checked, { checked = it }, enabled = !work.busy)
            "select", "choice" -> {
                val options = listOf(Option("", field.defaultLabel)) + field.options.keys.filter {
                    toolSettingProblem(agent.adapter, field, it, config) == null
                }.map { Option(it, if (field.key in listOf("effort", "thinking")) effortLabels[it] ?: it else it) }
                val custom = if (field.input == "choice") listOf(Option(OTHER_TOOL_CHOICE, field.other)) else emptyList()
                val savedOption = if (field.input == "select" && initial.isNotEmpty() && options.none { it.value == initial }) listOf(Option(initial, initial)) else emptyList()
                PickRow(field.label, options + savedOption + custom, mode, {
                    mode = it
                    if (it != OTHER_TOOL_CHOICE) value = it else if (value in field.options) value = ""
                }, enabled = !work.busy)
                if (mode == OTHER_TOOL_CHOICE) Field(field.otherLabel) {
                    Input(value, { value = it }, field.otherLabel, placeholder = field.placeholder, enabled = !work.busy)
                }
            }
            "ticks" -> {
                val options = field.options + splitTicks(initial).filter { it !in field.options }.associateWith { "" }
                options.forEach { (name, description) ->
                    Check(name, name in ticks, { ticks = if (it) ticks + name else ticks - name }, hint = description.takeIf(String::isNotBlank), enabled = !work.busy)
                }
                if (ticks.isEmpty()) Note(field.none)
                PlainButton(field.other, enabled = !work.busy) { addRule = true }
                if (addRule) Field(field.otherLabel) {
                    Input(rule, { rule = it }, field.otherLabel, placeholder = field.placeholder, mono = true, enabled = !work.busy)
                }
            }
            else -> Field(field.label) {
                Input(value, { value = it }, field.label, placeholder = field.placeholder, mono = field.mono, enabled = !work.busy)
            }
        }
    }
}

@Composable
private fun ModelEditSheet(here: Here, agent: Agent, config: JsonObject, close: () -> Unit, save: suspend (JsonObject) -> Unit) {
    val slug = openRouterModel(agent)
    val adapter = if (slug != null) "openrouter" else agent.adapter
    val stored = ModelChoice(slug ?: config.setting("model").ifBlank { null }, config.setting("effort").ifBlank { config.setting("thinking") }.ifBlank { null })
    val work = rememberWork { agentRefusal(it.words()) }
    var problem by remember { mutableStateOf<String?>(null) }
    val modelField = toolSpecs[agent.adapter]?.fields?.find { it.key == "model" }
    app.zerohead.mobile.shared.ModelSheet(here, adapter, stored, close, allowDefault = slug == null,
        saving = work.busy, saveProblem = problem ?: work.error,
    ) { choice ->
        problem = if (slug == null && modelField != null) toolSettingProblem(agent.adapter, modelField, choice.model.orEmpty(), config) else null
        if (problem == null) {
            val kept = savedToolSettings(agent.adapter, config)
            val updated = if (slug != null) openRouterConfig(agent.adapter, choice, kept) else kept
                .with("model", choice.model?.let(::JsonPrimitive)).with("effort", choice.effort?.let(::JsonPrimitive)).with("thinking", null)
            if (updated == kept) close() else work.run { save(agentPatch("adapter_config", updated)); close() }
        }
    }
}

@Composable
private fun AgentAdapterSheet(here: Here, agent: Agent, close: () -> Unit, save: suspend (JsonObject) -> Unit) {
    var kind by remember { mutableStateOf(agent.adapter) }
    var required by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val candidate = toolSpecs[kind]
    val requiredField = candidate?.fields?.find { it.required }?.takeIf { kind != agent.adapter }
    if (confirm) ConfirmSheet("Change what ${agent.name} runs on?",
        "Settings do not carry over. Changing ${agent.name} to ${adapterLabel(kind)} clears its command, model, environment and the other settings of ${adapterLabel(agent.adapter)}.",
        "Change to ${adapterLabel(kind)}", { confirm = false }, out = "Keep ${adapterLabel(agent.adapter)}") {
        save(buildJsonObject {
            put("adapter", kind)
            if (requiredField != null) put("adapter_config", agentPatch(requiredField.key, required.trim()))
        })
        close()
    } else Sheet("Runs on", close, error = problem,
        out = { PlainButton("Cancel", onClick = close) },
        main = {
            MainButton("Save") {
                problem = requiredField?.let { toolSettingProblem(kind, it, required, JsonObject(emptyMap())) }
                if (problem == null) {
                    if (kind == agent.adapter) close() else confirm = true
                }
            }
        },
    ) {
        PickRow("Runs on", (toolsToOffer(here.all.tools.value, agent.adapter) + agent.adapter).distinct().map { Option(it, toolName(it, here.all.tools.value)) }, kind, { kind = it; required = ""; problem = null })
        requiredField?.let { field ->
            Field(field.label, hint = field.hint) { Input(required, { required = it }, field.label, placeholder = field.placeholder, mono = true) }
        }
        if (kind != agent.adapter) Note("Settings do not carry over to another tool. Its own are set here once it is changed.")
        candidate?.summary?.let { Note(it) }
        here.all.tools.value?.find { it.harness == kind }?.notes?.forEach { Note(it) }
    }
}

@Composable
private fun AgentOpenRouterSheet(here: Here, agent: Agent, config: JsonObject, close: () -> Unit, save: suspend (JsonObject) -> Unit) {
    val slug = openRouterModel(agent)
    var enabled by remember { mutableStateOf(slug != null) }
    var model by remember { mutableStateOf(ModelChoice(slug, config.setting("effort").ifBlank { null })) }
    var problem by remember { mutableStateOf<String?>(null) }
    val work = rememberWork { agentRefusal(it.words()) }
    val status = rememberLive(here.computer, "openrouter", InstallChanges::openRouter) { here.computer.install.openRouter() }
    Sheet("Use OpenRouter", close, busy = work.busy, error = problem ?: work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = close) },
        main = {
            MainButton("Save", enabled = !work.busy) {
                problem = if (enabled) slugProblem(model.model.orEmpty().trim()) else null
                if (problem == null) {
                    val kept = savedToolSettings(agent.adapter, config)
                    val next = if (enabled) openRouterConfig(agent.adapter, model, kept)
                    else if (slug != null) kept.with("provider", null).with("model", null) else kept
                    if (next == kept) close() else work.run { save(agentPatch("adapter_config", next)); close() }
                }
            }
        },
    ) {
        Switch("Use OpenRouter", enabled, { enabled = it }, enabled = !work.busy)
        if (enabled) {
            ModelRow(here, "OpenRouter model", "openrouter", model, !work.busy) { model = it }
            if (status.value?.key?.set == false && !((config["env"] as? JsonObject)?.contains("OPENROUTER_API_KEY") ?: false)) {
                Note("No OpenRouter key is set, so this agent will wait.")
                TextLink("Add your OpenRouter key in Settings") { close(); here.go(SettingsRoute("tools")) }
            }
        }
    }
}

@Composable
private fun AgentProjectsSheet(here: Here, agent: Agent, close: () -> Unit, save: suspend (JsonObject) -> Unit) {
    val work = rememberWork()
    var selected by remember { mutableStateOf(agent.projectIds) }
    var preferred by remember { mutableStateOf(agent.defaultProjectId) }
    Sheet("Projects", close, busy = work.busy, error = work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = close) },
        main = {
            MainButton("Save", enabled = !work.busy) {
                val default = selected.singleOrNull() ?: preferred?.takeIf { it in selected }
                if (selected.toSet() == agent.projectIds.toSet() && default == agent.defaultProjectId) close()
                else work.run {
                    save(buildJsonObject {
                        put("project_ids", JsonArray(selected.map(::JsonPrimitive)))
                        put("default_project_id", default)
                    })
                    close()
                }
            }
        },
    ) {
        if (here.all.projects.value.orEmpty().isEmpty()) Note("No projects yet.")
        ProjectChoices(here, selected, preferred, !work.busy, { selected = it }, { preferred = it })
    }
}

/** Where the text is kept, and what to know about it. */
@Composable
private fun FileNotes(file: AgentBotFile, agent: Agent) {
    Note("${file.path} · ${fileStateWords(file, agent.name, agent.archivedAt != null)}")
    lookalikeWords(file)?.let { Note(it) }
    longWords(file.path, file.approved)?.let { Note(it) }
}
