package app.zerohead.mobile.screens.work

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.DeskRow
import app.zerohead.mobile.desktop.SearchBox
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.parts.wider
import app.zerohead.mobile.screens.memory.MemoryPageRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh
import kotlin.math.abs

private val graphKinds = linkedMapOf("team" to "Teams", "agent" to "Agents", "project" to "Projects", "task" to "Tasks", "memory" to "Memory")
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
    val who = "${countWord(agents.size)} ${if (agents.size == 1) "agent" else "agents"}"
    val groups = if (teams.isEmpty()) "" else " and ${countWord(teams.size)} ${if (teams.size == 1) "team" else "teams"}"
    val title = if (agents.isEmpty() && teams.isEmpty()) "${here.company.name} has no agents yet." else "${here.company.name} has $who$groups."
    val active = if (working.isEmpty()) "Nobody is at work" else "${countWord(working.size).replaceFirstChar { it.uppercase() }} at work"
    val needs = if (needing.isEmpty()) "nobody needs you" else "${countWord(needing.size)} ${if (needing.size == 1) "needs" else "need"} you"
    val sub = if (agents.isEmpty()) "Add an agent on Team and it shows here." else "$active, $needs."
    val sources = listOf(here.all.teams, here.all.agents, here.all.projects, here.all.tasks, memory)
    val counts = graphKinds.mapNotNull { (kind, label) ->
        visible.count { it.kind == kind }.takeIf { it > 0 }?.let { "$it ${label.lowercase()}" }
    }
    val choices: @Composable () -> Unit = {
        Select("Agents", listOf(Option("any", "Any status"), Option("you", "Needs you"), Option("working", "Working"), Option("paused", "Paused"), Option("idle", "Idle")), agentScope, { agentScope = it })
        Select("Tasks", listOf(Option("open", "Open"), Option("you", "Waiting on you"), Option("running", "Running"), Option("blocked", "Blocked"), Option("unassigned", "Unassigned"), Option("finished", "Finished"), Option("all", "All")), taskScope, { taskScope = it })
        Select("Memory folder", listOf(Option("all", "All memory")) + memoryFolders.map { Option(it.key, it.value) } + Option("teams", "Team memory"), memoryScope, { memoryScope = it })
        if (graph.foldable.isNotEmpty()) Actions {
            if (folded.isNotEmpty()) PlainButton("Unfold all") { folds = emptySet() }
            if (folded != graph.foldable) PlainButton("Fold all") { folds = graph.foldable }
        }
        Label("Links")
        LINK_WORDS.forEach { (kind, words) -> Check(words.key, kind !in linksOff, { linksOff = if (it) linksOff - kind else linksOff + kind }) }
    }
    val kinds: @Composable () -> Unit = {
        graphKinds.forEach { (kind, label) ->
            val on = kind !in hidden
            Chip(label, on, Modifier.semantics { stateDescription = if (on) "Shown" else "Hidden" }, count = graph.nodes.count { it.kind == kind }, role = androidx.compose.ui.semantics.Role.Checkbox) {
                hidden = if (on) hidden + kind else hidden - kind
                depth = 0
            }
        }
    }
    val failed: @Composable () -> Unit = {
        if (sources.any { it.error != null }) Failed("Could not load part of the graph. What is missing here may still exist.", onRetry = {
            sources.filter { it.error != null }.forEach { it.refresh() }
        })
    }
    val limits: @Composable () -> Unit = {
        if ("task" !in hidden && taskLimit < shownTasks.size && depth == 0) PlainButton("Show ${minOf(24, shownTasks.size - taskLimit)} more tasks") { taskLimit += 24 }
        if (taskLimit > 24 && "task" !in hidden) PlainButton("Show fewer tasks") { taskLimit = 24 }
        if ("memory" !in hidden && memoryLimit < shownMemory.size && depth == 0) PlainButton("Show ${minOf(120, shownMemory.size - memoryLimit)} more memory") { memoryLimit += 120 }
        if (memoryLimit > 120 && "memory" !in hidden) PlainButton("Show fewer memory") { memoryLimit = 120 }
    }
    val foldNode = node?.takeIf { it.key in graph.foldable }?.let { one -> { folds = if (one.key in folded) folded - one.key else folded + one.key } }
    if (Zh.desk) {
        val tone: (CompanyNode) -> Tone = {
            if (it.id in needing && it.kind == "agent" || it.id in needsTasks && it.kind == "task") Tone.YOU
            else if (it.id in working && it.kind == "agent" || it.id in runningTasks && it.kind == "task") Tone.ALIVE else Tone.NONE
        }
        val words: (CompanyNode) -> String = { one ->
            when (one.kind) {
                "company" -> "You, the owner"
                "agent" -> here.all.lines[one.id]?.text ?: one.detail.ifBlank { "Agent" }
                "team" -> agents.count { it.teamId == one.id }.let { if (it == 0) "Nobody yet" else "$it ${if (it == 1) "agent" else "agents"}" }
                "project" -> agents.count { one.id in it.projectIds }.let { if (it == 0) "No agent attached" else "$it ${if (it == 1) "agent" else "agents"} attached" }
                "task" -> if (one.id in needsTasks) "Waiting on you" else if (one.id in runningTasks) "Working now" else
                    (if (one.unassigned && one.open) "Unassigned · " else "") + one.detail.replace('_', ' ').replaceFirstChar { it.uppercase() }
                else -> one.detail.ifBlank { one.tags.take(2).joinToString(", ").ifEmpty { one.kindWords() } }
            }
        }
        val leave = { id: String? ->
            if (id != null) filters = false
            pick(id)
        }
        DeskGraph(
            head = { wide ->
                val search: @Composable (Modifier) -> Unit = { size ->
                    Box(size) {
                        SearchBox(query, { query = it }, "Search the graph", onGo = { results.firstOrNull()?.let { leave(it.key); query = "" } })
                        if (query.isNotBlank()) Results(results, words, { leave(it); query = "" }) { query = "" }
                    }
                }
                val more: @Composable () -> Unit = {
                    val on = agentScope != "any" || taskScope != "open" || memoryScope != "all" || linksOff.isNotEmpty()
                    Chip(if (on) "Filters (on)" else "Filters", filters, icon = Lucide.SlidersHorizontal, role = androidx.compose.ui.semantics.Role.Button) {
                        filters = !filters
                        if (filters) pick(null)
                    }
                }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, Modifier.semantics { heading() }, if (wide) Zh.type.say else Zh.type.ticketTitle)
                        Note(sub)
                    }
                    if (wide) search(Modifier.width(260.dp))
                }
                if (!wide) search(Modifier.fillMaxWidth().padding(top = 8.dp))
                Actions(Modifier.padding(top = 8.dp)) { more(); kinds() }
                failed()
            },
            foot = {
                Note(if (counts.isEmpty()) "Showing the company." else "Showing ${counts.joinToString(", ")}.", Modifier.weight(1f))
                limits()
                PlainButton(if (showNodes) "Show the map" else "Show as a list") { showNodes = !showNodes }
            },
            map = {
                if (showNodes) Screen(wide = Wide.WORDS) {
                    items(visible, key = { it.key }) { one -> DeskRow(AnnotatedString(one.label), { leave(one.key) }, Modifier.wider(10.dp), note = listOf(one.kindWords(), words(one)).distinct().joinToString(" · "), on = one.key == selected, alone = false, line = false) }
                } else DeskCanvas(here.company.name, visible, edges, selected, reset, graph::degree, tone, words, leave) {
                    hidden = setOf("task")
                    linksOff = emptySet()
                    folds = null
                    taskScope = "open"
                    agentScope = "any"
                    memoryScope = "all"
                    taskLimit = 24
                    memoryLimit = 120
                    leave(null)
                    reset++
                }
            },
            panel = when {
                filters -> ({ GraphPanel("Filters and key", null, { filters = false }) { Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) { choices() } } })
                node != null -> ({
                    GraphPanel(node.label, node.kindWords(), { leave(null) }) {
                        StateWords(tone(node), words(node))
                        if (node.kind == "agent" && node.detail.isNotBlank()) Note(node.detail)
                        node.notes.forEach { Note(it) }
                        if (node.kind == "memory") Note(listOfNotNull(node.id, node.tags.takeIf { it.isNotEmpty() }?.joinToString(", ", "Tags: ")).joinToString("\n"))
                        Actions(Modifier.padding(top = 12.dp)) {
                            when (node.kind) {
                                "company" -> OutlineButton("Open Today") { here.sections.open(Section.TODAY) }
                                "team" -> OutlineButton("Open Team") { here.sections.open(Section.TEAM) }
                                "agent" -> OutlineButton("Open agent") { here.go(AgentRoute(node.id)) }
                                "task" -> OutlineButton("Open task") { here.go(TaskRoute(node.id)) }
                                "memory" -> OutlineButton("Open page") { here.go(MemoryPageRoute(node.id)) }
                                "project" -> OutlineButton("Open projects") { here.go(ProjectsRoute(node.id)) }
                            }
                            if (foldNode != null) PlainButton(if (node.key in folded) "Unfold" else "Fold", onClick = foldNode)
                        }
                        Label("View", top = 16.dp)
                        Segmented(listOf(Option(0, "All"), Option(1, "One step"), Option(2, "Two steps")), depth, { depth = it })
                        NodeLinks(graph, node, linksOff, words) { leave(it) }
                    }
                })
                else -> null
            },
        )
    } else Screen(here.onBack) {
        item {
            Say(title, sub)
            Input(query, { query = it }, "Search the graph", Modifier.padding(top = 12.dp), placeholder = "Search the graph")
            if (query.isNotBlank()) {
                Note(if (results.isEmpty()) "Nothing here has that name." else "${results.size} ${if (results.size == 1) "match" else "matches"}")
                results.take(8).forEach { hit ->
                    ListRow(hit.label, hit.kind, { pick(hit.key); query = "" })
                }
            }
            Row(Modifier.padding(vertical = 8.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                Chip("Filters", false, icon = Lucide.SlidersHorizontal, role = androidx.compose.ui.semantics.Role.Button) { filters = true }
                kinds()
            }
            failed()
        }
        item {
            GraphCanvas(visible, edges, selected, reset, working, needing, { pick(it) })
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
                GraphDetails(here, graph, node, linksOff, depth, { depth = it }, node.key in folded, foldNode, { pick(it) })
            }
        }
        item {
            if (counts.isNotEmpty()) Note("Showing ${counts.joinToString(", ")}.")
            limits()
        }
    }
    if (filters && !Zh.desk) Sheet("Filters", { filters = false }, out = { PlainButton("Close") { filters = false } }, main = {}) { choices() }
}

