package app.zerohead.mobile.lib

import app.zerohead.mobile.model.AgentModel
import app.zerohead.mobile.model.AgentModelCatalog

/* Names and explanations of models and levels, a port of `web/src/lib/{models,limitNote}.ts`. */

private val LEVELS = effortLabels.keys.toList()

fun effortWord(level: String): String = effortLabels[level] ?: level

/** One calm line about a level. Null is the model's own. */
fun effortExplained(level: String?, standard: String?): String {
    val effective = level ?: standard ?: return "Follows the model's default reasoning depth."
    val words = when (effective) {
        "off" -> "No extra reasoning, the fastest direct response"
        "minimal" -> "Fastest pass, minimal reasoning"
        "low" -> "Quick reasoning for straightforward tasks"
        "medium" -> "Balanced depth and speed"
        "high" -> "Deep multi-step reasoning"
        "xhigh" -> "Extended reasoning: slower, uses more quota"
        "max" -> "Exhaustive reasoning: slower, higher quota use"
        "ultra" -> "Maximum reasoning: slowest, highest quota use"
        else -> "Adjusted reasoning depth"
    }
    return words + if (level == null || level == standard) " (Default)." else "."
}

/** Names of models that were saved before the tools were asked for theirs. */
private val OLDER = mapOf(
    "sonnet[1m]" to "Claude Sonnet (1M context)", "opus[1m]" to "Claude Opus (1M context)", "opusplan" to "Claude Opus (Plan) + Sonnet",
    "gpt-6.2-sol" to "GPT-6.2 Sol", "gpt-6.2-astra" to "GPT-6.2 Astra", "gpt-6.1-sol" to "GPT-6.1 Sol", "gpt-6.1-terra" to "GPT-6.1 Terra",
    "gpt-6-astra" to "GPT-6 Astra", "gemini-pro-orchestrator" to "Orchestrator (Carbon)", "gemini-pro-orchestrator-argon" to "Orchestrator (Argon)",
    "anthropic/claude-sonnet-5-5" to "Anthropic: Claude Sonnet 5.5",
)

/** The model a saved ID means, also by its full name or by one of its levels, which then comes with it. */
fun modelOf(id: String, models: List<AgentModel>): Pair<AgentModel, String?>? {
    if (id.isBlank()) return null
    models.firstOrNull { it.id.equals(id, ignoreCase = true) || it.resolvedId.equals(id, ignoreCase = true) }?.let { return it to null }
    for (model in models) model.effortModelIds.entries.firstOrNull { it.value == id }?.let { return model to it.key }
    return null
}

/** What a saved model is called. Without a name of its own it keeps its ID. */
fun modelName(id: String?, tool: String, models: List<AgentModel> = fallbackModels(tool)): String {
    if (id.isNullOrBlank()) return models.firstOrNull { it.isDefault }?.let { "Default (${it.label})" } ?: "Default"
    return (modelOf(id, models) ?: modelOf(id, fallbackModels(tool)))?.first?.label ?: OLDER[id] ?: id
}

/** A tool that says nothing about a model gets the words the app has for it. */
fun modelExplained(model: AgentModel, tool: String): String? =
    model.description?.trim()?.ifEmpty { null } ?: (fallbackModels(tool) + fallbackModels("openrouter")).firstOrNull { it.id == model.id || it.id == model.resolvedId }?.description

/** "200k", "1M". */
fun contextWords(tokens: Long?): String? = when {
    tokens == null || tokens <= 0 -> null
    tokens >= 1_000_000 -> (tokens / 100_000).let { if (it % 10 == 0L) "${it / 10}M" else "${it / 10}.${it % 10}M" }
    tokens >= 1_000 -> "${(tokens + 500) / 1_000}k"
    else -> tokens.toString()
}

/** The levels to choose from. A model that is on no list may have any that its tool knows. */
fun levelsOf(id: String, models: List<AgentModel>): List<String> {
    val model = if (id.isBlank()) models.firstOrNull { it.isDefault } else modelOf(id, models)?.first
    return model?.effortLevels ?: models.flatMap { it.effortLevels }.distinct().sortedBy { LEVELS.indexOf(it) }
}

/** Every word of [query] is somewhere in what a model is called or said to be. */
fun findModels(models: List<AgentModel>, query: String, tool: String): List<AgentModel> {
    val words = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
    if (words.isEmpty()) return models
    val name = if (tool == "openrouter") "OpenRouter" else adapterLabel(tool)
    return models.filter { model ->
        val text = listOfNotNull(model.label, model.id, model.resolvedId, modelExplained(model, tool), name).joinToString(" ")
        words.all { text.contains(it, ignoreCase = true) }
    }
}

/** Where a list of models comes from. */
fun catalogWords(tool: String, catalog: AgentModelCatalog?, now: Long): String = when {
    catalog?.source == "discovered" -> listOfNotNull(
        if (tool == "openrouter") "From OpenRouter" else catalog.accountNote?.let { "From your $it plan" } ?: "From your account",
        catalog.fetchedAt?.let { "Updated ${agoWords(it, now)}" },
    ).joinToString(" · ")
    tool == "openrouter" -> "Using the built-in list. Refresh to check OpenRouter."
    else -> "Using the built-in list. Refresh to check your account."
}

/** Which limit counts for the runs of a tool. Null for a program and a web service. */
fun limitNote(tool: String, openRouter: Boolean = false): String? {
    val unpriced = if (openRouter) " Usage with no price stays unpriced (never $0), and a run with no usage report is charged an estimate." else ""
    return when (tool) {
        "claude_code" -> "Its price counts toward your budgets. Claude Code's five-hour and seven-day windows also apply."
        "codex" -> "Codex reports no price, so its usage never counts toward a dollar budget. A run that reports no usage is charged an estimate."
        "cursor" -> "Cursor reports no usage, so each run is charged an estimate against your budgets."
        "pi" -> "Counts toward your budgets when Pi reports a price.$unpriced"
        "opencode" -> "Counts toward your budgets when OpenCode reports a price.$unpriced"
        "antigravity" -> "Antigravity runs on your Google account quota and reports no price, so its usage never counts toward a dollar budget. A run that reports no usage is charged an estimate."
        "http", "process" -> null
        else -> "Counts toward your budgets when the tool reports a price in dollars. Any other run is charged an estimate."
    }
}
