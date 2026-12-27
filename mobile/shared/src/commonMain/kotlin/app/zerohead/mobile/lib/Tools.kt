package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Connector
import app.zerohead.mobile.model.HarnessInfo
import app.zerohead.mobile.model.Trigger
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/* What agents need from the computer, as `web/src/lib/{harness,openrouter,triggers,appSignIn}.ts`. */

private val HARNESS_ADAPTERS = setOf("claude_code", "codex", "cursor", "opencode", "pi", "antigravity")

/** The tool an agent waits for, or null. Unknown is not waiting. */
fun waitingFor(agent: Agent, tools: List<HarnessInfo>?): HarnessInfo? =
    tools?.takeIf { agent.adapter in HARNESS_ADAPTERS }?.firstOrNull { it.harness == agent.adapter }?.takeIf { it.state != "connected" }

class UnconnectedTool(val tool: HarnessInfo, val agents: List<Agent>)

/** The tools that active agents wait for, one entry each. */
fun unconnectedTools(agents: List<Agent>, tools: List<HarnessInfo>?): List<UnconnectedTool> =
    tools.orEmpty().filter { it.state != "connected" }.mapNotNull { tool ->
        agents.filter { it.status == "active" && it.adapter == tool.harness }.takeIf { it.isNotEmpty() }?.let { UnconnectedTool(tool, it) }
    }

/**
 * Who waits, and for how many runs: "Ada has 3 runs waiting for Claude Code. …", or without a count
 * "Ada waits for it and will not start a run." [whenWords] is what starts them.
 */
fun waitingWords(label: String, agents: List<Agent>, runs: Map<String, Int>, whenWords: String = "connect it"): String {
    val counted = agents.filter { (runs[it.id] ?: 0) > 0 }
    if (counted.isEmpty()) return "${nameList(agents.map { it.name })} ${if (agents.size == 1) "waits" else "wait"} for it and will not start a run."
    val parts = counted.map { agent -> runs.getValue(agent.id).let { "${agent.name} has $it ${if (it == 1) "run" else "runs"}" } }
    return "${nameList(parts)} waiting for $label. They start when you $whenWords; runs older than 7 days are dropped then."
}

private const val OPENROUTER = "openrouter/"

private fun text(config: JsonElement, key: String) = ((config as? JsonObject)?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

/** The OpenRouter model an agent runs on, or null when it does not use OpenRouter. */
fun openRouterModel(agent: Agent): String? {
    val model = text(agent.adapterConfig, "model")
    val named = model?.takeIf { it.startsWith(OPENROUTER) }?.removePrefix(OPENROUTER)
    return when (agent.adapter) {
        "pi" -> when (text(agent.adapterConfig, "provider")) {
            "openrouter" -> model.orEmpty()
            null -> named
            else -> null
        }
        "opencode" -> named
        else -> null
    }
}

/** Whether its runs need the computer's OpenRouter key. An agent's own key wins. */
fun needsInstallKey(agent: Agent): Boolean =
    openRouterModel(agent) != null && "OPENROUTER_API_KEY" !in ((agent.adapterConfig as? JsonObject)?.get("env") as? JsonObject).orEmpty()

/** The apps to sign in to again. One that is switched off can wait. */
fun connectorsToSignIn(connectors: List<Connector>): List<Connector> = connectors.filter { it.enabled && it.signIn?.needsSignIn == true }

/** Only a trigger that makes tasks and is not paused can be held. */
fun showsHold(trigger: Trigger): Boolean = trigger.held != null && trigger.rule == "create_task" && !trigger.paused

/** "Gmail: new email reached its limit of 30 tasks today". */
fun heldTriggerSentence(trigger: Trigger, app: String): String {
    val held = trigger.held?.let {
        "reached its limit of ${if (it.limit == 1) "1 task" else "${it.limit} tasks"} ${if (it.cap == "day") "today" else "this hour"}"
    }
    return "$app: ${trigger.name.replaceFirstChar(Char::lowercase)} ${held ?: "is held"}"
}
