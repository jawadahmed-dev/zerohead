package app.zerohead.mobile.lib

import app.zerohead.mobile.model.AgentModel

internal val effortLabels = mapOf("off" to "Off", "minimal" to "Minimal", "low" to "Low", "medium" to "Medium", "high" to "High", "xhigh" to "Extra high", "max" to "Max", "ultra" to "Ultra")

internal fun fallbackModels(tool: String): List<AgentModel> = when (tool) {
    "claude_code" -> listOf(
        AgentModel("opus", "Claude Opus", "For complex work and deep reasoning", effortLevels = listOf("low", "medium", "high", "xhigh", "max"), defaultEffort = null, isDefault = true),
        AgentModel("sonnet", "Claude Sonnet", "Balanced speed and quality for everyday tasks", effortLevels = listOf("low", "medium", "high", "xhigh", "max"), defaultEffort = null, isDefault = false),
        AgentModel("fable", "Claude Fable", "For your toughest long-horizon challenges", effortLevels = listOf("low", "medium", "high", "xhigh", "max"), defaultEffort = null, isDefault = false),
        AgentModel("haiku", "Claude Haiku", "Fastest for quick answers and lightweight edits", effortLevels = listOf(), defaultEffort = null, isDefault = false),
    )
    "codex" -> listOf(
        AgentModel("gpt-6-luna", "GPT-6 Luna", "Capable flagship for coding and complex tasks", effortLevels = listOf("low", "medium", "high", "xhigh", "max"), defaultEffort = "medium", isDefault = true),
        AgentModel("gpt-5.6-luna", "GPT-5.6 Luna", "Reliable earlier generation for steady coding work", effortLevels = listOf("low", "medium", "high", "xhigh", "max"), defaultEffort = "medium", isDefault = false),
    )
    "cursor" -> listOf(
        AgentModel("auto", "Auto", "Automatically picks a strong model for the task", effortLevels = listOf(), defaultEffort = null, isDefault = true),
        AgentModel("gpt-5", "GPT-5", "Strong general reasoning and code generation", effortLevels = listOf(), defaultEffort = null, isDefault = false),
        AgentModel("sonnet-4-thinking", "Claude Sonnet 4 Thinking", "Step-by-step reasoning for tricky code changes", effortLevels = listOf(), defaultEffort = null, isDefault = false),
    )
    "opencode" -> listOf(
        AgentModel("anthropic/claude-sonnet-4-5", "Anthropic: Claude Sonnet 4.5", "Balanced speed and quality for everyday coding", effortLevels = listOf("low", "medium", "high"), defaultEffort = null, isDefault = true),
        AgentModel("openai/gpt-5", "OpenAI: GPT-5", "Strong general reasoning and code generation", effortLevels = listOf("low", "medium", "high"), defaultEffort = null, isDefault = false),
    )
    "pi" -> listOf(
        AgentModel("anthropic/claude-sonnet-4-5", "Anthropic: Claude Sonnet 4.5", "Balanced speed and quality for everyday coding", effortLevels = listOf("off", "minimal", "low", "medium", "high", "xhigh", "max"), defaultEffort = null, isDefault = true),
        AgentModel("openai/gpt-5", "OpenAI: GPT-5", "Strong general reasoning and code generation", effortLevels = listOf("off", "minimal", "low", "medium", "high", "xhigh", "max"), defaultEffort = null, isDefault = false),
    )
    "antigravity" -> listOf(
        AgentModel("gemini-4-neon", "Gemini 4 Neon", "Balanced flagship for everyday work and reasoning", effortLevels = listOf("low", "medium", "high", "xhigh"), defaultEffort = "medium", isDefault = true),
        AgentModel("gemini-4-carbon", "Gemini 4 Carbon", "Fast and efficient for quick iterations", effortLevels = listOf("low", "medium", "high"), defaultEffort = "medium", isDefault = false),
        AgentModel("gemini-4-hydrogen", "Gemini 4 Hydrogen", "Deep reasoning for demanding engineering tasks", effortLevels = listOf("low", "medium", "high", "xhigh"), defaultEffort = "medium", isDefault = false),
        AgentModel("gemini-pro-orchestrator-neon", "Orchestrator (Neon)", "Coordinates multi-step workflows across tools", effortLevels = listOf(), defaultEffort = null, isDefault = false),
        AgentModel("claude-opus-5-5", "Claude Opus 5.5", "For complex work and deep reasoning", effortLevels = listOf("low", "medium", "high"), defaultEffort = "medium", isDefault = false),
        AgentModel("claude-sonnet-5-5", "Claude Sonnet 5.5", "Balanced speed and quality for everyday tasks", effortLevels = listOf("low", "medium", "high"), defaultEffort = "medium", isDefault = false),
    )
    "openrouter" -> listOf(
        AgentModel("anthropic/claude-sonnet-4-5", "Anthropic: Claude Sonnet 4.5", "Balanced speed and quality for everyday coding", effortLevels = listOf("low", "medium", "high"), defaultEffort = null, isDefault = true),
        AgentModel("anthropic/claude-opus-4-5", "Anthropic: Claude Opus 4.5", "For complex work and deep reasoning", effortLevels = listOf("low", "medium", "high"), defaultEffort = null, isDefault = false),
        AgentModel("openai/gpt-5", "OpenAI: GPT-5", "Strong general reasoning and code generation", effortLevels = listOf("low", "medium", "high"), defaultEffort = null, isDefault = false),
        AgentModel("google/gemini-2.5-pro", "Google: Gemini 2.5 Pro", "Long-context reasoning and analysis", effortLevels = listOf("low", "medium", "high"), defaultEffort = null, isDefault = false),
    )
    else -> emptyList()
}
