package app.zerohead.mobile.lib

import kotlinx.serialization.json.*
import kotlin.test.*

class AgentSettingsTest {
    @Test
    fun rulesKeepParenthesesAndSplitUnfinishedBrackets() {
        assertEquals(listOf("Bash(git log *)", "Read", "Glob"), splitTicks("Bash(git log *), Read  Glob Read"))
        assertEquals(listOf("Bash(unclosed", "Read"), splitTicks("Bash(unclosed Read"))
        assertEquals(listOf("Bash(tool (one two))", "Edit"), splitTicks("Bash(tool (one two)) Edit"))
        assertNull(ruleProblem("Bash(git log *)"))
        assertNotNull(ruleProblem("Bash(git"))
        assertNotNull(ruleProblem("Bash)"))
    }

    @Test
    fun menusOfferOnlyWireValuesAndKeepToolControlsScoped() {
        for (spec in toolSpecs.values) for (field in spec.fields) {
            for (key in field.options.keys) assertTrue(key.isNotBlank() && key == key.trim() && !key.startsWith('-') && key != OTHER_TOOL_CHOICE)
        }
        val empty = JsonObject(emptyMap())
        assertEquals(listOf("command", "model", "effort", "permission_mode", "disallowed_tools"),
            shownToolSettings("claude_code", empty).map { it.key })
        val strict = buildJsonObject { put("permission_mode", "dontAsk") }
        assertTrue(shownToolSettings("claude_code", strict).any { it.key == "allowed_tools" })
        assertFalse(shownToolSettings("claude_code", strict, canBlockTools = false).any { it.key == "disallowed_tools" })
        assertFalse("mcp__zerohead" in shownToolSettings("claude_code", empty).first { it.key == "disallowed_tools" }.options)
        assertTrue(shownToolSettings("pi", empty, canModelCatalog = false).any { it.key == "thinking" })
        assertFalse(shownToolSettings("codex", empty, canModelCatalog = false).any { it.key == "effort" })
    }

    @Test
    fun theNewerToolsAskFirstWhenTheOwnerWantsIt() {
        for (kind in ADAPTER_LABELS.keys.filter(::canAskFirst)) {
            assertEquals(listOf("model", "effort", "permission"), toolSpecs.getValue(kind).fields.map { it.key })
            assertEquals(setOf("ask"), toolSpecs.getValue(kind).fields.last().options.keys)
        }
        val config = Json.parseToJsonElement("""{"model":"m","permission":"ask","env":{"KEY":{"set":true}}}""").jsonObject
        assertEquals(config, savedToolSettings("acp_gemini", config))
        assertFalse(toolSpecs.filterKeys { !canAskFirst(it) }.values.any { spec -> spec.fields.any { it.key == "permission" } })
    }

    @Test
    fun checksByteLengthFlagsProvidersAndModelSlugsBeforeSending() {
        fun problem(kind: String, field: String, text: String, config: JsonObject = JsonObject(emptyMap())) =
            toolSettingProblem(kind, toolSpecs.getValue(kind).fields.first { it.key == field }, text, config)
        assertEquals("Model is too long.", problem("codex", "model", "é".repeat(2049)))
        assertEquals("A model name cannot start with - and is on one line.", problem("cursor", "model", "-model"))
        assertNull(problem("codex", "model", "-model"))
        assertNotNull(problem("pi", "provider", "openai"))
        assertNotNull(problem("pi", "model", "", buildJsonObject { put("provider", "openai") }))
        assertNull(problem("pi", "model", "", JsonObject(emptyMap())))
        assertNotNull(problem("opencode", "model", "openrouter/sonnet"))
        assertNull(problem("opencode", "model", "openrouter/anthropic/claude-sonnet-5.5"))
        assertNull(problem("pi", "provider", "openrouter", buildJsonObject { put("model", "openai/gpt-4o") }))
        assertEquals("On OpenRouter, a model name cannot start with -.", problem("opencode", "model", "openrouter/-a/b"))
    }

    @Test
    fun aSingleSettingPreservesRetiredValuesAndSecretMarkers() {
        val config = Json.parseToJsonElement("""{"max_turns":5,"inherit_user_mcp":true,"model":"opus","env":{"PRESENT":{"set":true}},"extra":42}""").jsonObject
        assertEquals(
            Json.parseToJsonElement("""{"max_turns":5,"inherit_user_mcp":true,"model":"opus","env":{"PRESENT":{"set":true}}}"""),
            savedToolSettings("claude_code", config),
        )
        val legacy = buildJsonObject { put("thinking", "minimal") }
        assertEquals(legacy, savedToolSettings("pi", legacy))
        assertFalse("thinking" in savedToolSettings("pi", buildJsonObject { put("thinking", "minimal"); put("effort", "low") }))
    }

    @Test
    fun namesAndRefusalsMatchTheEditor() {
        val headers = toolSpecs.getValue("http").secrets
        val first = SecretDraft(0, "X-Trace", true)
        assertEquals(SecretResult.Ready(buildJsonObject { put("X-Trace", secretMarker) }), secretRows(listOf(first), headers))
        assertIs<SecretResult.Invalid>(secretRows(listOf(first, SecretDraft(1, "x-trace", true)), headers))
        assertIs<SecretResult.Invalid>(secretRows(listOf(first.copy(replacing = true)), headers))
        assertEquals("Headers, X-Trace: the value must be text.", agentRefusal("adapter_config.headers.X-Trace: the value must be text"))
        assertEquals("Address is required.", agentRefusal("adapter_config.url: required for an http agent"))
        assertEquals("Model is too long.", agentRefusal("adapter_config.model: is too long"))
    }
}
