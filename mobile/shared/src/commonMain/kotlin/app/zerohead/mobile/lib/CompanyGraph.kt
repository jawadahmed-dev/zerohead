package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.MemoryGraph
import app.zerohead.mobile.model.Project
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.Team
import kotlin.math.*

internal data class CompanyNode(
    val kind: String,
    val id: String,
    val title: String,
    val detail: String = "",
    val number: Long? = null,
    val folder: String = "",
    val tags: List<String> = emptyList(),
    val open: Boolean = false,
    val unassigned: Boolean = false,
    val updated: Long = 0,
    /** What a link would not say: whom a team task was given to for a choice, and what it is linked to that is not here. */
    val notes: List<String> = emptyList(),
) {
    val key get() = "$kind/$id"
    val label get() = number?.let { "#$it $title" } ?: title
}

/** What a link is called in the filters, and from each of its ends (`LINK_WORDS`). */
internal class LinkWords(val key: String, val from: String, val to: String)

internal val LINK_WORDS = linkedMapOf(
    "top" to LinkWords("At the top, under you", "At the top of", "At the top"),
    "reports" to LinkWords("Reports to", "Reports to", "Leads"),
    "member" to LinkWords("Member of team", "In team", "Members"),
    "team_under" to LinkWords("Team under agent", "Sits under", "Teams under it"),
    "team_inside" to LinkWords("Team inside team", "Inside", "Teams inside it"),
    "assigned" to LinkWords("Assigned to", "Assigned to", "Assigned work"),
    "in_project" to LinkWords("Task in project", "In project", "Tasks in it"),
    "attached" to LinkWords("Project attached to agent", "Attached projects", "Attached to"),
    "subtask" to LinkWords("Subtask of", "Subtask of", "Subtasks"),
    "blocks" to LinkWords("Blocks", "Blocks", "Blocked by"),
    "mentions" to LinkWords("Note mentions person", "Mentions", "Mentioned in"),
    "references" to LinkWords("Memory links to page", "Links to", "Linked from"),
    "team_memory" to LinkWords("Team memory", "Memory of", "Team memory"),
    "authored" to LinkWords("Last edited memory", "Last edited", "Last edited by"),
)

internal data class CompanyEdge(val from: String, val to: String, val kind: String)
internal data class GraphPoint(val x: Float, val y: Float)
internal data class CompanyConstellation(val nodes: List<CompanyNode>, val links: List<CompanyEdge>) {
    private val byKey = nodes.associateBy { it.key }
    private val linksByNode = links.flatMap { listOf(it.from to it, it.to to it) }.groupBy({ it.first }, { it.second })

    private val parents = links.filter { it.kind in setOf("top", "reports", "member", "team_inside", "team_under") }
        .groupBy { it.from }
        .mapValues { (_, choices) -> choices.firstOrNull { it.kind == "reports" }?.to ?: choices.first().to }
    val foldable = parents.values.filterTo(mutableSetOf()) { key -> byKey[key]?.kind in setOf("team", "agent") }

    fun underFold(key: String, folded: Set<String>): Boolean {
        val walked = mutableSetOf(key)
        var place = parents[key]
        while (place != null && walked.add(place)) {
            if (place in folded) return true
            place = parents[place]
        }
        return false
    }

    fun degree(key: String) = linksByNode[key].orEmpty().size

    fun node(key: String?) = byKey[key]

    /** Each with what the link is called from here. */
    fun neighbours(key: String, linksOff: Set<String> = emptySet()): List<Pair<CompanyNode, String>> =
        linksByNode[key].orEmpty().filterNot { it.kind in linksOff }.mapNotNull {
            val words = LINK_WORDS[it.kind]
            byKey[if (it.from == key) it.to else it.from]?.let { other -> other to ((if (it.from == key) words?.from else words?.to) ?: it.kind) }
        }

    fun around(key: String, depth: Int, linksOff: Set<String>): Set<String> {
        val visited = mutableSetOf(key)
        var step = setOf(key)
        repeat(depth) {
            step = step.flatMap { neighbours(it, linksOff) }.map { it.first.key }.filter(visited::add).toSet()
        }
        return visited
    }

