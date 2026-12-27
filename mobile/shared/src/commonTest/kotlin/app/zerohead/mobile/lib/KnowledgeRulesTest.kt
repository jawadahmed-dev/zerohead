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
    fun captureMentionsSkipSentenceStartersAndKeepNamesAndHandles() {
        assertEquals(listOf("Lena Hartmann", "@sam", "PAT@example.test"),
            mentionedPeople("Call Lena Hartmann, then @sam and PAT@example.test. Call Lena Hartmann."))
        assertTrue(workspaceRank("Tasks", "tasks") > workspaceRank("Your tasks", "tasks"))
    }
}
