package app.zerohead.mobile.lib

import app.zerohead.mobile.model.AgentModel
import app.zerohead.mobile.model.AgentModelCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ModelWordsTest {
    private val models = listOf(
        AgentModel("opus", "Claude Opus 5.6", null, resolvedId = "claude-opus-5-6", effortLevels = listOf("low", "max"), isDefault = true),
        AgentModel("gpt", "GPT", "Fast.", effortLevels = listOf("medium"), effortModelIds = mapOf("medium" to "gpt-medium")),
    )

    @Test
    fun aModelIsFoundByEachOfItsNames() {
        assertEquals("Claude Opus 5.6", modelName("claude-opus-5-6", "claude_code", models))
        assertEquals("GPT" to "medium", modelOf("gpt-medium", models)?.let { it.first.label to it.second })
        assertEquals("Default (Claude Opus 5.6)", modelName(null, "claude_code", models))
        assertEquals("Claude Haiku", modelName("haiku", "claude_code", models))
        assertEquals("Claude Opus (1M context)", modelName("opus[1m]", "claude_code"))
        assertEquals("my-model", modelName("my-model", "codex"))
        assertEquals("For complex work and deep reasoning", modelExplained(models[0], "claude_code"))
        assertEquals("Fast.", modelExplained(models[1], "claude_code"))
    }

    @Test
    fun aModelOnNoListCanHaveAnyLevelOfItsTool() {
        assertEquals(listOf("low", "max"), levelsOf("", models))
        assertEquals(listOf("medium"), levelsOf("gpt", models))
        assertEquals(listOf("low", "medium", "max"), levelsOf("other", models))
        assertEquals("Follows the model's default reasoning depth.", effortExplained(null, null))
        assertEquals("Balanced depth and speed (Default).", effortExplained(null, "medium"))
        assertEquals("Balanced depth and speed.", effortExplained("medium", "low"))
        assertEquals("Extra high", effortWord("xhigh"))
    }

    @Test
    fun everyWordOfASearchHasToBeThere() {
        assertEquals(listOf("opus"), findModels(models, "claude 5.6", "claude_code").map { it.id })
        assertEquals(listOf("opus"), findModels(models, "deep", "claude_code").map { it.id })
        assertEquals(emptyList(), findModels(models, "opus fast", "claude_code"))
        assertEquals(models, findModels(models, " ", "claude_code"))
        assertEquals("200k", contextWords(200_000))
        assertEquals("1M", contextWords(1_000_000))
        assertEquals("1.5M", contextWords(1_500_000))
        assertNull(contextWords(0))
    }

    @Test
    fun aListSaysWhereItComesFromAndAToolWhichLimitCounts() {
        val found = AgentModelCatalog("codex", accountNote = "ChatGPT Plus", source = "discovered", fetchedAt = 1_000)
        assertEquals("From your ChatGPT Plus plan · Updated just now", catalogWords("codex", found, 2_000))
        assertEquals("Using the built-in list. Refresh to check your account.", catalogWords("codex", null, 0))
        assertEquals("From OpenRouter", catalogWords("openrouter", AgentModelCatalog("openrouter", source = "discovered"), 0))
        assertNull(limitNote("http"))
        assertEquals("Counts toward your budgets when Pi reports a price.", limitNote("pi"))
        assertEquals(true, "never $0" in assertNotNull(limitNote("pi", openRouter = true)))
        assertNotNull(limitNote("acp_gemini"))
    }
}