    fun search(input: String): List<CompanyNode> {
        val query = input.trim().lowercase()
        if (query.isBlank()) return emptyList()
        fun score(node: CompanyNode): Int {
            val name = node.title.lowercase()
            return when {
                node.number?.toString() == query.removePrefix("#") -> 0
                query.startsWith('#') -> -1
                name == query -> 0
                name.startsWith(query) -> 1
                " $query" in name -> 2
                query in name -> 3
                query in node.detail.lowercase() -> 4
                node.kind == "memory" && query in node.id.lowercase() -> 5
                node.tags.any { query in it.lowercase() } -> 6
                else -> -1
            }
        }
        return nodes.map { it to score(it) }.filter { it.second >= 0 }
            .sortedWith(compareBy({ it.second }, { -linksByNode[it.first.key].orEmpty().size }))
            .map { it.first }
    }
}

/** A link whose other end is not loaded, so that it is never read as "none". */
private fun missing(there: Boolean, words: String) = words.takeUnless { there }

private fun missing(count: Int, one: String, more: String) = when (count) { 0 -> null; 1 -> one; else -> "$count $more" }

internal fun companyConstellation(
    id: String,
    name: String,
    agents: List<Agent>,
    teams: List<Team>,
    projects: List<Project>,
    tasks: List<Task>,
    memory: MemoryGraph?,
): CompanyConstellation {
    val root = CompanyNode("company", id, name)
    val work = tasks.filter { it.kind != "personal" && it.kind != "chat" }
    val names = agents.associate { it.id to it.name }
    val teamIds = teams.mapTo(mutableSetOf()) { it.id }
    val projectIds = projects.mapTo(mutableSetOf()) { it.id }
    val taskIds = work.mapTo(mutableSetOf()) { it.id }
    val nodes = buildList {
        add(root)
        addAll(teams.map { team ->
            CompanyNode("team", team.id, team.name, notes = listOfNotNull(
                missing(team.parentAgentId == null || team.parentAgentId in names, "The agent it sits under is not available here."),
                missing(team.parentTeamId == null || team.parentTeamId in teamIds, "The team it sits inside is not available here."),
            ))
        })
        addAll(agents.map { agent ->
            CompanyNode("agent", agent.id, agent.name, agent.title, notes = listOfNotNull(
                missing(agent.reportsTo == null || agent.reportsTo in names, "Its manager is not available here."),
                missing(agent.teamId == null || agent.teamId in teamIds, "Its team is not available here."),
                missing(agent.projectIds.count { it !in projectIds }, "One attached project is not available here.", "attached projects are not available here."),
            ))
        })
        addAll(projects.map { CompanyNode("project", it.id, it.name) })
        addAll(work.map {
            CompanyNode("task", it.id, it.title, it.status, it.number, open = it.open, unassigned = it.assigneeAgentId == null && it.assigneeTeamId == null, updated = it.updatedAt, notes = listOfNotNull(
                it.askedAgentId?.takeIf { _ -> it.assigneeAgentId == null }?.let(names::get)?.let { asked -> "$asked was asked to pick who does this. It is not assigned to $asked." },
                askedForBy(it)?.let(names::get)?.let { by -> "$by asked for this." },
                missing((it.assigneeAgentId == null || it.assigneeAgentId in names) && (it.assigneeTeamId == null || it.assigneeTeamId in teamIds), "It is assigned, but its assignee is not available here."),
                missing(it.projectId == null || it.projectId in projectIds, "Its project is not available here."),
                missing(it.parentTaskId == null || it.parentTaskId in taskIds, "Its parent task is not available here."),
                missing(it.blockedBy.distinct().count { blocker -> blocker !in taskIds }, "One task that blocks it is not available here.", "tasks that block it are not available here."),
            ))
        })
        addAll(memory?.pages.orEmpty().map { CompanyNode("memory", it.path, it.title.ifBlank { it.path }, it.role.orEmpty(), folder = it.folder.ifBlank { it.path.substringBefore('/') }, tags = it.tags, updated = it.changedAt ?: 0) })
    }
    val ids = nodes.mapTo(mutableSetOf()) { it.key }
    val links = buildList {
        fun link(from: String, to: String, kind: String) {
            if (from in ids && to in ids && from != to) add(CompanyEdge(from, to, kind))
        }
        agents.forEach { agent ->
            val from = "agent/${agent.id}"
            when {
                agent.reportsTo != null -> link(from, "agent/${agent.reportsTo}", "reports")
                agent.teamId == null && !agent.independent -> link(from, root.key, "top")
            }
            agent.teamId?.let { link(from, "team/$it", "member") }
            agent.projectIds.forEach { link(from, "project/$it", "attached") }
        }
        teams.forEach { team ->
            val from = "team/${team.id}"
            when {
                team.parentAgentId != null -> link(from, "agent/${team.parentAgentId}", "team_under")
                team.parentTeamId != null -> link(from, "team/${team.parentTeamId}", "team_inside")
                else -> link(from, root.key, "top")
            }
        }
        work.forEach { task ->
            val from = "task/${task.id}"
            task.assigneeAgentId?.let { link(from, "agent/$it", "assigned") }
            task.assigneeTeamId?.let { link(from, "team/$it", "assigned") }
            task.projectId?.let { link(from, "project/$it", "in_project") }
            task.parentTaskId?.let { link(from, "task/$it", "subtask") }
            task.blockedBy.distinct().forEach { link("task/$it", from, "blocks") }
        }
        memory?.pages.orEmpty().forEach { page ->
            val to = "memory/${page.path}"
            page.changedBy?.id?.takeIf { it.startsWith("agent:") }?.let { link("agent/${it.removePrefix("agent:")}", to, "authored") }
            if (page.path.startsWith("teams/")) link(to, "team/${page.path.substringAfter('/').substringBefore('/')}", "team_memory")
        }
        memory?.links.orEmpty().forEach { link("memory/${it.from}", "memory/${it.to}", it.kind) }
    }
    return CompanyConstellation(nodes, links)
}

