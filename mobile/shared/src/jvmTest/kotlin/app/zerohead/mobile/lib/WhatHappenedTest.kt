package app.zerohead.mobile.lib

import app.zerohead.mobile.model.RunLogEntry
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.repo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WhatHappenedTest {
    private fun fixture(name: String) = entries(repo.resolve("web/src/lib/fixtures/events/$name.json").readText())
    private fun entries(json: String) = Json.parseToJsonElement(json).jsonArray.mapIndexed { index, event ->
        RunLogEntry(index + 1L, index * 100L, event as JsonObject)
    }

    @Test
    fun capturedClaudeCallFoldsAndKeepsResultInRawLog() {
        val log = fixture("claude-tool")
        val story = describeRun(log)
        assertEquals("Ran 1 command.", story.before.single().text)
        assertEquals("Ran echo hi.", story.before.single().steps.single().text)
        assertEquals("done", story.lastWords)
        val raw = rawLines(log)
        assertEquals("hi", raw.lines.first().result)
        assertEquals("ok", raw.lines.first().outcome)
        assertEquals(2, raw.windows.size)
        assertTrue(raw.session != null)
    }

    @Test
    fun cursorReportsOnlyRecognizedToolsAndDoesNotFoldFailures() {
        val story = describeRun(fixture("cursor-mcp"))
        val failed = story.before.filter { it.failed }
        assertEquals(2, failed.size)
        assertTrue(failed.all { it.text.endsWith("It did not work.") })
        assertTrue(describeRun(fixture("cursor-unknown")).passages.isEmpty())
    }

    @Test
    fun codexResultWithoutACallStillAppears() {
        val log = fixture("codex-tool")
        val lines = rawLines(log).lines
        assertTrue(lines.any { it.name == "command_execution" })
        val unmatched = entries("""[{"type":"tool_result","name":"file_change","ok":true,"summary":"src/file.kt"}]""")
        assertEquals("file_change", rawLines(unmatched).lines.single().name)
        assertEquals("Changed a file.", describeRun(unmatched).before.single().steps.single().text)
    }

    @Test
    fun piAndAntigravityTextPiecesAreOneMessage() {
        assertEquals("Hello", describeRun(fixture("pi-pieces"), StoryContext("pi")).lastWords)
        val agy = describeRun(fixture("antigravity-text"), StoryContext("antigravity"))
        assertEquals(1, agy.passages.size)
        assertFalse(agy.passages.single().words.isBlank())
    }

    @Test
    fun liveStepAndRedactionUseCommandKinds() {
        val live = entries("""[{"type":"tool_call","name":"Bash","summary":"cd web && pnpm --dir web test"}]""")
        assertEquals("Running the tests.", latestStep(live))
        val value = listOf("made", "up", "123").joinToString("")
        val command = entries("""[{"type":"tool_call","name":"Bash","summary":"echo Bearer $value ok"}]""")
        assertEquals("Running echo Bearer … ok.", latestStep(command))
        assertNull(describeRun(live).pending)
    }

    /** The same cases are in web/src/lib/whatHappened.test.ts and crates/tui/src/what_happened.rs. */
    @Test
    fun commandsHideQuotedValuesHeadersAndAddresses() {
        val value = listOf("made", "up", "123").joinToString("")
        listOf(
            """mysql --password "correct V" db""" to """mysql --password … db""",
            """mysql --password='correct V' db""" to """mysql --password=… db""",
            """API_KEY="abc V" ./run""" to """API_KEY=… ./run""",
            """API_KEY="abc \" V" ./run""" to """API_KEY=… ./run""",
            """env "API_KEY=abc V" ./run""" to """env API_KEY=… ./run""",
            """curl -H "Bearer V" x""" to """curl -H "Bearer … …""",
            """curl -H "Authorization: Bearer V" x""" to """curl -H "Authorization: Bearer …""",
            """curl -H "Authorization: Basic V" x""" to """curl -H "Authorization: Basic …""",
            """curl -H 'X-Api-Key: V' x""" to """curl -H 'X-Api-Key: … …""",
            """curl -H X-Api-Key:V x""" to """curl -H X-Api-Key:… x""",
            """curl -H "Accept: text/html" x""" to """curl -H "Accept: text/html" …""",
            """curl -u me:V x""" to """curl -u me:… x""",
            """curl --user "me:my V" x""" to """curl --user me:… x""",
            """curl https://me:V@host.test/x""" to """curl https://…@host.test/x""",
            """git clone https://V@host.test/x""" to """git clone https://…@host.test/x""",
            "curl \"https://host.test/x?a=1&api_key=V&b=2\"" to "curl \"https://host.test/x?a=1&api_key=…&b=2\"",
            """ssh box sh -c 'API_KEY="abc V" ./run'""" to """ssh box sh -c …""",
            """sh -c 'API_KEY="abc V" ./run'""" to """API_KEY=… ./run""",
            """x sh -c 'API_KEY="abc V" ./run'""" to "x sh -c API_KEY=… …",
            """tool --token --verbose""" to """tool --token --verbose""",
            """tool --token""" to """tool --token""",
            """echo https://host.test:8080/a@b""" to """echo https://host.test:8080/a@b""",
        ).forEach { (command, words) ->
            val summary = Json.encodeToString(command.replace("V", value))
            val line = latestStep(entries("""[{"type":"tool_call","name":"Bash","summary":$summary}]"""))
            assertFalse(value in line, line)
            assertEquals("Running $words" + if (words.endsWith("…")) "" else ".", line)
        }
    }

    @Test
    fun answerAsksAndSubtreesKeepRelationships() {
        val answer = needsFromYou("Please check this.\n\n## What I need from you\n\n- First\n  more\n\n- Second")
        assertEquals(listOf("First\nmore", "Second"), answer?.asks)
        assertEquals("Please check this.", answer?.rest)
        val task = Task("t1", 1, "Parent", status = "blocked", blockedBy = listOf("t2"))
        val child = Task("t2", 2, "Child", status = "todo", parentTaskId = task.id, blockedBy = listOf("t3"))
        val blocker = Task("t3", 3, "External", status = "todo")
        val all = listOf(task, child, blocker)
        assertEquals(setOf(child.id), taskDescendants(all, task.id))
        assertEquals(task to child, taskCompletionBlocker(all, task, includeSubtasks = false))
        assertEquals(child to blocker, taskCompletionBlocker(all, task, includeSubtasks = true))
    }
}
