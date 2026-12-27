package app.zerohead.mobile.screens.work

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.memory.MemoryPageRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlin.math.abs

private val graphKinds = linkedMapOf("team" to "Teams", "agent" to "Agents", "project" to "Projects", "task" to "Tasks", "memory" to "Memory")
private val linkNames = linkedMapOf(
    "top" to "At the top, under you", "reports" to "Reports to", "member" to "Member of team", "team_under" to "Team under agent",
    "team_inside" to "Team inside team", "assigned" to "Assigned to", "in_project" to "Task in project", "attached" to "Project attached to agent",
    "mentions" to "Note mentions person", "references" to "Memory links to page", "team_memory" to "Team memory", "authored" to "Last edited memory",
)

@Composable
internal fun GraphScreen(here: Here) {
    val memory = rememberLive(here.computer, here.key("memory/graph"), { MemoryChanges.pages(it, null) }) { here.api.memory().graph() }
    val agents = here.all.agentList
    val teams = here.all.teams.value.orEmpty()
    val projects = here.all.projects.value.orEmpty()
    val tasks = here.all.tasks.value.orEmpty()
    val graph = remember(here.company, agents, teams, projects, tasks, memory.value) {
        companyConstellation(here.company.id, here.company.name, agents, teams, projects, tasks, memory.value)
    }
    var hidden by remember { mutableStateOf(setOf("task")) }
    var linksOff by remember { mutableStateOf(emptySet<String>()) }
    var folds by remember { mutableStateOf<Set<String>?>(null) }
    val folded = folds ?: if (graph.foldable.isNotEmpty() && agents.size + teams.size > 40) graph.foldable else emptySet()
    var taskScope by rememberSaveable { mutableStateOf("open") }
    var agentScope by rememberSaveable { mutableStateOf("any") }
    var memoryScope by rememberSaveable { mutableStateOf("all") }
    var taskLimit by rememberSaveable { mutableStateOf(24) }
    var memoryLimit by rememberSaveable { mutableStateOf(120) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var depth by rememberSaveable { mutableStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var filters by remember { mutableStateOf(false) }
    var showNodes by remember { mutableStateOf(false) }
    var reset by remember { mutableIntStateOf(0) }
    val node = graph.node(selected)
    val liveRuns = here.all.runs.value.orEmpty()
    val runningTasks = liveRuns.filter { it.status == "running" }.mapTo(mutableSetOf()) { it.taskId }
    val working = here.all.lines.filterValues { it.ring == Ring.WORKING }.keys
    val paused = agents.filter { it.status == "paused" }.mapTo(mutableSetOf()) { it.id }
    val needing = here.all.lines.filterValues { it.needsYou }.keys
    val needsTasks = here.all.inbox.value?.items.orEmpty().filter { it.kind in listOf("approval", "question", "decision", "action_needed") }
        .mapNotNullTo(mutableSetOf()) { it.taskId }
    val filtered = graph.nodes.filter {
        when (it.kind) {
            "memory" -> memoryScope == "all" || it.folder == memoryScope
            "agent" -> when (agentScope) {
                "working" -> it.id in working
                "paused" -> it.id in paused
                "you" -> it.id in needing
                "idle" -> it.id !in working && it.id !in paused && it.id !in needing
                else -> true
            }
            "task" -> when (taskScope) {
                "open" -> it.open
                "you" -> it.id in needsTasks
                "running" -> it.id in runningTasks
                "blocked" -> it.detail == "blocked"
                "unassigned" -> it.open && it.unassigned
                "finished" -> !it.open
                else -> true
            }
            else -> true
        }
    }
    val shownTasks = filtered.filter { it.kind == "task" }.sortedWith(compareBy<CompanyNode> {
        when (it.id) { in needsTasks -> 0; in runningTasks -> 1; else -> 2 }
    }.thenByDescending { it.updated }.thenByDescending { it.number })
    val shownMemory = filtered.filter { it.kind == "memory" }.sortedWith(
        compareByDescending<CompanyNode> { graph.degree(it.key) }.thenByDescending { it.updated }.thenBy { it.id },
    )
    val visible = if (node != null && depth > 0) {
        val around = graph.around(node.key, depth, linksOff)
        graph.nodes.filter { it.key in around }
    } else {
        val base = filtered.filterNot { it.kind in hidden || it.kind == "memory" || it.kind == "task" || graph.underFold(it.key, folded) }
        (base + shownTasks.take(taskLimit).filterNot { "task" in hidden } +
            shownMemory.take(memoryLimit).filterNot { "memory" in hidden } + listOfNotNull(node)).distinctBy { it.key }
    }
    val edges = graph.links.filterNot { it.kind in linksOff }
    val results = remember(graph, query) { graph.search(query) }
    fun pick(id: String?) {
        if (id == null) depth = 0
        selected = id
    }
    Screen(here.onBack) {
        item {
            val who = "${countWord(agents.size)} ${if (agents.size == 1) "agent" else "agents"}"
            val groups = if (teams.isEmpty()) "" else " and ${countWord(teams.size)} ${if (teams.size == 1) "team" else "teams"}"
            val title = if (agents.isEmpty() && teams.isEmpty()) "${here.company.name} has no agents yet." else "${here.company.name} has $who$groups."
            val active = if (working.isEmpty()) "Nobody is at work" else "${countWord(working.size).replaceFirstChar { it.uppercase() }} at work"
            val needs = if (needing.isEmpty()) "nobody needs you" else "${countWord(needing.size)} ${if (needing.size == 1) "needs" else "need"} you"
            Say(title, if (agents.isEmpty()) "Add an agent on Team and it shows here." else "$active, $needs.")
            Input(query, { query = it }, "Search the graph", Modifier.padding(top = 12.dp), placeholder = "Search the graph")
            if (query.isNotBlank()) {
                Note(if (results.isEmpty()) "Nothing here has that name." else "${results.size} ${if (results.size == 1) "match" else "matches"}")
                results.take(8).forEach { hit ->
                    ListRow(hit.label, hit.kind, { pick(hit.key); query = "" })
                }
            }
            Row(Modifier.padding(vertical = 8.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                Chip("Filters", false, icon = Lucide.SlidersHorizontal, role = androidx.compose.ui.semantics.Role.Button) { filters = true }
                graphKinds.forEach { (kind, label) ->
                    val count = graph.nodes.count { it.kind == kind }
                    val on = kind !in hidden
                    Chip(label, on, Modifier.semantics { stateDescription = if (on) "Shown" else "Hidden" }, count = count, role = androidx.compose.ui.semantics.Role.Checkbox) {
                        hidden = if (on) hidden + kind else hidden - kind
                        depth = 0
                    }
                }
            }
            if (listOf(here.all.teams, here.all.agents, here.all.projects, here.all.tasks, memory).any { it.error != null }) {
                Failed("Could not load part of the graph. What is missing here may still exist.", onRetry = {
                    listOf(here.all.teams, here.all.agents, here.all.projects, here.all.tasks, memory).filter { it.error != null }.forEach { it.refresh() }
                })
            }
        }
        item {
            GraphCanvas(visible, edges, selected, reset, working, needing, ::pick)
            Actions {
                PlainButton("Fit graph") { reset++ }
                PlainButton(if (showNodes) "Hide nodes" else "List nodes") { showNodes = !showNodes }
            }
            if (showNodes) visible.forEach { graphNode ->
                ListRow(graphNode.label, graphNode.kind, { pick(graphNode.key) })
            }
        }
        node?.let {
            item {
                val fold = if (node.key !in graph.foldable) null else {
                    { folds = if (node.key in folded) folded - node.key else folded + node.key }
                }
                GraphDetails(here, graph, node, linksOff, depth, { depth = it }, node.key in folded, fold, ::pick)
            }
        }
        item {
            val counts = graphKinds.mapNotNull { (kind, label) ->
                visible.count { it.kind == kind }.takeIf { it > 0 }?.let { "$it ${label.lowercase()}" }
            }
            if (counts.isNotEmpty()) Note("Showing ${counts.joinToString(", ")}.")
            if ("task" !in hidden && taskLimit < shownTasks.size && depth == 0) PlainButton("Show ${minOf(24, shownTasks.size - taskLimit)} more tasks") { taskLimit += 24 }
            if (taskLimit > 24 && "task" !in hidden) PlainButton("Show fewer tasks") { taskLimit = 24 }
            if ("memory" !in hidden && memoryLimit < shownMemory.size && depth == 0) PlainButton("Show ${minOf(120, shownMemory.size - memoryLimit)} more memory") { memoryLimit += 120 }
            if (memoryLimit > 120 && "memory" !in hidden) PlainButton("Show fewer memory") { memoryLimit = 120 }
        }
    }
    if (filters) Sheet("Filters", { filters = false }, out = { PlainButton("Close") { filters = false } }, main = {}) {
        Select("Agents", listOf(Option("any", "Any status"), Option("you", "Needs you"), Option("working", "Working"), Option("paused", "Paused"), Option("idle", "Idle")), agentScope, { agentScope = it })
        Select("Tasks", listOf(Option("open", "Open"), Option("you", "Waiting on you"), Option("running", "Running"), Option("blocked", "Blocked"), Option("unassigned", "Unassigned"), Option("finished", "Finished"), Option("all", "All")), taskScope, { taskScope = it })
        Select("Memory folder", listOf(Option("all", "All memory")) + memoryFolders.map { Option(it.key, it.value) } + Option("teams", "Team memory"), memoryScope, { memoryScope = it })
        if (graph.foldable.isNotEmpty()) Actions {
            if (folded.isNotEmpty()) PlainButton("Unfold all") { folds = emptySet() }
            if (folded != graph.foldable) PlainButton("Fold all") { folds = graph.foldable }
        }
        Label("Links")
        linkNames.forEach { (kind, label) -> Check(label, kind !in linksOff, { linksOff = if (it) linksOff - kind else linksOff + kind }) }
    }
}

@Composable
private fun GraphDetails(
    here: Here, graph: CompanyConstellation, node: CompanyNode, linksOff: Set<String>,
    depth: Int, changeDepth: (Int) -> Unit, folded: Boolean, fold: (() -> Unit)?, pick: (String?) -> Unit,
) {
    Card {
        Say(node.label, node.detail.ifBlank { node.kind })
        Actions {
            when (node.kind) {
                "agent" -> OutlineButton("Open agent") { here.go(AgentRoute(node.id)) }
                "task" -> OutlineButton("Open task") { here.go(TaskRoute(node.id)) }
                "memory" -> OutlineButton("Open page") { here.go(MemoryPageRoute(node.id)) }
                "project" -> OutlineButton("Open projects") { here.go(ProjectsRoute) }
            }
            if (fold != null) PlainButton(if (folded) "Unfold branch" else "Fold branch", onClick = fold)
            PlainButton("Close details") { pick(null) }
        }
        Select("Neighborhood", listOf(Option(0, "Whole graph"), Option(1, "One step"), Option(2, "Two steps")), depth, changeDepth)
        graph.neighbours(node.key, linksOff).distinct().forEach { (other, link) ->
            ListRow(other.label, linkNames[link] ?: link, { pick(other.key) })
        }
    }
}

@Composable
private fun GraphCanvas(
    nodes: List<CompanyNode>, edges: List<CompanyEdge>, selected: String?, reset: Int,
    working: Set<String>, needing: Set<String>, pick: (String?) -> Unit,
) {
    val layout = remember(nodes, edges) { placeConstellation(nodes, edges) }
    val colors = Zh.colors
    val type = Zh.type.small
    val measurer = rememberTextMeasurer(cacheSize = nodes.size)
    val fit = maxOf(1f, layout.values.maxOfOrNull { maxOf(abs(it.x), abs(it.y)) } ?: 1f)
    var zoom by remember(reset) { mutableFloatStateOf(1f) }
    var shift by remember(reset) { mutableStateOf(Offset.Zero) }
    val recentPick by rememberUpdatedState(pick)
    val neighbours = remember(edges, selected) {
        edges.flatMap { if (it.from == selected) listOf(it.to) else if (it.to == selected) listOf(it.from) else emptyList() }.toSet()
    }
    Canvas(
        Modifier.fillMaxWidth().height(420.dp).clipToBounds().background(colors.raised)
            .semantics { contentDescription = "Company graph, ${nodes.size} nodes. Use List nodes to select a node." }
            .pointerInput(reset) {
                detectTransformGestures { centroid, pan, scale, _ ->
                    val middle = Offset(size.width / 2f, size.height / 2f)
                    val next = (zoom * scale).coerceIn(.4f, 6f)
                    shift = centroid - middle + pan - (centroid - middle - shift) * (next / zoom)
                    zoom = next
                }
            }
            .pointerInput(layout) {
                detectTapGestures { tap ->
                    val middle = Offset(size.width / 2f, size.height / 2f)
                    val scale = minOf(size.width, size.height) * .38f / fit * zoom
                    val closest = layout.minByOrNull { (_, p) -> (tap - middle - shift - Offset(p.x, p.y) * scale).getDistanceSquared() }
                    val hit = closest?.takeIf { (_, p) -> (tap - middle - shift - Offset(p.x, p.y) * scale).getDistance() <= 22.dp.toPx() }
                    recentPick(hit?.key)
                }
            },
    ) {
        val scale = size.minDimension * .38f / fit * zoom
        fun position(point: GraphPoint) = center + shift + Offset(point.x, point.y) * scale
        edges.forEach { edge ->
            val from = layout[edge.from]
            val to = layout[edge.to]
            if (from != null && to != null) {
                val hot = edge.from == selected || edge.to == selected
                drawLine(if (hot) colors.textMuted else colors.line, position(from), position(to), if (hot) 1.5.dp.toPx() else 1.dp.toPx())
            }
        }
        nodes.forEach { node ->
            val point = position(layout.getValue(node.key))
            val active = selected == null || node.key == selected || node.key in neighbours
            val alpha = if (active) 1f else .28f
            val radius = if (node.kind == "company") 8.dp.toPx() else if (node.kind == "team" || node.kind == "agent") 5.dp.toPx() else 3.dp.toPx()
            val color = when {
                node.key == selected -> colors.action
                node.kind == "agent" && node.id in needing -> colors.light
                node.kind == "agent" && node.id in working -> colors.water
                else -> colors.textMuted
            }
            drawCircle(color.copy(alpha = alpha), radius, point)
            if (node.kind == "agent" || node.kind == "company") {
                drawCircle(colors.raised, radius * .65f, point)
                drawCircle(color.copy(alpha = alpha), radius * .35f, point)
            }
            if (active && (nodes.size <= 35 || zoom >= 1.5f || node.kind in listOf("company", "agent", "team") || selected == node.key)) {
                val label = measurer.measure(AnnotatedString(node.label), type, overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = 110.dp.roundToPx()))
                drawText(label, colors.text.copy(alpha = alpha), point + Offset(radius + 3.dp.toPx(), -label.size.height / 2f))
            }
        }
    }
    Actions {
        OutlineButton("Zoom out", enabled = zoom > .4f) { zoom = (zoom / 1.25f).coerceAtLeast(.4f) }
        OutlineButton("Zoom in", enabled = zoom < 6f) { zoom = (zoom * 1.25f).coerceAtMost(6f) }
    }

}
