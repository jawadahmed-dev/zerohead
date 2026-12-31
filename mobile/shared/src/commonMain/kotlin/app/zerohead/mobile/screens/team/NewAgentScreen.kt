package app.zerohead.mobile.screens.team

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.*
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shared.ModelChoice
import app.zerohead.mobile.shared.ModelRow
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.*

@Composable
fun NewAgentScreen(here: Here) {
    val work = rememberWork()
    val tools = here.all.tools
    val connected = tools.value.orEmpty().filter { it.state == "connected" && it.harness in toolSpecs && it.harness !in listOf("http", "process") }
    val managers = here.all.inOrder.filterNot(Agent::independent)
    val routers = connected.filter { it.harness == "pi" || it.harness == "opencode" }
    val routerKey = rememberLive(here.computer, "openrouter", InstallChanges::openRouter) { here.computer.install.openRouter() }
    val steps = if (managers.isEmpty()) 2 else 3
    var step by remember { mutableStateOf(0) }
    var name by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<String?>(null) }
    val tool = selected?.takeIf { choice -> choice == "openrouter" && routers.isNotEmpty() || connected.any { it.harness == choice } }
        ?: connected.firstOrNull()?.harness
    var through by remember { mutableStateOf<String?>(null) }
    val throughTool = routers.find { it.harness == through } ?: routers.firstOrNull()
    val routeTool = if (tool == "openrouter") throughTool?.harness else tool
    var model by remember { mutableStateOf(ModelChoice()) }
    var manager by remember { mutableStateOf<String?>(null) }
    val managerId = manager ?: managers.firstOrNull()?.id.orEmpty()
    var independent by remember { mutableStateOf(false) }
    val own = managerId.isEmpty() && independent
    var paused by remember { mutableStateOf(false) }
    var projects by remember { mutableStateOf<List<String>>(emptyList()) }
    var defaultProject by remember { mutableStateOf<String?>(null) }
    var made by remember { mutableStateOf<Agent?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var discard by remember { mutableStateOf(false) }
    val activeStep = step.coerceAtMost(steps - 1)
    val last = activeStep == steps - 1
    fun close() {
        if (work.busy) return
        if (made == null && (name.isNotBlank() || title.isNotBlank())) discard = true else here.back()
    }
    val agent = made
    if (agent != null) {
        Sheet("Meet ${agent.name}", { here.back() }, tone = SheetTone.ONBOARDING, busy = work.busy, error = work.error,
            out = { OutlineButton("Done", enabled = !work.busy) { here.back() } },
            main = {
                MainButton("Talk to ${agent.name}", enabled = !work.busy) {
                    work.run {
                        val chat = here.api.chats.open(agent.id)
                        here.back()
                        here.openChat(chat.taskId, agent.name)
                    }
                }
            },
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(12.dp)) {
                AgentFace(agent.id, agent.name, mood = Mood.READ, size = 70.dp)
            }
            Text("${agent.name} is here.")
            Note("It starts by reading ${if (own) "its own memory" else "your company's memory"} and writing its own instructions. Its chat shows what it writes, and you can answer there.")
            TextLink("Open agent") { here.replace(AgentRoute(agent.id)) }
        }
        return
    }
    if (discard) {
        ConfirmSheet("Discard this new agent?", "The name, role and choices you entered will be discarded.", "Discard", { discard = false }, calm = true) {
            discard = false
            here.back()
        }
        return
    }
    val heading = listOf("What should it do?", "Which tool runs it?", "Who does it report to?")
    val leads = listOf("Give it a name and one line so you and the team know what to hand it.",
        "An agent tool you connected on this computer.", "It can see tasks assigned to itself and anyone below it in the tree.")
    val routerProblem = if (tool == "openrouter") slugProblem(model.model.orEmpty()) else null
    Sheet(
        heading[activeStep], { close() }, lead = leads[activeStep], tone = SheetTone.ONBOARDING, busy = work.busy, error = problem ?: work.error,
        out = { if (activeStep > 0) OutlineButton("Back", enabled = !work.busy) { step--; problem = null } else PlainButton("Cancel", onClick = { close() }) },
        main = {
            if (activeStep > 0) PlainButton("Cancel", enabled = !work.busy, onClick = { close() })
            MainButton(if (last) if (work.busy) "Creating…" else "Create" else "Next", enabled = !work.busy && (activeStep == 0 || routeTool != null && routerProblem == null)) {
                problem = when {
                    name.isBlank() -> "Give the agent a name."
                    title.isBlank() -> "Say what the agent does in one sentence."
                    else -> null
                }
                if (problem == null) {
                    if (!last) step++ else if (routeTool != null) work.run {
                        val fields = buildJsonObject {
                            put("name", name.trim()); put("title", title.trim()); put("adapter", routeTool); put("trust", "trusted")
                            if (managerId.isNotEmpty()) put("reports_to", managerId)
                            if (own) put("independent", true)
                            put("introduce", true)
                            if (paused) put("paused", true)
                            if (!own && projects.isNotEmpty()) {
                                put("project_ids", JsonArray(projects.map(::JsonPrimitive)))
                                defaultProject?.let { put("default_project_id", it) }
                            }
                            if (tool == "openrouter") put("adapter_config", openRouterConfig(routeTool, model, JsonObject(emptyMap())))
                        }
                        val created = here.api.agents.create(fields)
                        here.all.agents.refresh()
                        if (paused) here.replace(AgentRoute(created.id)) else made = created
                    }
                }
            }
        },
    ) {
        Note("${activeStep + 1} of $steps")
        when (activeStep) {
            0 -> {
                Field("Name") { Input(name, { name = it }, "Name", placeholder = "Ada", enabled = !work.busy) }
                Field("What it does", action = { DictateButton(here, !work.busy) { title = (title + it).take(200) } }) {
                    Input(title, { title = it.take(200) }, "What it does", placeholder = "Builds and tests changes in the main repo", enabled = !work.busy)
                }
            }
            1 -> {
                if (tools.value == null) Loaded(tools, "Checking connected agent tools…") {}
                else if (connected.isEmpty()) {
                    Note("No agent tools are connected on this computer.")
                    TextLink("Open Settings") { here.go(SettingsRoute("tools")) }
                }
                connected.forEach { harness ->
                    Choice(harness.label, toolSpecs[harness.harness]?.summary, tool == harness.harness, !work.busy) { selected = harness.harness }
                    if (tool == harness.harness) {
                        harness.notes.forEach { Note(it) }
                        limitNote(harness.harness)?.let { Note(it) }
                    }
                }
                if (routers.isNotEmpty()) Choice("OpenRouter", "Choose a model from OpenRouter.", tool == "openrouter", !work.busy) { selected = "openrouter" }
                if (tool == "openrouter" && throughTool != null) {
                    ModelRow(here, "Model", "openrouter", model, !work.busy) { model = it }
                    if (routers.size > 1) PickRow("Through", routers.map { Option(it.harness, it.label) }, throughTool.harness, { through = it }, enabled = !work.busy)
                    else Note("Through ${throughTool.label}")
                    limitNote(throughTool.harness, openRouter = true)?.let { Note(it) }
                    if (model.model != null && routerProblem != null) Trouble(routerProblem)
                    if (routerKey.value?.key?.set == false) {
                        Note("No OpenRouter key is set, so this agent will wait.")
                        TextLink("Add your OpenRouter key in Settings") { here.go(SettingsRoute("tools")) }
                    }
                }
            }
            2 -> {
                managers.forEach { candidate ->
                    Choice(candidate.name, candidate.title, managerId == candidate.id, !work.busy) {
                        manager = candidate.id
                        independent = false
                    }
                }
                Choice("You", "No manager, top of the org", managerId.isEmpty(), !work.busy) { manager = "" }
            }
        }
        if (last && routeTool != null) {
            if (!own && here.all.projects.value.orEmpty().isNotEmpty()) {
                Label("Projects", top = 10.dp)
                ProjectChoices(here, projects, defaultProject, !work.busy, { projects = it }, { defaultProject = it })
            }
            if (managerId.isEmpty()) Switch("Works on its own", independent, { independent = it }, note = "Its own memory, outside the team", enabled = !work.busy)
            Switch("Wait before its first run", paused, { paused = it }, note = "It is made paused. Its introduction starts when you resume it.", enabled = !work.busy)
            if (!paused) Note("It starts by reading ${if (own) "its own memory" else "your company's memory"} and writing its own instructions. Its chat shows what it writes, and you can answer there.")
        }
    }
}

internal fun openRouterConfig(adapter: String, model: ModelChoice, existing: JsonObject): JsonObject = buildJsonObject {
    existing.filterKeys { it !in listOf("provider", "model", "effort", "thinking") }.forEach { (key, value) -> put(key, value) }
    model.model?.trim()?.let {
        if (adapter == "pi") {
            put("provider", "openrouter")
            put("model", it)
        } else put("model", "openrouter/$it")
    }
    model.effort?.let { put("effort", it) }
}

@Composable
internal fun ProjectChoices(
    here: Here, selected: List<String>, default: String?, enabled: Boolean,
    change: (List<String>) -> Unit, setDefault: (String?) -> Unit,
) {
    val projects = here.all.projects.value.orEmpty()
    projects.forEach { project ->
        Check(project.name, project.id in selected, { on ->
            change(if (on) selected + project.id else selected - project.id)
            if (!on && default == project.id) setDefault(null)
        }, enabled = enabled)
    }
    if (selected.size == 1) Note("It is the default project: a task without a project of its own joins it.")
    if (selected.size > 1) PickRow("Default project", listOf(Option<String?>(null, "No default")) +
        projects.filter { it.id in selected }.map { Option(it.id, it.name) }, default, setDefault, enabled = enabled)
}