/** What the search found, under its field. The field keeps the focus, so Enter takes the first one. */
@Composable
private fun Results(found: List<CompanyNode>, words: (CompanyNode) -> String, pick: (String) -> Unit, close: () -> Unit) {
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 42.dp.roundToPx() }
    androidx.compose.ui.window.Popup(offset = androidx.compose.ui.unit.IntOffset(0, gap), onDismissRequest = close) {
        Column(Modifier.width(320.dp).background(Zh.colors.raised, CardShape).border(1.dp, Zh.colors.line, CardShape).padding(8.dp)) {
            Note(
                if (found.isEmpty()) "Nothing here has that name." else if (found.size > 8) "The first 8 of ${found.size} matches" else "${found.size} ${if (found.size == 1) "match" else "matches"}",
                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
            found.take(8).forEach { ListRow(it.label, listOf(it.kindWords(), words(it)).distinct().joinToString(" · "), { pick(it.key) }, line = false) }
        }
    }
}

@Composable
private fun GraphDetails(
    here: Here, graph: CompanyConstellation, node: CompanyNode, linksOff: Set<String>,
    depth: Int, changeDepth: (Int) -> Unit, folded: Boolean, fold: (() -> Unit)?, pick: (String?) -> Unit,
) {
    Card {
        Say(node.label, node.detail.ifBlank { node.kind })
        node.notes.forEach { Note(it) }
        Actions {
            when (node.kind) {
                "agent" -> OutlineButton("Open agent") { here.go(AgentRoute(node.id)) }
                "task" -> OutlineButton("Open task") { here.go(TaskRoute(node.id)) }
                "memory" -> OutlineButton("Open page") { here.go(MemoryPageRoute(node.id)) }
                "project" -> OutlineButton("Open projects") { here.go(ProjectsRoute(node.id)) }
            }
            if (fold != null) PlainButton(if (folded) "Unfold branch" else "Fold branch", onClick = fold)
            PlainButton("Close details") { pick(null) }
        }
        Select("Neighborhood", listOf(Option(0, "Whole graph"), Option(1, "One step"), Option(2, "Two steps")), depth, changeDepth)
        graph.neighbours(node.key, linksOff).distinct().forEach { (other, words) ->
            ListRow(other.label, words, { pick(other.key) })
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