/** Lay out once per node set. Interaction only changes the canvas transform. */
internal fun placeConstellation(nodes: List<CompanyNode>, edges: List<CompanyEdge>): Map<String, GraphPoint> {
    val count = nodes.size
    if (count == 0) return emptyMap()
    val radius = max(74f, 24f * sqrt(count.toFloat()))
    val index = nodes.mapIndexed { i, node -> node.key to i }.toMap()
    val x = FloatArray(count)
    val y = FloatArray(count)
    for (i in 1 until count) {
        val angle = i * 2.399963f
        val ring = radius * sqrt(i.toFloat() / count)
        x[i] = cos(angle) * ring
        y[i] = sin(angle) * ring
    }
    val joins = edges.mapNotNull { edge ->
        val a = index[edge.from]
        val b = index[edge.to]
        if (a == null || b == null) null else a to b
    }
    val dx = FloatArray(count)
    val dy = FloatArray(count)
    repeat(32) {
        dx.fill(0f)
        dy.fill(0f)
        for (a in 0 until count) for (b in a + 1 until count) {
            val vx = x[a] - x[b]
            val vy = y[a] - y[b]
            val squared = vx * vx + vy * vy + 4f
            if (squared < 12000f) {
                val push = 36f / squared
                dx[a] += vx * push
                dy[a] += vy * push
                dx[b] -= vx * push
                dy[b] -= vy * push
            }
        }
        joins.forEach { (a, b) ->
            val vx = x[a] - x[b]
            val vy = y[a] - y[b]
            val distance = sqrt(vx * vx + vy * vy + 1f)
            val pull = ((distance - 54f) / distance) * .035f
            dx[a] -= vx * pull
            dy[a] -= vy * pull
            dx[b] += vx * pull
            dy[b] += vy * pull
        }
        for (i in 1 until count) {
            x[i] = (x[i] + dx[i].coerceIn(-12f, 12f)) * .997f
            y[i] = (y[i] + dy[i].coerceIn(-12f, 12f)) * .997f
        }
    }
    return nodes.mapIndexed { i, node -> node.key to GraphPoint(x[i], y[i]) }.toMap()
}
