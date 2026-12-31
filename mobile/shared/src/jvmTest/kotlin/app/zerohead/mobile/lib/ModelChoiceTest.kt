package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.FallbackTarget
import kotlinx.serialization.json.Json
import kotlin.test.*

class ModelChoiceTest {
    @Test
    fun paidFallbacksAreNamedEvenWithoutAModel() {
        val codex = FallbackTarget("codex", "gpt-6", effort = "high")
        val pi = FallbackTarget("pi", "openai/gpt-6", "openrouter")
        assertEquals("Codex (gpt-6 · high)", fallbackLabel(codex))
        assertEquals("Codex (low)", fallbackLabel(FallbackTarget("codex", effort = " low ")))
        assertEquals("Codex", fallbackLabel(FallbackTarget("codex", "  ")))
        assertEquals("OpenRouter (openai/gpt-6)", fallbackLabel(pi))
        assertEquals("OpenRouter (a/b · max)", fallbackLabel(pi.copy(model = " openrouter/a/b ", effort = "max")))
        assertEquals("OpenRouter (default)", fallbackLabel(pi.copy(model = null)))
        for (tool in listOf("pi", "opencode")) assertTrue(isPaidFallback(FallbackTarget(tool, " openrouter/openai/gpt-6 ")))
        for (target in listOf(codex, codex.copy(model = "openrouter/x/y"), FallbackTarget("opencode", "x", "openrouter"),
            FallbackTarget("pi", "claude", "anthropic"), FallbackTarget("pi"))) assertFalse(isPaidFallback(target))
    }

    @Test
    fun theExplicitProviderWinsAndASavedKeyNeedsNoInstallKey() {
        fun agent(tool: String, config: String) = Agent("a", "Ada", adapter = tool, adapterConfig = Json.parseToJsonElement(config))
        val model = """{"model":"openrouter/a/b"}"""
        for (tool in listOf("pi", "opencode")) {
            assertEquals("a/b", openRouterModel(agent(tool, model)))
            assertTrue(needsInstallKey(agent(tool, model)))
            assertFalse(needsInstallKey(agent(tool, """{"model":"openrouter/a/b","env":{"OPENROUTER_API_KEY":{"set":true}}}""")))
            val stored = chatModelFromPicker("openrouter", "openrouter/auto", null)
            assertEquals("openrouter/openrouter/auto", stored)
            assertEquals("openrouter" to "openrouter/auto", chatModelForPicker(tool, stored, null))
        }
        assertEquals("", openRouterModel(agent("pi", """{"provider":"openrouter"}""")))
        assertNull(openRouterModel(agent("pi", """{"provider":"openai","model":"openrouter/a/b"}""")))
        for (tool in listOf("claude_code", "codex")) assertNull(openRouterModel(agent(tool, model)))
    }

    @Test
    fun operatorNeedsOneProviderOneVendorAndOneModel() {
        assertTrue(validOperatorModel("openrouter/v/" + "m".repeat(158)))
        for (model in listOf("openai/gpt-6", "openrouter/", "openrouter//gpt-6", "openrouter/openai/", "openrouter/auto",
            "openrouter/openai/gpt-6/free", "openrouter/openrouter/auto", "openrouter/-openai/gpt-6", "openrouter/openai/-gpt",
            "openrouter/open ai/gpt-6", "openrouter/openai/gpt-6:free", "openrouter/v/" + "m".repeat(159))) {
            assertFalse(validOperatorModel(model), model)
        }
    }
}
