package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.Team
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class KnowledgeRulesTest {
    @Test
    fun memoryPathsAndHeadings() {
        assertEquals("notes/phone/setup.md", newMemoryPath("notes", " /phone/setup "))
        listOf("../tips", ".hidden", "name//part", "tom?").forEach { input ->
            assertFailsWith<IllegalArgumentException> { newMemoryPath("notes", input) }
        }
        assertEquals("Body", withoutMemoryTitle("# Title\n\nBody", "Title"))
        assertEquals("One page waits for your review.", memoryHeading(2, 1, null).first)
    }

    @Test
    fun triggerConfigUsesSchemaTypes() {
        val schema = Json.parseToJsonElement("""
            {"type":"object","required":["count"],"properties":{
                "count":{"type":"number","title":"Count"},
                "enabled":{"type":"boolean","default":true},
                "tags":{"type":"array","default":["one","two"]}}}
        """.trimIndent()).jsonObject
        val fields = triggerFields(schema)
        assertEquals("Count", fields.first().label)
        assertFailsWith<IllegalArgumentException> { buildTriggerFields(fields, emptyMap()) }
        assertEquals("""{"count":3,"enabled":true,"tags":["one","two"]}""", buildTriggerFields(fields, mapOf("count" to "3")).toString())
        assertEquals(60, triggerCap(" 60 "))
        listOf("-1", "1.5", "61").forEach { assertNull(triggerCap(it)) }
    }

    @Test
    fun constellationOnlyLinksLoadedRecordsAndOmitsPrivateTasks() {
        val graph = companyConstellation("c", "Acme", listOf(Agent("a", "Ada", teamId = "g")), listOf(Team("g", "Workshop")),
            emptyList(), listOf(Task("t", 3, "Print proof", status = "todo", assigneeAgentId = "a"), Task("p", 4, "Private", status = "todo", kind = "personal")), null)
        assertEquals("task/t", graph.search("#3").single().key)
        assertTrue(graph.search("Private").isEmpty())
        assertEquals(setOf("agent/a", "team/g", "task/t"), graph.around("agent/a", 1, emptySet()))
        assertEquals(setOf("agent/a", "task/t"), graph.around("agent/a", 1, setOf("member")))
        val positions = placeConstellation(graph.nodes, graph.links)
        assertEquals(positions, placeConstellation(graph.nodes, graph.links))
        assertTrue(positions.values.all { it.x.isFinite() && it.y.isFinite() })
    }

    @Test
    fun aGraphLinkIsCalledFromTheEndItIsReadAt() {
        val graph = companyConstellation("c", "Acme", emptyList(), emptyList(), emptyList(), listOf(
            Task("t", 3, "Print proof", status = "todo"), Task("s", 4, "Choose paper", status = "todo", parentTaskId = "t", blockedBy = listOf("b")),
            Task("b", 5, "Ask the mill", status = "todo")), null)
        fun words(key: String) = graph.neighbours(key).associate { (other, words) -> other.id to words }
        assertEquals(mapOf("t" to "Subtask of", "b" to "Blocked by"), words("task/s"))
        assertEquals("Subtasks", words("task/t")["s"])
        assertEquals("Blocks", words("task/b")["s"])
    }

    @Test
    fun aGraphSaysWhatIsLinkedAndNotHere() {
        val graph = companyConstellation("c", "Acme", listOf(Agent("a", "Ada", reportsTo = "gone", projectIds = listOf("x", "y"))), listOf(Team("g", "Workshop")),
            emptyList(), listOf(
                Task("t", 3, "Print proof", status = "todo", assigneeTeamId = "g", askedAgentId = "a"),
                Task("s", 4, "Choose paper", status = "todo", assigneeAgentId = "gone", blockedBy = listOf("b"))), null)
        assertEquals(listOf("Its manager is not available here.", "2 attached projects are not available here."), graph.node("agent/a")?.notes)
        assertEquals(listOf("Ada was asked to pick who does this. It is not assigned to Ada."), graph.node("task/t")?.notes)
        assertEquals(listOf("It is assigned, but its assignee is not available here.", "One task that blocks it is not available here."), graph.node("task/s")?.notes)
        assertEquals(emptyList(), graph.node("team/g")?.notes)
    }

    @Test
    fun aHandoffSaysWhereItCameFrom() {
        val agents = listOf(Agent("a", "Ada"), Agent("b", "Bo"))
        val given = handoffs(listOf(
            Task("t", 3, "Print proof", status = "todo", assigneeAgentId = "a"),
            Task("s", 4, "Choose paper", status = "todo", assigneeAgentId = "b", createdBy = "agent:a", parentTaskId = "t"),
            Task("own", 5, "Tidy up", status = "todo", assigneeAgentId = "b", createdBy = "agent:b"),
            Task("g", 6, "Label", status = "todo", assigneeTeamId = "w", askedAgentId = "a"),
        ), agents, listOf(Team("w", "Workshop", parentAgentId = "a")))
        assertEquals(mapOf("t" to "From You · 1 open subtask", "s" to "From Ada · Subtask of #3", "g" to "From You"), given.associate { it.task.id to it.detail })
        assertEquals("Ada", given.last().routing)
    }

    @Test
    fun captureMentionsSkipSentenceStartersAndKeepNamesAndHandles() {
        assertEquals(listOf("Lena Hartmann", "@sam", "PAT@example.test"),
            mentionedPeople("Call Lena Hartmann, then @sam and PAT@example.test. Call Lena Hartmann."))
        assertTrue(workspaceRank("Tasks", "tasks") > workspaceRank("Your tasks", "tasks"))
    }
}
